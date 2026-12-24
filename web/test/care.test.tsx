// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import { Care } from '../src/Care';

const expected = (name: string) => JSON.parse(readFileSync(resolve(__dirname, `../../contract/expected/${name}.json`), 'utf8'));
const sample = () => expected('care');
const sent: { url: string; method: string; body: any }[] = [];

function serve(view = sample(), save: () => Response = () => new Response(null, { status: 204 })) {
  sent.length = 0;
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (!init?.method) return new Response(JSON.stringify(url.endsWith('/health') ? expected('health') : view));
    sent.push({ url, method: init.method, body: init.body && JSON.parse(String(init.body)) });
    return url.endsWith('exercise-check') ? new Response(JSON.stringify({ level: 'stop', title: 'Henüz başlamayın', steps: ['Karbonhidrat verin.'] })) : save();
  });
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const section = (name: string) => within(screen.getByRole('region', { name }));
const click = (name: RegExp | string) => fireEvent.click(screen.getByRole('button', { name }));
const fill = (label: RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

test('süresi geçen parça, azalan malzeme ve dinlenen bölge görünür', async () => {
  serve();
  render(<Care />);
  expect((await screen.findByRole('region', { name: 'Yapılacaklar' })).textContent).toContain('İnfüzyon seti değişim zamanı geçti');
  expect(section('Sensör ve pompa').getByRole('button', { name: /İnfüzyon seti.*Karın sol.*Değişim zamanı geçti/ })).toBeTruthy();
  expect(section('Sensör ve pompa').getByText(/En uzun süredir dinlenen/).textContent).toContain('Kol sağ');
  expect(section('Malzeme').getByText('Azaldı')).toBeTruthy();
  expect(section('Acil durum ve okul kartı').getByText(/9 gram hızlı şeker/)).toBeTruthy();
  expect(section('Düzenli kontroller').getByText(/%7,6 .*%7,2/)).toBeTruthy();
});

test('set değişimi son kullanılan süreyle kaydedilir', async () => {
  serve();
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: /^İnfüzyon seti/ }));
  expect((screen.getByLabelText(/Kaç gün/) as HTMLInputElement).value).toBe('3');
  fill(/Takıldığı yer/, 'armRight');
  click('Kaydet');
  expect(await screen.findByText('İnfüzyon seti değişimi kaydedildi.')).toBeTruthy();
  expect(sent[0]).toMatchObject({ method: 'PUT', body: { kind: 'change', at: '2026-12-23T14:00:00+03:00', item: 'set', lastsDays: 3, site: 'armRight' } });
});

test('sayı olmayan keton gönderilmez, sunucu hatası formda kalır', async () => {
  serve(sample(), () => new Response(JSON.stringify({ detail: 'Keton çok yüksek' }), { status: 400 }));
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Keton ekle' }));
  fill(/Kandaki keton/, 'az');
  click('Kaydet');
  expect(screen.getByRole('alert').textContent).toContain('Sayıları rakamla yazın');
  expect(sent).toHaveLength(0);
  fill(/Kandaki keton/, '1,2');
  click('Kaydet');
  await waitFor(() => expect(screen.getByRole('alert').textContent).toBe('Kaydedilmedi: Keton çok yüksek.'));
  expect(sent[0].body.ketoneMmolL).toBe(1.2);
});

test('egzersiz yanıtı, değerler değişince kalkar', async () => {
  serve();
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Başlamadan önce kontrol et' }));
  fill(/Şu anki şeker/, '85');
  click('Kontrol et');
  expect(await screen.findByText('Henüz başlamayın')).toBeTruthy();
  expect(sent[0].body).toEqual({ glucoseMgDl: 85, falling: false, severeLow: false, loop: false });
  fill(/Şu anki şeker/, '120');
  expect(screen.queryByText('Henüz başlamayın')).toBeNull();
});

test('kart düzenlenince gösterilmeyen kişiler korunur', async () => {
  const view = sample();
  view.card.card.contacts = [1, 2, 3, 4].map((n) => ({ name: `Kişi ${n}`, phone: `050000000${n}` }));
  serve(view);
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Düzenle' }));
  fill(/Kilo/, '27,5');
  click('Kaydet');
  await screen.findByText('Acil durum kartı kaydedildi.');
  expect(sent[0].body.weightKg).toBe(27.5);
  expect(sent[0].body.contacts).toHaveLength(4);
});

test('sunucuya ulaşılamazsa "bekleyen iş yok" denmez', async () => {
  vi.stubGlobal('fetch', async () => new Response('', { status: 502 }));
  render(<Care />);
  expect((await screen.findByRole('alert')).textContent).toContain('Veri alınamadı');
  expect(screen.queryByRole('region', { name: 'Yapılacaklar' })).toBeNull();
});
