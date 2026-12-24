// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import { Diary } from '../src/App';
import { DayOverview } from '../src/DayOverview';
import { MeContext, type Permission } from '../src/me';

const expected = (name: string) => JSON.parse(readFileSync(resolve(__dirname, `../../contract/expected/${name}.json`), 'utf8'));
const sent: { url: string; body: any }[] = [];

async function open(permissions?: Permission[], fail?: string) {
  sent.length = 0;
  const failing = { url: fail };
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (init?.method) { sent.push({ url, body: JSON.parse(String(init.body)) }); return new Response(null, { status: 204 }); }
    const name = url.split('/')[3];
    if (name === failing.url) return new Response(null, { status: 500 });
    return Response.json(expected(name === 'days' ? 'day-2026-12-23' : name));
  });
  const me = permissions && { id: 'x', name: 'Teyze', roleName: 'Refakatçi', owner: false, permissions };
  render(<MeContext value={me}><Diary /></MeContext>);
  fireEvent.click(await screen.findByRole('button', { name: 'Kayıt ekle' }));
  return failing;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const dialog = () => within(screen.getByRole('dialog'));
const click = (name: RegExp | string) => fireEvent.click(dialog().getByRole('button', { name }));
const names = () => dialog().getAllByRole('button').map((b) => b.textContent);
const value = (label: RegExp) => (screen.getByLabelText(label) as HTMLInputElement).value;

test('günün özeti sunucunun hesabını, bilinmeyen karbonhidratı ayrı söyleyerek gösterir', async () => {
  const { container, rerender } = render(<DayOverview overview={expected('day-2026-12-23').overview} />);
  expect(container.textContent).toContain('Ortalama şeker134 mg/dL157 sensör ölçümü');
  expect(container.textContent).toContain('90–176 mg/dL');
  expect(container.textContent).toContain('en az 105 g1 öğünün miktarı yazılmadı');
  rerender(<DayOverview overview={{ meals: 2, mealsWithoutCarbs: 2 }} />);
  expect(container.textContent).not.toContain('şeker');
  expect(container.textContent).toContain('KarbonhidratBilinmiyor');
  rerender(<DayOverview overview={{ readings: 0, meals: 0, mealsWithoutCarbs: 0 }} />);
  expect(container.textContent).toContain('Ortalama şekerÖlçüm yok');
  expect(container.textContent).not.toMatch(/\b0\b/);
});

test('menü yalnız kişinin ekleyebileceği türleri sunar', async () => {
  await open(['glucose', 'care', 'write']);
  expect(names()).toEqual(['', 'Şeker', 'Egzersiz', 'Düşük şeker belirtisi', 'Keton', 'İlaç', 'Set veya sensör', 'HbA1c']);
});

test('ağır düşük şeker menüden kaydedilir ve nerede görüneceği söylenir', async () => {
  await open();
  click('Düşük şeker belirtisi');
  fireEvent.click(await screen.findByLabelText(/başkasının yardımı gerekti/));
  fireEvent.click(screen.getByRole('button', { name: '5 dakika geri' }));
  click('Kaydet');
  await screen.findByText('Düşük şeker belirtisi kaydedildi. Bakım bölümünde görünür.');
  expect(sent[0].url).toMatch(/care\/records\//);
  expect(sent[0].body).toEqual({ kind: 'hypo', at: '2026-12-23T13:55:00+03:00', severe: true });
});

test('önceki ilaç tek dokunuşla yazılır', async () => {
  await open();
  click('İlaç');
  fireEvent.click(await screen.findByRole('button', { name: 'Örnek vitamin' }));
  click('Kaydet');
  await waitFor(() => expect(sent).toHaveLength(1));
  expect(sent[0].body).toEqual({ kind: 'medicine', at: '2026-12-23T14:00:00+03:00', name: 'Örnek vitamin' });
});

test('sık yenen öğün adı ve karbonhidratı doldurur, kaydı kişi onaylar', async () => {
  await open();
  click('Öğün');
  fireEvent.click(await screen.findByRole('button', { name: /Yulaf ezmesi 42 g/ }));
  expect([value(/Karbonhidrat/), value(/Ne yendi/)]).toEqual(['42', 'Yulaf ezmesi']);
  expect(sent).toHaveLength(0);
  click('Ara öğün');
  expect(value(/Ne yendi/)).toBe('Ara öğün');
});

test('saat okları gece yarısında günü de değiştirir ve geleceğe gitmez', async () => {
  await open();
  click('Şeker');
  const later = () => screen.getByRole('button', { name: '5 dakika ileri' }) as HTMLButtonElement;
  expect(later().disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('Saat'), { target: { value: '00:02' } });
  click('5 dakika geri');
  expect([value(/Tarih/), value(/^Saat/)]).toEqual(['2026-12-22', '23:57']);
  screen.getByText('22 Aralık 23:57 olarak kaydedilir.');
  fireEvent.click(later());
  expect([value(/Tarih/), value(/^Saat/)]).toEqual(['2026-12-23', '00:02']);
});

test('form verisi alınamazsa yeniden denenebilir', async () => {
  const failing = await open(undefined, 'health');
  click('Kilo');
  await screen.findByText(/Form açılamadı/);
  failing.url = undefined;
  click('Yeniden dene');
  expect((await screen.findByLabelText(/Ne ölçüldü/) as HTMLSelectElement).value).toBe('weight');
});
