// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { afterEach, expect, test, vi } from 'vitest';
import { App } from '../src/App';
import { EntryForm } from '../src/EntryForm';
import { Recipes } from '../src/Recipes';
import { amount, fromRecipe, meals, ofMeal, picture, quarters, suggestion, type Recipe } from '../src/recipeBook';

const read = (name: string) => JSON.parse(readFileSync(`../contract/${name}.json`, 'utf8'));
const recipes: Recipe[] = read('expected/recipes');
const table = { photo: 'none', weighedMargin: 0.15, photoMargin: 0.35, foods: read('foods') };
const apple = recipes.find((r) => r.id === 'fistik-ezmeli-elma')!;

function serve(more: (url: string) => Response | undefined = () => undefined) {
  const saved: unknown[] = [];
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (init?.method === 'PUT') { saved.push(JSON.parse(String(init.body))); return new Response(null, { status: 204 }); }
    return more(url) ?? (url.endsWith('/recipes') ? Response.json(recipes) : url.endsWith('/foods') ? Response.json(table) : new Response(null, { status: 404 }));
  });
  return saved;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const value = (label: RegExp) => (screen.getByLabelText(label) as HTMLInputElement).value;

test('her tarifin resmi vardır, ev ölçüsü çeyreğe yuvarlanır', () => {
  expect(recipes.filter((r) => !picture(r))).toEqual([]);
  expect([0.05, 0.5, 1, 1.5, 2.74, 12.4].map(quarters)).toEqual(['¼', '½', '1', '1½', '2¾', '12']);
  expect(amount(apple, apple.ingredients[0], apple.servings * 2)).toContain(`${apple.ingredients[0].grams * 2} g`);
});

test('süzgeçler yazdığını tutar, öneri Türkiye saatine uyar', () => {
  for (const [meal] of meals()) {
    expect(ofMeal(recipes, meal, 'lowCarb').every((r) => Math.round(r.perServing.carbs) <= 20)).toBe(true);
    expect(ofMeal(recipes, meal, 'quick').every((r) => r.prepMinutes + r.cookMinutes <= 30)).toBe(true);
    expect(ofMeal(recipes, meal, 'noGluten').some((r) => r.contains.includes('gluten'))).toBe(false);
  }
  const at = (time: string) => suggestion(recipes, `2026-12-23T${time}:00+03:00`)?.meal;
  expect(['07:00', '12:00', '16:00', '18:30', '23:00'].map(at)).toEqual(['breakfast', 'lunch', 'snack', 'dinner', 'snack']);
});

test('tarif sayfası porsiyonun karbonhidratını, malzemeleri ve besin değerlerini gösterir', async () => {
  serve();
  render(<Recipes />);
  const strip = within(await screen.findByRole('region', { name: 'Ara öğün' }));
  const card = strip.getByRole('button', { name: new RegExp(apple.name) });
  expect(card.textContent).toContain('17 g karbonhidrat');
  fireEvent.click(card);
  expect(document.activeElement?.textContent).toBe(apple.name);
  expect(screen.queryByRole('region', { name: 'Ara öğün' })).toBeNull();
  expect(screen.getByText('17 g')).toBeTruthy();
  click('Porsiyonu artır');
  expect(screen.getByText(`${apple.servings + 1} porsiyon`)).toBeTruthy();
  // Porsiyon sayısı bir porsiyonun karbonhidratını değiştirmez.
  expect(screen.getByText('17 g')).toBeTruthy();
  click('Besin değerleri');
  expect(screen.getByText('İçinde var: Yer fıstığı')).toBeTruthy();
  expect(screen.getByText(/düşük şekeri düzeltmek için uygun değildir/)).toBeTruthy();
  // Öğün ekleyemeyen kişide düğme yoktur.
  expect(screen.queryByRole('button', { name: 'Öğüne ekle' })).toBeNull();
  click('Tariflere dön');
  await waitFor(() => expect(document.activeElement).toBe(card));
});

test('tarifler alınamazsa yeniden denenir', async () => {
  let down = true;
  serve((url) => (down && url.endsWith('/recipes') ? new Response(null, { status: 500 }) : undefined));
  render(<Recipes />);
  await screen.findByText(/Tarifler alınamadı/);
  down = false;
  click('Yeniden dene');
  await screen.findByRole('region', { name: 'Kahvaltı' });
});

test('tarif öğüne yalnız porsiyonla girer ve kişi onaylamadan kaydedilmez', async () => {
  const saved = serve();
  render(<EntryForm personal={false} type="meal" pick={fromRecipe(apple)} day="2026-12-23" today="2026-12-23" now="2026-12-23T14:00:00+03:00" onClose={() => {}} onSaved={() => {}} onDeleted={() => {}} />);
  const row = within(await screen.findByRole('group', { name: apple.name }));
  expect(within(row.getByLabelText('Birim')).getAllByRole('option').map((o) => o.textContent)).toEqual(['porsiyon']);
  fireEvent.click(row.getByRole('button', { name: 'Artır' }));
  expect(value(/^Karbonhidrat \(g\)/)).toBe('');
  click('Kaydet');
  expect(saved).toEqual([]);
  click('Tahmini forma yaz');
  expect(value(/^Karbonhidrat \(g\)/)).toBe(String(Math.round(apple.perServing.carbs * 1.5)));
  expect(value(/Ne yendi/)).toBe(apple.name);
});

test('tahminden de tarif seçilir', async () => {
  serve();
  render(<EntryForm personal={false} type="meal" day="2026-12-23" today="2026-12-23" now="2026-12-23T14:00:00+03:00" onClose={() => {}} onSaved={() => {}} onDeleted={() => {}} />);
  click(/Yiyecek seç, karbonhidratı hesapla/);
  fireEvent.click(await screen.findByRole('button', { name: 'Tariflerden seç' }));
  const strip = within(await screen.findByRole('region', { name: 'Ara öğün' }));
  fireEvent.click(strip.getByRole('button', { name: new RegExp(apple.name) }));
  click('Öğüne ekle');
  expect(await screen.findByRole('group', { name: apple.name })).toBeTruthy();
});

test('bölümden seçilen tarif günlükteki öğün formunu açar', async () => {
  serve((url) => (url.endsWith('/session') ? Response.json({ personal: false, signedIn: true }) : url.includes('/days/') ? Response.json(read('expected/day-2026-12-23')) : undefined));
  render(<App />);
  fireEvent.click(await screen.findByRole('button', { name: 'Tarifler' }));
  const strip = within(await screen.findByRole('region', { name: 'Ara öğün' }));
  fireEvent.click(strip.getByRole('button', { name: new RegExp(apple.name) }));
  click('Öğüne ekle');
  expect(await screen.findByRole('group', { name: apple.name })).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Kayıt ekle' })).toBeTruthy();
});
