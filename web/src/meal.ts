import type { Food, FoodTable, FrequentMeal, Measure, PhotoItem } from './api';
import { formatNumber, parseNumber } from './format';
import { tr } from './i18n';

/** Miktarın nasıl belirlendiği; belirsizlik payı buna bağlıdır. Sayı, porsiyon listesindeki sıradır. */
export type Unit = 'photo' | 'weighed' | number;
/** `seen`: yiyecek fotoğraftan geldi; `test` ise uydurmadır ve miktarı düzeltilse de öyle kalır. `recipe`: gramı bilinmez, yalnız porsiyonla sayılır. */
export interface Pick { name: string; carbsPer100g: number; margin: number; portions: Food['portions']; amount: string; unit: Unit; measure?: Measure; seen?: 'photo' | 'test'; recipe?: boolean }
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

/**
 * Yazılan sözcüklerin hepsi adda geçmelidir; Türkçe harf yazılmasa da bulur, "ekmek" yazınca "ekmeği" de çıkar.
 * Sıra: adı aranan sözcükle başlayan, adı aramayla başlayan, bir sözcüğü aramayla başlayan, ötekiler.
 */
export function search(foods: Food[], text: string): Food[] {
  const words = plain(text).split(/\s+/).filter(Boolean);
  if (!words.length) return [];
  const wanted = words.join(' ');
  const rank = (name: string) =>
    name.startsWith(wanted) ? Number(/^\p{L}/u.test(name.slice(wanted.length))) : ` ${name}`.includes(` ${wanted}`) ? 2 : 3;
  return foods.map((food) => ({ food, name: plain(food.name) }))
    .filter(({ name }) => words.every((w) => name.includes(w) || (w.length > 2 && w.endsWith('k') && name.includes(`${w.slice(0, -1)}g`))))
    .sort((a, b) => rank(a.name) - rank(b.name)).map(({ food }) => food);
}

/** Besin tablosunun başlıkları, tablodaki sırayla. */
export const groups = (foods: Food[]): string[] => [...new Set(foods.flatMap((f) => f.group ?? []))];

/** Porsiyonunda sayılacak karbonhidrat yoksa toplamı değiştirmez. */
const hasCarbs = (f: Food) => ((f.portions[0]?.grams ?? 100) * f.carbsPer100g) / 100 >= 0.5;

/** Öne çıkarılan temel yiyecekler; sık yenenlerde olan yinelenmez. */
export const staples = (foods: Food[], often: Food[]): Food[] => foods.filter((f) => f.staple && !often.includes(f));

/** Sık yenen öğünlerin adında geçen, karbonhidratlı yiyecekler; tahmin formu öğün adına yiyecekleri virgülle yazar. */
export const eaten = (foods: Food[], meals: FrequentMeal[]): Food[] =>
  [...new Set(meals.flatMap((m) => foods.filter((f) => hasCarbs(f) && `, ${plain(m.name)}, `.includes(`, ${plain(f.name)}, `))))];

/** Listede adın yanında yazar: "1 dilim (25 g): 13 g karbonhidrat"; porsiyonu yoksa 100 gramdaki. */
export function hint(f: Food): string {
  const p = f.portions[0], unit = f.measure ?? 'g';
  return p ? tr('1 {0}: {1} g karbonhidrat', `${p.label} (${formatNumber(p.grams)} ${unit})`, Math.round((p.grams * f.carbsPer100g) / 100))
    : tr('100 {0}: {1} g', unit, formatNumber(f.carbsPer100g));
}

/** Porsiyonu yarım, gramı onar değiştirir; sıfıra inecekse undefined. */
export function stepped(p: Pick, up: boolean): string | undefined {
  const next = (parseNumber(p.amount) || 0) + (up ? 1 : -1) * (typeof p.unit === 'number' ? 0.5 : 10);
  return next > 0 ? formatNumber(next) : undefined;
}

/** Aynı yiyecek aynı porsiyonla yeniden eklenirse satır çoğalmaz, miktar artar. Uydurma sonuç gerçeğe karışmaz. */
export function put<T extends Pick>(picks: T[], added: T): T[] {
  const i = picks.findIndex((p) => typeof p.unit === 'number' && p.unit === added.unit && p.name === added.name && p.carbsPer100g === added.carbsPer100g
    && p.seen !== 'test' && !Number.isNaN(parseNumber(p.amount)));
  return i < 0 ? [...picks, added] : picks.map((p, j) => (j === i ? { ...p, amount: formatNumber(parseNumber(p.amount) + parseNumber(added.amount)) } : p));
}

/** Tahminin forma yazdığı öğün adı. */
export const mealNameOf = (picks: Pick[]): string => [...new Set(picks.map((p) => p.name))].join(', ').slice(0, 100).trim();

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
