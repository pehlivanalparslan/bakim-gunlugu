// contract/openapi.yaml, Recipe. Karbonhidratı sunucu malzemelerin gramından hesaplar.
import { SignedOut } from './api';
import { requestHeaders } from './diary';
import { formatTime } from './format';
import { tr } from './i18n';
import type { Pick } from './meal';

export type RecipeMeal = 'breakfast' | 'lunch' | 'dinner' | 'snack';
export interface Ingredient { name: string; grams: number; amount?: number; unit?: string; carbs: number }
export interface Recipe {
  id: string; meal: RecipeMeal; name: string; about: string; servings: number; serving?: string; prepMinutes: number; cookMinutes: number; level: number; margin: number;
  perServing: { carbs: number; kcal: number; protein: number; fat: number; fiber: number }; contains: string[]; ingredients: Ingredient[]; steps: string[];
}

export async function fetchRecipes(signal?: AbortSignal): Promise<Recipe[]> {
  const response = await fetch('/api/v1/recipes', { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

const files = import.meta.glob<string>('../../contract/recipes/*.webp', { eager: true, query: '?url', import: 'default' });
export const picture = (r: Recipe): string | undefined => files[`../../contract/recipes/tarif-${r.id}.webp`];

export const meals = (): [RecipeMeal, string][] => [['breakfast', tr('Kahvaltı')], ['lunch', tr('Öğle yemeği')], ['dinner', tr('Akşam yemeği')], ['snack', tr('Ara öğün')]];

export type RecipeFilter = 'lowCarb' | 'quick' | 'noGluten';
export const filters = (): [RecipeFilter, string][] => [['lowCarb', tr('20 g karbonhidrata kadar')], ['quick', tr('30 dakikaya kadar')], ['noGluten', tr('Gluten içeren malzemesi yok')]];
const KEEPS: Record<RecipeFilter, (r: Recipe) => boolean> = {
  // Ekranda yazan, yuvarlanmış sayıya bakılır.
  lowCarb: (r) => Math.round(r.perServing.carbs) <= 20, quick: (r) => minutes(r) <= 30, noGluten: (r) => !r.contains.includes('gluten'),
};
export const ofMeal = (recipes: Recipe[], meal: RecipeMeal, filter?: RecipeFilter): Recipe[] => recipes.filter((r) => r.meal === meal && (!filter || KEEPS[filter](r)));

export const minutes = (r: Recipe): number => r.prepMinutes + r.cookMinutes;
export const difficulty = (r: Recipe): string => (r.level === 1 ? tr('Kolay') : r.level === 2 ? tr('Orta') : tr('Zor'));
export const range = (r: Recipe): string => `${Math.round(r.perServing.carbs * (1 - r.margin))}–${Math.round(r.perServing.carbs * (1 + r.margin))}`;

const ALLERGENS = (): Record<string, string> => ({
  egg: tr('Yumurta'), fish: tr('Balık'), gluten: tr('Gluten'), milk: tr('Süt'), nuts: tr('Kuruyemiş'), peanut: tr('Yer fıstığı'), sesame: tr('Susam'),
});
export const allergens = (r: Recipe): string => r.contains.map((c) => ALLERGENS()[c] ?? c).join(', ');

/** Türkiye saatine göre sıradaki öğün için her gün değişen bir tarif. */
export function suggestion(recipes: Recipe[], now: string): Recipe | undefined {
  const hour = Number(formatTime(now).slice(0, 2));
  const list = ofMeal(recipes, hour >= 4 && hour < 11 ? 'breakfast' : hour >= 11 && hour < 15 ? 'lunch' : hour >= 17 && hour < 22 ? 'dinner' : 'snack');
  // Türkiye saatinin günü, UTC+3.
  return list[Math.floor((Date.parse(now) / 1000 + 3 * 3600) / 86400) % list.length];
}

/** Ev ölçüsü mutfakta ölçülebilecek en yakın çeyreğe yuvarlanır; gram her zaman yanında yazar. */
export function quarters(value: number): string {
  const parts = value >= 10 ? Math.round(value) * 4 : Math.max(1, Math.round(value * 4));
  return `${parts < 4 ? '' : Math.floor(parts / 4)}${['', '¼', '½', '¾'][parts % 4]}`;
}

/** "1½ su bardağı · 300 g" */
export function amount(r: Recipe, i: Ingredient, servings: number): string {
  const scale = servings / r.servings, grams = `${Math.max(1, Math.round(i.grams * scale))} g`;
  return i.amount === undefined || i.unit === undefined ? grams : `${quarters(i.amount * scale)} ${i.unit} · ${grams}`;
}

/** Pişen yemeğin ağırlığı bilinmez; tarif yalnız porsiyonla eklenir. Porsiyon 100 g sayılır ki 100 gramdaki karbonhidrat porsiyondakine eşit olsun. */
export const fromRecipe = (r: Recipe): Pick => ({
  name: r.name, carbsPer100g: r.perServing.carbs, margin: r.margin, portions: [{ label: tr('porsiyon'), grams: 100 }], amount: '1', unit: 0, recipe: true,
});
