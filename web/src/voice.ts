// Sesli komutların anlamı. Aynı kurallar Android ve iPhone'da da vardır; üçü de contract/voice-cases.json ile sınanır.
// Emin olunmayan miktar veya saat tahmin edilmez, boş bırakılır. Hiçbir komut kendiliğinden kayıt oluşturmaz.
import english from '../../contract/voice-en.json';
import type { EntryType, InsulinKind } from './api';
import { language } from './i18n';

export type Unsure = 'amount' | 'time' | 'weight';
export type Addable = 'exercise' | 'hypo' | 'ketone' | 'medicine' | 'change' | 'sleep' | 'weight' | 'pressure' | 'hba1c' | 'note';
export type Place = 'live' | 'diary' | 'report' | 'care' | 'tasks' | 'news' | 'sharing' | 'settings' | 'today' | 'previous' | 'next';
/** delivery yalnız insülinin türü söylendiyse vardır. */
export interface SpokenEntry { kind: 'entry'; type: EntryType; amount?: number; delivery?: InsulinKind; name?: string; minutesAgo?: number; time?: string; unsure?: Unsure[] }
export type Command =
  | SpokenEntry
  | { kind: 'add'; what: Addable }
  | { kind: 'ask'; what: 'glucose' | 'insulin' | 'carbs' | 'now' }
  | { kind: 'go'; to: Place }
  | { kind: 'refused'; why: 'two' | 'notDone' | 'pump' }
  | { kind: 'help' }
  | { kind: 'unknown' };

const ONES = ['sıfır', 'bir', 'iki', 'üç', 'dört', 'beş', 'altı', 'yedi', 'sekiz', 'dokuz'];
const TENS = ['', 'on', 'yirmi', 'otuz', 'kırk', 'elli', 'altmış', 'yetmiş', 'seksen', 'doksan'];
const DIGITS = /^\d+(\.\d+)?$/;

/** Başka dildeki sözü Türkçe kuralların tanıdığı sözcüklere çevirir; kurallar contract dosyasındadır ve üç uygulamada ortaktır. */
class Phrasebook {
  private readonly clean: [RegExp, string][];
  private readonly rules: [RegExp, string][];
  readonly names: Record<string, string>;
  constructor(file: { clean: string[][]; rules: string[][]; names: Record<string, string> }) {
    this.clean = file.clean.map(([pattern, to]) => [new RegExp(pattern, 'gu'), to]);
    // Kural yalnız bütün sözcüğe uyar.
    this.rules = file.rules.map(([pattern, to]) => [new RegExp(`(?<= )(?:${pattern})(?= )`, 'gu'), to]);
    this.names = file.names;
  }
  /** Tanınmayan sözcük "~" ile işaretlenir; Türkçe bir sözcüğe benzese de karışmaz. */
  words(text: string): string[] {
    const plain = tidy(this.clean.reduce((said, [pattern, to]) => said.replace(pattern, to), signs(text.toLowerCase())));
    const said = this.rules.reduce((rest, [pattern, to]) => rest.replace(pattern, to).replace(/ +/g, ' '), ` ${plain.join(' ')} `);
    return said.split(' ').filter(Boolean).map((w) => (w.startsWith('@') ? w.slice(1) : /^[\d~]/.test(w) ? w : `~${w}`));
  }
}
let book: Phrasebook | undefined;
const phrasebook = () => (language() === 'en' ? (book ??= new Phrasebook(english)) : undefined);

/** ",5" yarımdır, 5 değil; "1,500" binlik mi ondalık mı belli olmadığından iki sayı sayılır. */
const signs = (text: string) => text.replace(/(^|\s)-(?=[\d.,])/g, '$1 eksi ').replace(/(^|\s)[.,](?=\d)/g, '$1 0.').replace(/(\d)[.,](?=\d{3}(?!\d))/g, '$1 ').replace(/(\d),(?=\d)/g, '$1.');
const tidy = (text: string) => text
  .replace(/(\d)(?=[a-zçğıöşü])/g, '$1 ')
  .replace(/[^\p{L}\d.:]+|[.:](?!\d)|(?<!\d)[.:]/gu, ' ')
  .trim().split(/\s+/)
  .filter(Boolean);

