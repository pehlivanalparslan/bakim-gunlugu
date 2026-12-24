// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { News } from '../src/News';
import type { NewsView } from '../src/newsApi';

const sample: NewsView = JSON.parse(readFileSync('../contract/expected/news.json', 'utf8'));

async function open(view: NewsView) {
  vi.stubGlobal('fetch', async () => Response.json(view));
  render(<News />);
  await screen.findByRole('group', { name: 'Haber türü' });
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const click = (name: string) => fireEvent.click(screen.getByRole('button', { name }));
const region = (name: string) => within(screen.getByRole('region', { name }));
const titles = (name: string) => region(name).getAllByRole('link').map((a) => a.textContent);

test('haberler kaynak, tarih ve uyarıyla gösterilir, dile göre süzülür', async () => {
  await open(sample);
  expect(screen.getByText(/tıbbi öneri değildir/)).toBeTruthy();
  expect(screen.getByText(/başlıklar uydurmadır/)).toBeTruthy();
  expect(titles('Haber başlıkları')).toHaveLength(4);
  expect(screen.getByText('Örnek Gazete · 23 Aralık 11:00 · Türkçe')).toBeTruthy();
  const link = screen.getByRole('link', { name: /yaygınlaşıyor/ });
  expect(link.getAttribute('href')).toBe('https://example.org/ornek-haber-1');
  expect(link.getAttribute('target')).toBe('_blank');
  expect(link.getAttribute('rel')).toBe('noopener noreferrer');
  fireEvent.change(screen.getByLabelText('Haberin dili'), { target: { value: 'de' } });
  expect(titles('Haber başlıkları')).toEqual(['Beispiel: Neue Beratungsstelle für Typ-1-Diabetes eröffnet']);
  click('Araştırmalar');
  expect(titles('Bilimsel yayınlar')).toHaveLength(2);
  expect(screen.getByText('Sample Journal · 22 Aralık')).toBeTruthy();
});

test('hesaplar bağlantılarıyla ve uygulamayla bağı olmadığı notuyla gösterilir', async () => {
  await open(sample);
  click('Hesaplar');
  expect(screen.getByText(/uygulamayı önermezler/)).toBeTruthy();
  expect(titles('Son paylaşımlar')).toHaveLength(2);
  expect(region('Kişiler').getAllByRole('listitem')).toHaveLength(sample.creators.length);
  expect(screen.getByRole('link', { name: 'Selahattin Uz (Tip 1 Sohbetleri), YouTube' }).getAttribute('href')).toBe('https://www.youtube.com/@Tip1Sohbetleri');
  expect(screen.queryByText('YouTube Hizmet Şartları')).toBeNull();
});

test('YouTube açıksa şartları gösterilir', async () => {
  await open({ ...sample, youtube: true });
  click('Hesaplar');
  expect(screen.getByRole('link', { name: 'YouTube Hizmet Şartları' })).toBeTruthy();
});

test('yanıt vermeyen kaynak boş liste gibi görünmez', async () => {
  await open({ ...sample, service: 'live', items: [], failed: ['world'] });
  expect(screen.getByText(/Haber siteleri şu anda yanıt vermiyor/)).toBeTruthy();
  expect(screen.queryByText(/haber bulunamadı/)).toBeNull();
  expect(screen.queryByText(/uydurmadır/)).toBeNull();
  click('Araştırmalar');
  expect(screen.getByText('Yeni yayın bulunamadı.')).toBeTruthy();
});

test('sunucuya ulaşılamazsa yeniden denenir', async () => {
  let up = false;
  vi.stubGlobal('fetch', async () => (up ? Response.json(sample) : new Response(null, { status: 500 })));
  render(<News />);
  await screen.findByText(/Haberler alınamadı/);
  up = true;
  click('Yeniden dene');
  await screen.findByRole('region', { name: 'Haber başlıkları' });
  expect(screen.queryByRole('alert')).toBeNull();
});
