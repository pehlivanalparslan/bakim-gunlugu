import { parseNumber } from './format';
import type { Measure } from './api';

/** Etikette okunan bir sözcük. Uçlar sözcüğün orta çizgisidir (piksel), `h` yüksekliğidir; eğik çekilen etikette iki ucun y değeri farklıdır. */
export interface Word { text: string; x0: number; y0: number; x1: number; y1: number; h: number }
/** Etiketteki değerin neye göre yazıldığı: 100 g (ml) veya bir porsiyon. */
export type Basis = 'per100' | 'portion';
/** `sure` değilse sayının yanındaki "g" okunamadı; g harfi 9 sanılmış olabilir. */
interface Read { value: number; sure: boolean }
/** `loose`: sayı okundu ama hangi sütuna ait olduğu anlaşılamadı; kişi seçer. */
type Values = { [key in Basis | 'loose']?: Read };

export interface LabelReading {
  /** Karbonhidrat satırı, okunduğu gibi. */
  line: string;
  /** Başlıktan karbonhidrat satırına kadar olan bölüm; kişi sayıyı bununla karşılaştırır. */
  top: number;
  bottom: number;
  /** Okunan yazıların solu ve sağı; yanda okunamayan bir sütun kalabileceği için bütün satırlara bakılır. */
  left: number;
  right: number;
  carbs: Values;
  /** Yalnız sağlama için. */
  others: { sugar: Values; fat: Values; protein: Values; energy: Values };
  portion?: number;
  measure: Measure;
  /** ABD biçimi: toplam karbonhidrat lifi de içerir. */
  withFibre: boolean;
  /** Etikette hazırlanmış ürünün değeri de olabilir. */
  prepared: boolean;
}

type Kind = 'carbs' | 'sugar' | 'fat' | 'protein' | 'energy' | 'fibre' | 'other';
interface Mention { kind: Kind; start: number; end: number }
interface Row { text: string; raw: string; x: number[]; y: number; h: number; top: number; bottom: number; mentions: Mention[]; free: string }
interface Column { basis: Basis; x: number }
interface Found { x: number; index: number; text: string; match: RegExpMatchArray }

const FOLD: Record<string, string> = {
  İ: 'i', I: 'i', ı: 'i', ş: 's', ç: 'c', ğ: 'g', ö: 'o', ü: 'u', â: 'a', î: 'i', û: 'u', '–': '-', '’': "'", '‘': "'",
  // Bazı okuyucular Latin harfi yerine aynı görünen Kiril harfini verir.
  а: 'a', о: 'o', с: 'c', е: 'e', р: 'p', х: 'x', к: 'k', т: 't', н: 'h', в: 'b', г: 'r', у: 'y',
};
/** Her karakter tam bir ASCII karaktere döner; böylece konumlar korunur. */
const fold = (text: string) => [...text.normalize('NFC')].map((char) => {
  const lower = FOLD[char] ?? char.toLowerCase();
  const plain = FOLD[lower] ?? lower;
  return /^[ -~]$/.test(plain) ? plain : '?';
}).join('')
  .replace(/[0-9oil]+[.,][0-9oil]+/g, (n) => (/\d/.test(n) ? n.replace(/o/g, '0').replace(/[il]/g, '1') : n));

function distance(a: string, b: string): number {
  let row = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    const next = [i];
    for (let j = 1; j <= b.length; j++) next[j] = Math.min(row[j] + 1, next[j - 1] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    row = next;
  }
  return row[b.length];
}
/** Sözcük, birkaç harfi yanlış okunsa da `target` ile başlıyor mu? */
const near = (word: string, target: string, errors: number) =>
  [-1, 0, 1].some((more) => distance(word.slice(0, target.length + more), target) <= errors);

function kindOf(word: string): Kind | undefined {
  if (near(word, 'karbonhidrat', 2) || near(word, 'carbohydrate', 2) || /^carbs?$/.test(word)) return 'carbs';
  if (near(word, 'sekerler', 1) || /^(seker|sugars?)$/.test(word)) return 'sugar';
  if (near(word, 'protein', 1)) return 'protein';
  if (/^(yag|yaglar|fats?)$/.test(word)) return 'fat';
  if (/^(enerji|energy|calories|kcal|kj)$/.test(word)) return 'energy';
  if (/^(lif|lifi|posa|fibre|fiber)$/.test(word)) return 'fibre';
  if (/^(doymus|saturate[sd]?|trans|tuz|salt|sodyum|sodium|polioller|polyols|nisasta|starch)$/.test(word)) return 'other';
  return undefined;
}