/** Kesme işaretinden sonrası ektir; bitişik yazılan birim ayrılır. "12:30" ve "2,5" tek sözcüktür. */
const words = (text: string) => tidy(signs(text.toLocaleLowerCase('tr')).replace(/['’][a-zçğıöşü]+/g, ' ').replace(/mg\s*\/\s*dl/g, ' mg '));

interface Num { value: number; next: number }
/** list[i] konumunda başlayan sayı. "altı" gibi sözcükler ve "iki yüz on beş", "iki virgül beş", "4 buçuk" okunur. */
function numberAt(list: string[], i: number): Num | undefined {
  let value: number, next = i + 1;
  const word = list[i];
  if (word === undefined) return undefined;
  if (word === 'yarım') return { value: 0.5, next };
  if (DIGITS.test(word)) {
    value = Number(word);
    if (word.includes('.')) return { value, next };
  } else {
    const whole = wholeAt(list, i);
    if (!whole) return undefined;
    ({ value, next } = whole);
  }
  if (list[next] === 'buçuk') return { value: value + 0.5, next: next + 1 };
  if (list[next] === 'virgül' || list[next] === 'nokta') {
    let zeros = '', at = next + 1;
    while (list[at] === 'sıfır') { zeros += '0'; at++; }
    const part = list[at] !== undefined && /^\d+$/.test(list[at]) ? { value: list[at], next: at + 1 } : wholeAt(list, at);
    if (part) return { value: Number(`${value}.${zeros}${part.value}`), next: part.next };
  }
  return { value, next };
}

/** Sözcükle söylenen 0–999. */
function wholeAt(list: string[], i: number): Num | undefined {
  let at = i, value = 0;
  if (list[at] === 'sıfır') return { value: 0, next: at + 1 };
  const one = ONES.indexOf(list[at]);
  if (list[at] === 'yüz') { value = 100; at++; } else if (one > 1 && list[at + 1] === 'yüz') { value = one * 100; at += 2; }
  const ten = TENS.indexOf(list[at]);
  if (ten > 0) { value += ten * 10; at++; }
  const last = ONES.indexOf(list[at]);
  if (last > 0) { value += last; at++; }
  return at === i ? undefined : { value, next: at };
}

const numbers = (list: string[]) => {
  const found: (Num & { from: number })[] = [];
  for (let i = 0; i < list.length;) {
    const n = numberAt(list, i);
    if (n) found.push({ ...n, from: i });
    i = n ? n.next : i + 1;
  }
  return found;
};

const MEAL_TIMES = ['sabah', 'öğle', 'öğlen', 'akşam', 'gece'];
const VAGUE = ['dün', 'yarın', 'evvelsi', 'sabah', 'sabahleyin', 'öğlen', 'öğle', 'öğleden', 'akşam', 'akşamüstü', 'gece', 'ikindi', 'önce', 'sonra', 'demin', 'geçen'];
const two = (n: number) => String(n).padStart(2, '0');

/** Zamanı ayırır; kalan sözcükler miktar ve ad içindir. "Sekizde" sabah da akşam da olabilir, seçilmez. */
function takeTime(input: string[]): { rest: string[]; minutesAgo?: number; time?: string; unsure: boolean } {
  let rest = [...input], minutesAgo: number | undefined, time: string | undefined, unsure = false, found = 0;
  for (let i = 0; i < rest.length; i++) {
    // "1 saat 10 dakika önce"
    let at = i, minutes = 0;
    for (let part = rest[at] === 'çeyrek' ? { value: 0.25, next: at + 1 } : numberAt(rest, at); part; part = numberAt(rest, at)) {
      const unit = rest[part.next];
      if (unit === 'saat') minutes += part.value * 60;
      else if (unit === 'dakika' || unit === 'dk') minutes += part.value;
      else break;
      at = part.next + 1;
    }
    if (at > i && (rest[at] === 'önce' || rest[at] === 'evvel')) {
      minutesAgo = Math.round(minutes);
      found++;
      rest.splice(i, at + 1 - i);
      i--;
      continue;
    }
    // Çeviri, öğleden önce mi sonra mı olduğu söylenen saati "kesin" diye yazar.
    const sure = rest[i] === 'kesin';
    const spoken = sure || rest[i] === 'saat';
    const first = spoken ? i + 1 : i;
    const clock = /^(\d{1,2})([:.])(\d{2})$/.exec(rest[first] ?? '');
    if (clock && (spoken || clock[2] === ':')) {
      found++;
      const hour = Number(clock[1]);
      if ((sure || hour > 12 || clock[1].startsWith('0')) && hour < 24 && Number(clock[3]) < 60) time = `${clock[1]}:${clock[3]}`;
      else unsure = true;
      rest.splice(i, first + 1 - i);
      i--;
    } else if (spoken) {
      const plain = rest.map((w) => w.replace(/(?<=.{2})[dt][ea]$/, ''));
      const hour = numberAt(plain, first);
      if (!hour) continue;
      // "saat on dört 3 ünite" sözünde 3 dakika değil dozdur; dakika ancak ekiyle veya iki basamakla kesindir.
      const minute = numberAt(plain, hour.next);
      const amount = minute && /^(ünite|gram|gr|g|mg|karbonhidrat)/.test(rest[minute.next] ?? '');
      const isMinute = minute && !amount && minute.value >= 10 && minute.value < 60;
      found++;
      if (hour.value > 12 && hour.value < 24 && Number.isInteger(hour.value * 2) && (!minute || amount || isMinute)) {
        time = `${two(Math.floor(hour.value))}:${two(isMinute ? minute.value : hour.value % 1 * 60)}`;
      } else unsure = true;
      rest.splice(i, (isMinute ? minute.next : hour.next) - i);
      i--;
    }
  }
  rest = rest.filter((word, i) => {
    const meal = MEAL_TIMES.includes(word) && /^(yeme|kahvalt)/.test(rest[i + 1] ?? '');
    if (!VAGUE.includes(word) || meal) return true;
    if (word === 'önce' && rest[i - 1] === 'az') return false;
    unsure = true;
    return false;
  });
  if (unsure || found > 1) return { rest, unsure: true };
  return { rest, minutesAgo, time, unsure };
}

const has = (list: string[], pattern: RegExp) => list.some((w) => pattern.test(w));
const INSULIN = /^(insülin|ünite|bolus|doz|novorapid|humalog|fiasp|apidra|lyumjev)/;
const GLUCOSE = /^(şeker|şekerim|şekeri|şekerimi|şekerin|şekerimiz|glikoz.*|glukoz.*)$/;
const CARBS = /^karb/;
const MEAL = /^(öğün|yeme[kğ]|kahvalt|atıştır)/;
const ATE = /^(yedim|yedik|içtim|içti|içtik)$/;
const BASAL = /^(lantus|levemir|tresiba|toujeo|basaglar|abasaglar|bazal|basal)/;
const RAPID = /^(novorapid|humalog|fiasp|apidra|lyumjev|bolus|hızlı$)/;
/** Pompanın bazal hızı kalemle yapılan doz değildir. */
const BASAL_RATE = /^(hız|hızı|hızım|hızını|hızımı|oran.*|geçici)$/;
const MEDICINE = /^(ila[cç]|hap|tablet|mg$)/;
const DO = /^(ekle|kaydet|gir|yaz|yaptım|yaptı|vurdum|aldım|ölçtüm|ölçtü|ölçüm|yedim|içtim)/;
const CORRECTED = /^(değil|veya|yada|ya|yok|pardon|eksi|çeyrek|bin|belki|galiba|yaklaşık|sanırım|herhalde|olabilir.*|sız(dı|mış).*|boşa|dök.*|mmol)$/;
const NOT_DONE = /((ma|me)(dı|di|du|dü)(m|k)?|(aca|ece)(ğım|ğim|ğız|ğiz)|(ı|i|u|ü)c[ae]m)$|^(yap|vur|al|ye|yi|iç|ver)(y?alım|y?elim|s[ıiuü]n|sa.*|se.*)$|^(yapacak|vuracak|alacak|verecek)$|^(yapma|kaydetme|ekleme|girme|yazma|vazgeç|iptal|sil|lazım|gerek.*|unut.*)$/;
/** Planlanan, atlanan, önerilen, vazgeçilen veya kalemde kalan doz da verilmiş doz değildir. */
const PLANNED = /^((yap|vur|al|ver)(ıl|ul|ın|il)?(aca|ece)k|(yap|vur|al|ver|yiy|iç)(aca|ece)(kt[ıi]|ks[ıi]n)|(yap|vur|al|iç|ver)[ae]?m[ae](?!k|dan|den)|yeme(m$|m[ıi]ş|z)|(yap|vur|al|ye|iç|ver)m[ıiuü]yor|(yap|vur|al|ver)(ar|ur|ır|ir)([ıiuü][mz]|d[ıi].*|s[ıiuü]n.*|lar)?$|(yap|vur|al|iç|ver|yiy)[ae]bil|(yap|vur|al|ver)(ıl|ul|ın|il)s[ıiuü]n|(yap|vur|al|ver)[ıiuü]yordu|üzere|niyet|dedi(m|ler)?$|söyledi|plan|düşün[dmü]|ist(e|iyor)|hedefl|öner|atla|kaçır|unut|ertele|vazgeç|hazırla|eğer$|yarın|neredeyse|kalsın|kal(dı|mış|an)|san(dım|mış|ıyor))/;
const REFILL = /^(rezervuar|kartuş)/;
const CHANGED = /^(değiş|doldur|tak)/;
const ADVICE = /^(yapmalı|yapayım|yapsam|vurayım|vursam|vurmalı|alayım|almalı|yemeli|yiyeyim|yesem|hesapla)/;
const QUESTION = /^(kaç|ne|nedir|neydi|nasıl|m[ıiuü]|m[ıiuü]y.*|kaçtı|kaçta)$/;

const ADD: [RegExp, Addable][] = [
  [/^(hipo|belirti)/, 'hypo'], [/^keton/, 'ketone'], [/^ila[cç]/, 'medicine'], [/^(set|seti|setimi|sensör|kateter|rezervuar|pil)/, 'change'],
  [/^(egzersiz|spor|yürüyüş|koşu|antrenman)/, 'exercise'], [/^(uyku|uyudu)/, 'sleep'], [/^(kilo|kilom)$/, 'weight'], [/^tansiyon/, 'pressure'],
  [/^(hba|hemoglobin|a1c)/, 'hba1c'],
];
const GO: [RegExp, Place][] = [
  [/^rapor/, 'report'], [/^(bakım|acil|kart)/, 'care'], [/^görev/, 'tasks'], [/^haber/, 'news'], [/^paylaş/, 'sharing'], [/^(ayar|erişilebilir)/, 'settings'],
  [/^canlı/, 'live'], [/^günlü[kğ]/, 'diary'], [/^(dün|dünü|dünkü|önceki)$/, 'previous'], [/^sonraki$/, 'next'], [/^bugün/, 'today'],
];
const GO_WORDS = /^(aç|göster|git|geç|bak|ekran|sayfa|bölüm|gün|durum|okul|kart|dön|yarın)/;

const LIMITS: Record<EntryType, (n: number) => boolean> = {
  insulin: (n) => n > 0 && n <= 100, fingerstick: (n) => Number.isInteger(n) && n >= 20 && n <= 600, meal: (n) => n >= 0 && n <= 500,
};

export function understand(text: string): Command {
  const translated = phrasebook();
  const all = translated?.words(text) ?? words(text);
  // "Yedi" hem 7 hem yemektir; yalnız "çocuk makarna yedi" gibi sonda ve sayısız sözde yemek sayılır.
  if (all.length > 1 && all[all.length - 1] === 'yedi' && !has(all, INSULIN) && !has(all, GLUCOSE) && !has(all, CARBS) && !wholeAt(all, all.length - 2)) all[all.length - 1] = 'yedim';
  const any = (pattern: RegExp) => has(all, pattern);
  if (!all.length) return { kind: 'unknown' };
  if (all[0] === 'not' || (any(/^not$/) && any(DO))) return { kind: 'add', what: 'note' };
  if (any(/^(yardım|komutlar)/) || (any(/^söyleye/) && any(QUESTION))) return { kind: 'help' };
  if (any(ADVICE) || (any(/^ne$/) && any(/^yap(aca|ı)/))) return { kind: 'ask', what: 'now' };

  const acting = (word: RegExp) => any(word) && any(/^etkili$/);
  const longActing = any(BASAL) || (acting(/^uzun$/) && (any(INSULIN) || !any(MEDICINE))), rapid = any(RAPID) || acting(/^kısa$/);
  const insulin = any(INSULIN) || longActing, carbs = any(CARBS), ate = any(ATE), sugar = (any(GLUCOSE) && !ate) || onlyReading(all), meal = carbs || ate || any(MEAL);
  if (any(QUESTION)) {
    if (sugar) return { kind: 'ask', what: 'glucose' };
    if (insulin) return { kind: 'ask', what: 'insulin' };
    if (carbs) return { kind: 'ask', what: 'carbs' };
  }
  const { rest, minutesAgo, time, unsure: vague } = takeTime(all);
  const found = numbers(rest);
  if ((insulin || sugar || meal || found.length || any(/^ye(me|miye)/)) && (any(NOT_DONE) || any(PLANNED))) return { kind: 'refused', why: 'notDone' };
  if (insulin && (any(/^pompa/) || (any(BASAL) && any(BASAL_RATE))) && found.length) return { kind: 'refused', why: 'pump' };
  if (any(REFILL) || (any(CHANGED) && any(/^(set|sensör|kateter|pil)/))) return { kind: 'add', what: 'change' };

  const symptom = any(/^(hipo|belirti)/);
  const entry = (type: EntryType, amount: number | undefined, notes: Unsure[], name?: string): SpokenEntry => {
    const unsure: Unsure[] = [...notes, ...(vague ? ['time' as const] : [])];
    return { kind: 'entry', type, ...(amount !== undefined && { amount }), ...(name && { name }), ...(type === 'insulin' && (longActing || rapid) && { delivery: longActing ? 'longActing' as const : 'bolus' as const }), ...(minutesAgo !== undefined && { minutesAgo }), ...(time && { time }), ...(unsure.length && { unsure }) };
  };
  /** Doz ve şekerde tek bir sayı söylenmiş olmalı. */
  const single = (type: EntryType) => {
    if (!found.length) return entry(type, undefined, has(rest, CORRECTED) ? ['amount'] : []);
    const sure = found.length === 1 && !has(rest, CORRECTED) && LIMITS[type](found[0].value);
    return entry(type, sure ? found[0].value : undefined, sure ? [] : ['amount']);
  };
  if (found.length || (any(DO) && !symptom)) {
    // İki tür birden söylenirse hangisinin yapıldığı belli değildir.
    if (insulin && (carbs || ate || (sugar && found.length > 1) || (longActing && rapid))) return { kind: 'refused', why: 'two' };
    if (sugar && (carbs || ate)) return { kind: 'refused', why: 'two' };
    // "İnsülinden sonra şekerim 90" sözündeki sayı doz değildir.
    if (insulin && (!sugar || any(/^ünite/))) return single('insulin');
    if (sugar) return single('fingerstick');
    if (meal) return mealEntry(rest, entry, translated?.names);
  }
  if (symptom) return { kind: 'add', what: 'hypo' };
  if (sugar && any(/^düş/)) return { kind: 'ask', what: 'now' };
  if (sugar) return { kind: 'ask', what: 'glucose' };
  for (const [pattern, what] of ADD) if (any(pattern)) return { kind: 'add', what };
  // "Hava bugün çok güzel" bir gezinme komutu değildir: başka sözcük varsa anlaşılmadı denir.
  for (const [pattern, to] of GO) if (any(pattern) && all.every((w) => GO_WORDS.test(w) || GO.some(([p]) => p.test(w)))) return { kind: 'go', to };
  return { kind: 'unknown' };
}

/** "112 mg/dL": başka sözcük varsa miligram bir ilacın da olabilir. */
const onlyReading = (list: string[]) => list.includes('mg') && list.every((w) => w === 'mg' || DO.test(w) || DIGITS.test(w) || ONES.includes(w) || TENS.includes(w) || w === 'yüz');

const GRAM = /^(gram|gr|g)$/;
/** Gram yiyeceğin ağırlığı da olabilir; yalnız "karbonhidrat" sözcüğüyle söylenen sayı karbonhidrattır. */
function mealEntry(rest: string[], entry: (type: EntryType, amount: number | undefined, notes: Unsure[], name?: string) => SpokenEntry, names?: Record<string, string>): SpokenEntry {
  if (has(rest, CORRECTED)) return entry('meal', undefined, ['amount']);
  const found = numbers(rest);
  const carbs = found.flatMap((n) => {
    const unit = GRAM.test(rest[n.next] ?? '') ? n.next + 1 : n.next;
    if (CARBS.test(rest[unit] ?? '')) return [{ value: n.value, from: n.from, to: unit + 1 }];
    if (n.from > 0 && CARBS.test(rest[n.from - 1])) return [{ value: n.value, from: n.from - 1, to: unit }];
    return [];
  });
  const sure = carbs.length === 1 && LIMITS.meal(carbs[0].value);
  const kept = rest.filter((w, i) => !carbs.some((c) => i >= c.from && i < c.to) && !CARBS.test(w) && !ATE.test(w) && !DO.test(w) && w !== 'bugün');
  const weight = !carbs.length && found.some((n) => GRAM.test(rest[n.next] ?? ''));
  return entry('meal', sure ? carbs[0].value : undefined, sure ? [] : carbs.length ? ['amount'] : weight ? ['weight'] : [], mealName(kept, names));
}

function mealName(kept: string[], names?: Record<string, string>): string | undefined {
  const list = [...kept];
  let when = '';
  const at = list.findIndex((w) => MEAL.test(w));
  if (at >= 0) {
    const before = list[at - 1];
    if (/^kahvalt/.test(list[at])) when = 'Kahvaltı';
    else if (/^öğle/.test(before ?? '')) when = 'Öğle yemeği';
    else if (before === 'akşam') when = 'Akşam yemeği';
    else if (before === 'ara') when = 'Ara öğün';
    const paired = before !== undefined && (MEAL_TIMES.includes(before) || before === 'ara');
    list.splice(paired ? at - 1 : at, paired ? 2 : 1);
  }
  const small = /^(ve|ile|için|olarak|kayıt|yeni|bir|~(and|with|of|an?|for|at|in|on|from|by|some))$/;
  while (list.length && small.test(list[list.length - 1])) list.pop();
  while (list.length > 1 && small.test(list[0]) && !/^(bir|~an?|~some)$/.test(list[0])) list.shift();
  if (when) when = names?.[when] ?? when;
  const food = list.map((w) => names?.[w] ?? w.replace('~', '')).join(' ');
  const name = when && food ? `${when}: ${food}` : when || food.charAt(0).toLocaleUpperCase(names ? 'en' : 'tr') + food.slice(1);
  return name.slice(0, 100) || undefined;
}
