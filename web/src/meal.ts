import type { Food, FoodTable, Measure, PhotoItem } from './api';
import { parseNumber } from './format';
import { tr } from './i18n';

/** Miktarın nasıl belirlendiği; belirsizlik payı buna bağlıdır. Sayı, porsiyon listesindeki sıradır. */
export type Unit = 'photo' | 'weighed' | number;
/** `seen`: yiyecek fotoğraftan geldi; `test` ise uydurmadır ve miktarı düzeltilse de öyle kalır. */
export interface Pick { name: string; carbsPer100g: number; margin: number; portions: Food['portions']; amount: string; unit: Unit; measure?: Measure; seen?: 'photo' | 'test' }
export interface Total { carbs: number; low: number; high: number }

export const fromList = (f: Food): Pick => (f.portions.length ? { ...f, amount: '1', unit: 0 } : { ...f, amount: '', unit: 'weighed' });

export const fromPhoto = (item: PhotoItem, table: FoodTable, test = false): Pick => ({
  ...item, portions: table.foods.find((f) => f.id === item.food)?.portions ?? [], amount: String(item.grams), unit: 'photo', seen: test ? 'test' : 'photo',
});

/** Miktarı okunamayan yiyecekte undefined. */
export function estimate(p: Pick, table: FoodTable): Total | undefined {
  const amount = parseNumber(p.amount);
  if (Number.isNaN(amount)) return undefined;
  const grams = typeof p.unit === 'number' ? amount * p.portions[p.unit].grams : amount;
  const margin = p.unit === 'weighed' ? table.weighedMargin : p.unit === 'photo' ? Math.max(p.margin, table.photoMargin) : p.margin;
  const carbs = (grams * p.carbsPer100g) / 100;
  return { carbs, low: carbs * (1 - margin), high: carbs * (1 + margin) };
}

/** Payların hepsi aynı yöne sapabilir; bu yüzden aralıklar toplanır. Bir miktar bile okunamazsa toplam yoktur. */
export function total(picks: Pick[], table: FoodTable): Total | undefined {
  const parts = picks.map((p) => estimate(p, table));
  if (!parts.length || parts.includes(undefined)) return undefined;
  const sum = (key: keyof Total) => Math.round(parts.reduce((n, t) => n + t![key], 0));
  return { carbs: sum('carbs'), low: sum('low'), high: sum('high') };
}

const plain = (text: string) => text.toLocaleLowerCase('tr').normalize('NFD').replace(/\p{M}/gu, '').replaceAll('ı', 'i');

/** Türkçe harf yazılmasa da bulur; adı aramayla başlayan önce gelir. */
export function search(foods: Food[], text: string): Food[] {
  const wanted = plain(text.trim());
  if (!wanted) return [];
  return foods.filter((f) => plain(f.name).includes(wanted))
    .sort((a, b) => Number(plain(b.name).startsWith(wanted)) - Number(plain(a.name).startsWith(wanted))).slice(0, 8);
}

/** Küçültür ve yeniden JPEG yapar; konum gibi fotoğraf bilgileri böylece sunucuya gitmez. */
export async function shrink(file: Blob, longEdge = 1280): Promise<Blob> {
  const image = await createImageBitmap(file);
  const scale = Math.min(1, longEdge / Math.max(image.width, image.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(image.width * scale);
  canvas.height = Math.round(image.height * scale);
  canvas.getContext('2d')!.drawImage(image, 0, 0, canvas.width, canvas.height);
  image.close();
  return new Promise((done, fail) => canvas.toBlob((b) => (b ? done(b) : fail(new Error(tr('JPEG yapılamadı')))), 'image/jpeg', 0.85));
}