function mentionsIn(text: string): Mention[] {
  const found = [...text.matchAll(/[a-z0-9]+/g)].flatMap((m): Mention[] => {
    if (!/[a-z].*[a-z]/.test(m[0])) return [];
    const kind = kindOf(m[0].replace(/0/g, 'o').replace(/1/g, 'i'));
    return kind ? [{ kind, start: m.index, end: m.index + m[0].length }] : [];
  });
  // "Enerji ve besin öğeleri" bir değer satırı değil, tablonun başlığıdır.
  const energy = /kcal|kj|calories/.test(text);
  return found.filter((m, i) => (m.kind !== 'energy' || energy)
    // "Doymuş yağ" yağın kendisi değildir.
    && !(m.kind === 'fat' && found[i - 1]?.kind === 'other' && m.start - found[i - 1].end <= 2));
}

const middle = (list: number[]) => [...list].sort((a, b) => a - b)[Math.floor(list.length / 2)];

function toRows(words: Word[]): Row[] {
  const slope = middle(words.filter((w) => w.x1 - w.x0 > 2 * w.h).map((w) => (w.y1 - w.y0) / (w.x1 - w.x0))) ?? 0;
  const placed = words.filter((w) => w.text.trim()).map((w) => ({ ...w, text: w.text.trim(), y: (w.y0 + w.y1) / 2 - (slope * (w.x0 + w.x1)) / 2 }))
    .sort((a, b) => a.y - b.y);
  const groups: (typeof placed)[] = [];
  for (const word of placed) {
    const last = groups[groups.length - 1];
    const y = last && last.reduce((sum, w) => sum + w.y, 0) / last.length;
    if (last && word.y - y <= 0.5 * Math.min(word.h, middle(last.map((w) => w.h)))) last.push(word);
    else groups.push([word]);
  }
  return groups.map((group) => {
    // Aynı yazı bir kez satır, bir kez sözcük olarak verilmiş olabilir.
    const kept = group.filter((w, i) => !group.some((o, j) => i !== j && o.text.includes(w.text) && (o.text.length > w.text.length || j < i)
      && o.x0 <= w.x0 + w.h / 2 && o.x1 >= w.x1 - w.h / 2)).sort((a, b) => a.x0 - b.x0);
    let text = '';
    const x: number[] = [];
    for (const w of kept) {
      if (text) { text += ' '; x.push(w.x0); }
      const chars = fold(w.text);
      for (let i = 0; i < chars.length; i++) x.push(w.x0 + ((i + 0.5) * (w.x1 - w.x0)) / chars.length);
      text += chars;
    }
    const mentions = mentionsIn(text);
    return {
      text, x, mentions, raw: kept.map((w) => w.text).join(' '), y: middle(kept.map((w) => w.y)), h: middle(kept.map((w) => w.h)),
      top: Math.min(...kept.map((w) => Math.min(w.y0, w.y1) - w.h / 2)), bottom: Math.max(...kept.map((w) => Math.max(w.y0, w.y1) + w.h / 2)),
      // Net ağırlık porsiyon değildir. Besin adından sonrası da başlık değildir.
      free: /(^|[^a-z])(net|agirlik|agirligi|weight)([^a-z]|$)/.test(text) ? '' : text.slice(0, mentions[0]?.start ?? text.length),
    };
  });
}

