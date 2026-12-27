// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import type { Food, FoodTable, PhotoItem } from '../src/api';
import { EntryForm } from '../src/EntryForm';
import { eaten, fromList, fromPhoto, groups, hint, put, search, stepped, total } from '../src/meal';

const foods: Food[] = JSON.parse(readFileSync(resolve(__dirname, '../../contract/foods.json'), 'utf8'));
const table = (photo: FoodTable['photo']): FoodTable => ({ photo, weighedMargin: 0.15, photoMargin: 0.35, foods });
const food = (id: string) => foods.find((f) => f.id === id)!;
const rice: PhotoItem = { food: 'pilav', name: 'Pirinç pilavı', grams: 200, carbsPer100g: 28, margin: 0.3 };

beforeEach(() => {
  vi.stubGlobal('createImageBitmap', async () => ({ width: 4000, height: 3000, close: () => {} }));
  HTMLCanvasElement.prototype.getContext = (() => ({ drawImage: () => {} })) as never;
  HTMLCanvasElement.prototype.toBlob = function (done) { done(new Blob([`${this.width}x${this.height}`])); };
  URL.createObjectURL = () => 'blob:foto';
  URL.revokeObjectURL = () => {};
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

function open(photo: FoodTable['photo'], answer: () => Response = () => new Response(null, { status: 503 })) {
  const sent: { url: string; body: unknown }[] = [];
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (url.endsWith('/foods')) return new Response(JSON.stringify(table(photo)));
    if (url.endsWith('/frequent-meals')) return new Response(JSON.stringify([{ name: 'Yoğurt, Muz', carbsG: 34, times: 3 }]));
    sent.push({ url, body: init?.body });
    return url.endsWith('/meal-photo') ? answer() : new Response(null, { status: 204 });
  });
  render(<EntryForm personal={false} day="2026-12-23" today="2026-12-23" now="2026-12-23T14:00:00+03:00" onClose={() => {}} onSaved={() => {}} onDeleted={() => {}} />);
  fireEvent.click(screen.getByRole('button', { name: /Yiyecek seç, karbonhidratı hesapla/ }));
  return sent;
}
const upload = async () => fireEvent.change(await screen.findByLabelText(/Fotoğraf çek/), { target: { files: [new File(['x'], 'a.jpg')] } });
const click = (name: RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const type = (label: RegExp, text: string) => fireEvent.change(screen.getByLabelText(label), { target: { value: text } });
const value = (label: RegExp) => (screen.getByLabelText(label) as HTMLInputElement).value;

test('aralık miktarın nasıl belirlendiğine bağlıdır', () => {
  const t = table('test');
  expect(total([fromPhoto(rice, t)], t)).toEqual({ carbs: 56, low: 36, high: 76 });
  expect(total([{ ...fromPhoto(rice, t), unit: 'weighed' }], t)).toEqual({ carbs: 56, low: 48, high: 64 });
  expect(total([{ ...fromList(food('ekmek')), amount: '2' }, fromList(food('elma'))], t)).toEqual({ carbs: 45, low: 35, high: 56 });
  expect(total([fromList(food('ekmek')), { ...fromList(food('elma')), amount: '' }], t)).toBeUndefined();
  expect(total([], t)).toBeUndefined();
});

test('arama Türkçe harf yazılmadan da bulur', () => {
  expect(search(foods, 'PIRINC')[0].id).toBe('pilav');
  expect(search(foods, 'corba').length).toBeGreaterThan(3);
  expect(search(foods, 'elma')[0].id).toBe('elma');
  expect(search(foods, ' ')).toEqual([]);
  expect(search(foods, 'ıspanak')[0].id).toBe('ispanak');
  expect(search(foods, 'corba mercimek')[0].id).toBe('mercimek-corbasi');
  expect(search(foods, 'ekmek').map((f) => f.id)).toContain('cavdar-ekmek');
});

test('liste başlıklara ayrılır, sık yenen öğünlerin yiyecekleri öne çıkar', () => {
  expect(groups(foods)[0]).toBe('Ekmek ve hamur işi');
  expect(foods.every((f) => f.group)).toBe(true);
  expect(hint(food('ekmek'))).toBe('1 dilim (25 g): 13 g karbonhidrat');
  // Adında virgül olan yiyecek de tanınır, başka yiyeceğin adının parçası sayılmaz.
  expect(eaten(foods, [{ name: 'Makarna, sade, Yoğurt', times: 2 }, { name: 'yoğurt, Elma, Tavuk', times: 2 }]).map((f) => f.id)).toEqual(['makarna', 'yogurt', 'elma']);
});

test('aynı yiyecek yeniden eklenince miktar artar, düğmeler sıfıra inmez', () => {
  const t = table('test'), photo = fromPhoto({ ...rice, name: 'Beyaz ekmek', carbsPer100g: 50 }, t, true);
  const picks = [photo, fromList(food('ekmek'))].concat({ ...fromList(food('ekmek')), amount: '1,5' }).reduce<typeof photo[]>(put, []);
  expect(picks.map((p) => p.amount)).toEqual(['200', '2,5']);
  expect(stepped({ ...fromList(food('ekmek')), amount: '0,5' }, false)).toBeUndefined();
  expect(stepped(photo, true)).toBe('210');
});

test('listeden birkaç yiyecek öğünün toplamını verir, sonra düzeltilebilir', async () => {
  const sent = open('none');
  fireEvent.click(await screen.findByText('Ekmek ve hamur işi'));
  click(/^Çavdar ekmeği 1/);
  click(/^Artır$/);
  fireEvent.change(screen.getByLabelText(/Listeden yiyecek/), { target: { value: 'yogurt' } });
  click(/^Yoğurt 1/);
  expect(screen.getByText(/≈ 29/)).toBeTruthy();
  click(/Tahmini forma yaz/);
  expect([value(/Karbonhidrat \(g\)/), value(/Ne yendi/)]).toEqual(['29', 'Çavdar ekmeği, Yoğurt']);
  click(/Seçilen yiyecekleri düzelt/);
  fireEvent.click(await screen.findByRole('button', { name: 'Yoğurt: çıkar' }));
  // Sık yenen öğündeki yiyecekler listenin başındadır.
  fireEvent.click(within(screen.getByRole('group', { name: 'Sık yenenler' })).getByRole('button', { name: /^Muz/ }));
  click(/Tahmini forma yaz/);
  expect([value(/Karbonhidrat \(g\)/), value(/Ne yendi/)]).toEqual(['43', 'Çavdar ekmeği, Muz']);
  expect(sent).toHaveLength(0);
});

test('test sonucu işaretlidir, düzeltilir ve kaydı kullanıcı onaylar', async () => {
  const sent = open('test', () => new Response(JSON.stringify({ test: true, items: [rice, { name: 'Kestaneli tatlı', grams: 80, carbsPer100g: 35, margin: 0.5 }] })));
  await upload();
  await screen.findByText(/uydurmadır/);
  expect(await (sent[0].body as Blob).text()).toBe('1280x960');
  fireEvent.click(screen.getByRole('button', { name: /Kestaneli tatlı: çıkar/ }));
  const item = within(screen.getByRole('group', { name: 'Pirinç pilavı' }));
  fireEvent.change(item.getByLabelText(/Miktar/), { target: { value: '150' } });
  fireEvent.change(item.getByLabelText(/Birim/), { target: { value: 'weighed' } });
  expect((item.getByLabelText(/Miktar/) as HTMLInputElement).value).toBe('150');
  fireEvent.change(item.getByLabelText(/Birim/), { target: { value: '1' } });
  expect((item.getByLabelText(/Miktar/) as HTMLInputElement).value).toBe('1');
  type(/Ne yendi/, 'Öğle');
  click(/^Kaydet$/);
  expect(screen.getByRole('alert').textContent).toContain('Önce tahmini forma yazın');
  expect(sent).toHaveLength(1);
  type(/Ne yendi/, '');
  click(/Tahmini forma yaz/);
  expect(screen.getByText(/Test verisi, gerçek öğün değil/)).toBeTruthy();
  expect(value(/Karbonhidrat \(g\)/)).toBe('50');
  expect(value(/Ne yendi/)).toBe('Pirinç pilavı');
  expect(screen.getByText(/35–66 g arası olabilir/)).toBeTruthy();
  expect(sent).toHaveLength(1);
  click(/^Kaydet$/);
  await waitFor(() => expect(sent).toHaveLength(2));
  expect(JSON.parse(sent[1].body as string)).toMatchObject({ type: 'meal', mealName: 'Pirinç pilavı', carbsG: 50 });
});

test('servis yoksa fotoğraf düğmesi yok, liste çalışır; hata formu bozmaz', async () => {
  open('none');
  fireEvent.change(await screen.findByLabelText(/Listeden yiyecek/), { target: { value: 'simit' } });
  expect(screen.queryByLabelText(/Fotoğraf çek/)).toBeNull();
  click(/^Simit 1/);
  expect(screen.getByText(/≈ 62/)).toBeTruthy();
  cleanup();
  open('claude');
  await screen.findByText(/Anthropic'in Claude servisine/);
  await upload();
  expect((await screen.findByRole('alert')).textContent).toContain('listeden seçin');
});
