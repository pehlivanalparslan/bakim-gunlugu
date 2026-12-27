// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import type { Food } from '../src/api';
import { readLabel } from '../src/label';
import { MealEstimate } from '../src/MealEstimate';

const cases: { note: string; words: [string, number, number, number, number, number][] }[] = JSON.parse(readFileSync(resolve(__dirname, '../../contract/label-cases.json'), 'utf8'));
const reading = (note: string) => readLabel(cases.find((c) => c.note.startsWith(note))!.words.map(([text, x0, y0, x1, y1, h]) => ({ text, x0, y0, x1, y1, h })));
const photo = vi.hoisted(() => ({ next: undefined as unknown }));
vi.mock('../src/labelPhoto', () => ({ strip: () => 'data:,x', readLabelPhoto: async () => { if (!photo.next) throw new Error('bozuk'); return photo.next; } }));

const milk: Food = { id: 's', name: 'Süt', carbsPer100g: 4.7, margin: 0.2, portions: [], measure: 'ml', own: true };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

async function open(status = 204) {
  const sent: { url: string; method?: string; body?: string }[] = [];
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (url.endsWith('/foods')) return new Response(JSON.stringify({ photo: 'none', weighedMargin: 0.15, photoMargin: 0.35, labelMargin: 0.2, foods: [milk] }));
    sent.push({ url, method: init?.method, body: init?.body as string });
    return status === 204 ? new Response(null, { status }) : new Response(JSON.stringify({ detail: 'x' }), { status });
  });
  const used = vi.fn();
  render(<MealEstimate chosen={[]} frequent={[]} onUse={used} onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('button', { name: /etiketini oku/ }));
  return { sent, used };
}
const shoot = async (note?: string) => {
  photo.next = note === undefined ? undefined : { reading: note ? reading(note) : undefined };
  fireEvent.change(screen.getByLabelText(/Etiketin fotoğrafını/), { target: { files: [new File(['x'], 'a.jpg')] } });
  await waitFor(() => expect((screen.getByLabelText(/Etiketin fotoğrafını/) as HTMLInputElement).disabled).toBe(false));
};
const click = (name: RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const type = (label: RegExp, text: string) => fireEvent.change(screen.getByLabelText(label), { target: { value: text } });
const value = (label: RegExp) => (screen.getByLabelText(label) as HTMLInputElement).value;
const pressed = (name: RegExp) => screen.getByRole('button', { name }).getAttribute('aria-pressed');

test('okunan gösterilir, kişi onaylayınca eklenir ve kaydedilir; fotoğraf sunucuya gitmez', async () => {
  const { sent, used } = await open();
  await shoot('Türkçe iki sütun');
  expect(screen.getByText(/Okunan satır: "Karbonhidrat 74,8 g 18,7 g/)).toBeTruthy();
  expect([value(/Etiketteki karbonhidrat/), value(/Bir porsiyon \(g\)/), pressed(/100 g için/)]).toEqual(['74,8', '25', 'true']);
  click(/^Bir porsiyon için/);
  expect(value(/Etiketteki karbonhidrat/)).toBe('18,7');
  expect(screen.getByText(/100 g içinde 74,8 g karbonhidrat eder/)).toBeTruthy();
  click(/karşılaştırdım/);
  expect(screen.getByRole('alert').textContent).toContain('adını yazın');
  expect(sent).toEqual([]);
  type(/Besinin adı/, 'Bisküvi');
  click(/karşılaştırdım/);
  const item = within(await screen.findByRole('group', { name: 'Bisküvi' }));
  expect(item.getByText(/19 g karbonhidrat \(15–22 g\)/)).toBeTruthy();
  expect(sent).toHaveLength(1);
  expect([sent[0].method, JSON.parse(sent[0].body!)]).toEqual(['PUT', { name: 'Bisküvi', carbsPer100g: 74.8, portion: 25, measure: 'g' }]);
  expect(within(screen.getByRole('group', { name: 'Besinlerim' })).getByText('Bisküvi')).toBeTruthy();
  click(/Tahmini forma yaz/);
  expect(used).toHaveBeenCalledWith({ carbs: 19, low: 15, high: 22 }, [expect.objectContaining({ name: 'Bisküvi', amount: '1' })], false);
});

test('sütunu anlaşılmayan sayı seçim yapılmadan, olanaksız değer hiç eklenmez', async () => {
  const { sent } = await open();
  await shoot('başlık yok: sütunu');
  type(/Besinin adı/, 'Kraker');
  expect([value(/Etiketteki karbonhidrat/), pressed(/100 g için/), pressed(/^Bir porsiyon için/)]).toEqual(['31', 'false', 'false']);
  click(/karşılaştırdım/);
  expect(screen.getByRole('alert').textContent).toContain('100 g için mi');
  click(/100 g için/);
  type(/Etiketteki karbonhidrat/, '310');
  click(/karşılaştırdım/);
  expect(screen.getByRole('alert').textContent).toContain('olanaksız');
  expect(sent).toEqual([]);
});

test('şüpheli sayı uyarır, düzeltince uyarı kalkar; yeni fotoğraf eskisinin sayısını siler', async () => {
  await open();
  await shoot('virgül kaybolmuş');
  expect(screen.getByText(/enerji, yağ ve proteinle tutmuyor/)).toBeTruthy();
  type(/Etiketteki karbonhidrat/, '74,8');
  expect(screen.queryByText(/enerji, yağ ve proteinle tutmuyor/)).toBeNull();
  await shoot('sayı okunamamış');
  expect(value(/Etiketteki karbonhidrat/)).toBe('');
  expect(screen.getByRole('alert').textContent).toContain('okunamadı');
  await shoot('');
  expect(screen.getByRole('alert').textContent).toContain('okunamadı');
  await shoot();
  expect(screen.getByRole('alert').textContent).toContain('Başka bir fotoğraf');
});

test('kaydedilemezse form kalır; kaydetmeden de eklenir', async () => {
  const { sent } = await open(500);
  type(/Besinin adı/, 'Ayran');
  type(/Etiketteki karbonhidrat/, '2,5');
  fireEvent.change(screen.getByLabelText(/Ölçü/), { target: { value: 'ml' } });
  click(/100 ml için/);
  click(/karşılaştırdım/);
  await screen.findByRole('alert');
  expect(value(/Besinin adı/)).toBe('Ayran');
  fireEvent.click(screen.getByLabelText(/Besinlerime kaydet/));
  click(/karşılaştırdım/);
  const item = within(await screen.findByRole('group', { name: 'Ayran' }));
  expect(sent).toHaveLength(1);
  fireEvent.change(item.getByLabelText(/Miktar/), { target: { value: '200' } });
  expect(item.getByText(/5 g karbonhidrat/)).toBeTruthy();
  expect(item.getByText('ml, ölçüldü')).toBeTruthy();
});

test('kendi besini listeden eklenir ve onayla silinir', async () => {
  const { sent } = await open();
  click(/Etiketi kapat/);
  click(/^Süt 100 ml/);
  expect(within(screen.getByRole('group', { name: 'Süt' })).getByText(/Miktarı sayı olarak/)).toBeTruthy();
  click(/Süt: listeden sil/);
  expect(sent).toEqual([]);
  click(/Evet, sil/);
  await waitFor(() => expect(screen.queryByRole('group', { name: 'Besinlerim' })).toBeNull());
  expect(sent[0]).toMatchObject({ url: '/api/v1/foods/s', method: 'DELETE' });
});