const find = (row: Row, pattern: RegExp): Found[] => [...row.free.matchAll(pattern)].map((match) => ({
  x: (row.x[match.index] + row.x[match.index + match[0].length - 1]) / 2, index: match.index, text: match[0], match,
}));
const HUNDRED = /(?<![\d.,])100 ?(gram[a-z]*|gr|m[li1]|[a-z9])(?:da|de)?(?![a-z0-9])/g;
const PORTION = /(?<![a-z])(porsiyon|portion|serving|servis|adet|dilim|biskuvi|gofret|bardak|paket|kase|kutu|sise|bar(?![a-z]))/g;
const AMOUNT = /(?<![\d.,/])(\d{1,3}(?:[.,]\d)?) ?(gram|gr|g|m[li1])(?![a-z])/g;
/** Parantez içindeki "(55 g)" bazen "(559)" okunur. */
const BRACKETED = /(?<=\( ?)(\d{1,3}(?:[.,]\d)?) ?(9)(?= ?[^a-z0-9 ]|$)/g;
const amounts = (row: Row) => [...find(row, AMOUNT), ...find(row, BRACKETED)].filter((a) => Number(a.match[1]) !== 100);

/** Bir besinin satırındaki sayılar, soldan sağa. */
function numbers(row: Row, kind: Kind): (Read & { x: number })[] {
  const first = row.mentions.findIndex((m) => m.kind === kind);
  if (first < 0) return [];
  const { start, end } = row.mentions[first];
  const stop = row.mentions.find((m, i) => i > first && m.kind !== kind)?.start ?? row.text.length;
  // "440 kcal" ayrı satırda, adı yazılmadan durabilir.
  const from = kind === 'energy' ? row.mentions[first - 1]?.end ?? 0 : end;
  const section = row.text.slice(from, stop);
  const before = row.text.slice(kind === 'energy' ? start : end, stop).split(/\d/)[0];
  const given = kind === 'energy' ? /kcal|calories/.test(before) && !/kj/.test(before) : /(^|[^a-z])(gram|gr|g)([^a-z]|$)/.test(before);
  const all = [...section.matchAll(/(% ?)?(?<![a-z\d.,])(\d{1,4}(?: ?[.,] ?\d{1,2})?)(?!\d|[.,]\d) ?(%(?! ?\d)|(?<= )9(?!\d|[.,]| ?[g%])|9?[a-z]+)?/g)].flatMap((m) => {
    // "58 g" bazen "58 9" veya "58 9g" okunur.
    const unit = (m[3] ?? '').replace(/^9(?=[a-z])/, '');
    if (m[1] || unit === '%') return [];
    const known = kind === 'energy' ? unit === 'kcal' : /^(g|gr|gram|grams|q)$/.test(unit);
    if (!known && (/^(mg|mcg|kj|kcal|ml)$/.test(unit) || (kind === 'energy' && !given))) return [];
    // "7A8g" bir sayının parçasıdır, 7 değildir.
    if (!known && /[a-z]/.test(unit) && !m[0].includes(` ${m[3]}`)) return [];
    const at = from + m.index + m[0].indexOf(m[2]);
    return [{ digits: m[2].replace(/ /g, '').replace(',', '.'), known, x: (row.x[at] + row.x[at + m[2].length - 1]) / 2 }];
  });
  const units = all.some((n) => n.known);
  return all.filter((n) => (!units || n.known || n.digits.endsWith('9')) && !(all.length > 1 && n.digits === '100')).map((n) => {
    const sure = n.known || given;
    // "62,5 g" çoğu kez "62,59" okunur.
    const nine = !sure && n.digits.endsWith('9') && (Number(n.digits) > 100 || /\.\d\d$/.test(n.digits));
    return { value: Number(nine ? n.digits.slice(0, -1) : n.digits), sure, x: n.x };
  });
}

/** Sayıları sütunlarına dağıtır. Emin olunmayan sayı bir sütuna yazılmaz. */
function assign(list: (Read & { x: number })[], columns: Column[]): Values {
  if (!list.length) return {};
  const read = ({ value, sure }: Read): Read => ({ value, sure });
  // Virgülü ve birimi birlikte kaybolmuş sayı ("18,7 g" yerine "1879") düzeltilemez.
  const usable = (values: Values): Values => (Object.fromEntries(Object.entries(values).filter(([, n]) => n.sure || n.value <= 100)));
  if (!columns.length) return list.length === 1 ? usable({ loose: read(list[0]) }) : {};
  const same = columns.every((c) => c.basis === columns[0].basis);
  if (list.length === 1 && same) return usable({ [columns[0].basis]: read(list[0]) });
  const pairs: [Basis, Read][] = [];
  if (list.length === columns.length) list.forEach((n, i) => pairs.push([columns[i].basis, n]));
  else if (list.length === 1 || columns.length === 1) {
    const by = list.flatMap((n) => columns.map((c) => ({ n, c, d: Math.abs(n.x - c.x) }))).sort((a, b) => a.d - b.d);
    if (by[0].d < 0.5 * by[1].d) pairs.push([by[0].c.basis, by[0].n]);
    else return list.length === 1 ? usable({ loose: read(list[0]) }) : {};
  } else {
    // Fazla sayı, "%7" gibi başka bir sütunun yanlış okunmuş değeridir.
    for (const c of columns) {
      const [first, second] = [...list].sort((a, b) => Math.abs(a.x - c.x) - Math.abs(b.x - c.x));
      if (Math.abs(first.x - c.x) < 0.5 * Math.abs(second.x - c.x)) pairs.push([c.basis, first]);
    }
  }
  const values: Values = {};
  for (const basis of ['per100', 'portion'] as const) {
    const own = pairs.filter(([b]) => b === basis).map(([, n]) => n);
    if (own.length && own.every((n) => n.value === own[0].value)) values[basis] = read(own[0]);
  }
  return usable(values);
}

/** Yan yana duran eşleşmeler tek başlıktır. */
function merge(found: Found[], gap: number): number[] {
  const groups: number[][] = [];
  for (const { x } of [...found].sort((a, b) => a.x - b.x)) {
    const last = groups[groups.length - 1];
    if (last && x - last[last.length - 1] < gap) last.push(x);
    else groups.push([x]);
  }
  return groups.map((g) => (g[0] + g[g.length - 1]) / 2);
}

const closest = <T,>(list: T[], far: (item: T) => number): T | undefined => list.reduce<T | undefined>((a, b) => (a === undefined || far(b) < far(a) ? b : a), undefined);

function portionWeight(rows: Row[], at: number, header?: Row): Found | undefined {
  const named = rows.map((row, i) => ({ row, i, words: find(row, PORTION) })).filter((r) => r.words.length).sort((a, b) => Math.abs(a.i - at) - Math.abs(b.i - at));
  for (const { row, words } of named) {
    const own = amounts(row);
    if (own.length) return own.find((a) => a.index > words[0].index) ?? own[own.length - 1];
  }
  for (const { i, words } of named) {
    const beside = [rows[i - 1], rows[i + 1]].filter((r) => r && Math.abs(r.y - rows[i].y) <= 2 * r.h).flatMap(amounts);
    if (beside.length) return closest(beside, (a) => Math.abs(a.x - words[0].x));
  }
  return header && amounts(header)[0];
}

/** Okunan sözcüklerden besin etiketinin karbonhidrat satırını bulur. Hiç yoksa undefined. */
export function readLabel(words: Word[]): LabelReading | undefined {
  const rows = toRows(words);
  const candidates = rows.map((row, i) => ({ row, i, list: numbers(row, 'carbs') })).filter(({ row }) => row.mentions.some((m) => m.kind === 'carbs'));
  const main = candidates.find((c) => c.list.some((n) => n.sure)) ?? candidates.find((c) => c.list.length) ?? candidates[0];
  if (!main) return undefined;
  const { row: line, i: at } = main;

  const heads = rows.map((row, i) => ({ row, i, found: find(row, HUNDRED) })).filter((r) => r.found.length);
  const head = heads.filter((r) => r.i <= at).pop() ?? heads[0];
  const columns: Column[] = head ? merge(head.found, 4 * head.row.h).map((x) => ({ basis: 'per100', x })) : [];
  const words100 = head ? rows.filter((r) => Math.abs(r.y - head.row.y) <= r.h) : [rows.slice(0, at + 1).filter((r) => find(r, PORTION).length).pop()];
  const portions = words100.flatMap((r) => (r ? [...find(r, PORTION), ...amounts(r)] : []));
  if (portions.length) columns.push({ basis: 'portion', x: merge(portions, 4 * line.h)[0] });
  columns.sort((a, b) => a.x - b.x);

  const weight = portionWeight(rows, at, head?.row);
  const values = (kind: Kind) => rows.map((r) => assign(numbers(r, kind), columns)).find((v) => Object.keys(v).length) ?? {};
  const shown = [line, ...(head && head.i <= at ? [head.row] : [])];
  return {
    line: line.raw, top: Math.min(...shown.map((r) => r.top)) - line.h, bottom: Math.max(...shown.map((r) => r.bottom)) + line.h,
    left: Math.min(...rows.map((r) => r.x[0])) - 2 * line.h, right: Math.max(...rows.map((r) => r.x[r.x.length - 1])) + 2 * line.h,
    carbs: assign(main.list, columns),
    others: { sugar: values('sugar'), fat: values('fat'), protein: values('protein'), energy: values('energy') },
    portion: weight && Number(weight.match[1].replace(',', '.')),
    measure: (head ? head.found[0].match[1] : weight?.match[2]) ?.startsWith('m') ? 'ml' : 'g',
    withFibre: /total carb/.test(line.text),
    prepared: rows.some((r) => /hazirlan|prepared|pisirilmis|cooked/.test(r.text)),
  };
}

/** Kişinin onayladığı etiket. Boş `basis`: neye göre yazıldığı seçilmedi. */
export interface LabelDraft { name: string; carbs: string; basis?: Basis; portion: string; measure: Measure }

export const emptyLabel = (): LabelDraft => ({ name: '', carbs: '', portion: '', measure: 'g' });

const text = (n?: number) => (n === undefined ? '' : String(n));

export function draftOf(reading: LabelReading, format: (n: number) => string): LabelDraft {
  const basis = reading.carbs.per100 ? 'per100' : reading.carbs.portion ? 'portion' : undefined;
  const value = reading.carbs[basis ?? 'loose']?.value;
  return { name: '', carbs: value === undefined ? '' : format(value), basis, portion: reading.portion === undefined ? text() : format(reading.portion), measure: reading.measure };
}

/** Sütun değişince o sütunda okunan sayı gelir; okunmadıysa yazılan kalır. */
export function withBasis(draft: LabelDraft, basis: Basis, reading: LabelReading | undefined, format: (n: number) => string): LabelDraft {
  const read = reading?.carbs[basis]?.value;
  return { ...draft, basis, carbs: read === undefined ? draft.carbs : format(read) };
}

/** 100 g'daki karbonhidrat; eksik veya olanaksızsa undefined. Yoğun şurupta 100 ml, 100 g'dan ağırdır. */
export function per100(draft: LabelDraft): number | undefined {
  const carbs = parseNumber(draft.carbs), portion = parseNumber(draft.portion);
  if (Number.isNaN(carbs) || !draft.basis || (draft.portion.trim() && !(portion > 0))) return undefined;
  if (draft.basis === 'portion' && Number.isNaN(portion)) return undefined;
  const result = draft.basis === 'per100' ? carbs : (carbs / portion) * 100;
  return result <= (draft.measure === 'ml' ? 150 : 100) ? result : undefined;
}

export type Doubt = 'unit' | 'sugar' | 'energy' | 'columns' | 'fibre' | 'prepared';

/** Yazılan sayı etiketin geri kalanıyla tutuyor mu? Uyarı kaydı engellemez; sessizlik de sayının doğru olduğunu göstermez. */
export function doubts(draft: LabelDraft, reading?: LabelReading): Doubt[] {
  const carbs = parseNumber(draft.carbs), portion = parseNumber(draft.portion);
  if (!reading || Number.isNaN(carbs)) return [];
  const found: Doubt[] = [];
  const read = reading.carbs[draft.basis ?? 'loose'] ?? reading.carbs.loose;
  if (read && !read.sure && read.value === carbs) found.push('unit');
  if (draft.basis) {
    const { basis } = draft;
    const [sugar, fat, protein, energy] = (['sugar', 'fat', 'protein', 'energy'] as const).map((k) => reading.others[k][basis]?.value);
    if (sugar !== undefined && sugar > carbs + 0.5) found.push('sugar');
    if (fat !== undefined && protein !== undefined && energy !== undefined
      && Math.abs(4 * carbs + 4 * protein + 9 * fat - energy) > Math.max(15, 0.2 * energy)) found.push('energy');
    const other = reading.carbs[basis === 'per100' ? 'portion' : 'per100']?.value;
    if (other !== undefined && portion > 0) {
      const expected = basis === 'per100' ? (carbs * portion) / 100 : (carbs / portion) * 100;
      if (Math.abs(expected - other) > Math.max(basis === 'per100' ? 1 : 100 / portion, 0.1 * other)) found.push('columns');
    }
  }
  if (reading.withFibre) found.push('fibre');
  if (reading.prepared) found.push('prepared');
  return found;
}
