import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import { decimalMark, language, languageHeader, onLanguageChange, restoreLanguage, setLanguage, tr } from '../src/i18n';

const root = resolve(__dirname, '../..');
const json = (path: string) => JSON.parse(readFileSync(resolve(root, 'contract/i18n', path), 'utf8'));
const languages: { code: string }[] = json('languages.json');

/** tr() çağrısı içeren bütün kaynaklar. Yeni bir klasör açılırsa buraya eklenir. */
const SOURCES = ['web/src', 'backend-spring/src/main/java', 'community-spring/src/main/java', 'android/core/src/main/kotlin', 'android/app/src/main/kotlin', 'ios/App', 'ios/BakimCore/Sources', 'ios/Shared', 'ios/Widget', 'ios/Watch', 'ios/WatchWidget'];
/** tr() işlevinin kendisi. */
const DEFINITIONS = /\/(i18n\.ts|Texts\.java|Language\.kt|Language\.swift)$/;

const literal = `"(?:[^"\\\\\\n]|\\\\.)*"|'(?:[^'\\\\\\n]|\\\\.)*'`;
const unescape = (text: string) =>
  text.slice(1, -1).replace(/\\(?:u\{?([0-9a-fA-F]+)\}?|(.))/g, (_, code?: string, char?: string) =>
    code ? String.fromCodePoint(parseInt(code, 16)) : char === 'n' ? '\n' : char === 't' ? '\t' : char!);

/** Kaynaktaki çeviri anahtarları; trKey ile işaretlenen sabitler de sayılır, "a" + "b" birleştirilir. Anahtarı kodda yazmayan çağrı hatadır. */
function keysIn(file: string, source: string): string[] {
  const code = source.replace(/^\s*(\/\/|\/?\*).*$/gm, '');
  return [...code.matchAll(/(?<![\w.])tr(?:Key)?\(\s*/g)].map((call) => {
    const rest = code.slice(call.index + call[0].length);
    const found = new RegExp(`^(?:${literal})(?:\\s*\\+\\s*(?:${literal}))*(?=\\s*[,)])`).exec(rest);
    if (!found) throw new Error(`${file}: tr() içine metnin kendisi yazılmalı: ${rest.slice(0, 80)}`);
    return found[0].match(new RegExp(literal, 'g'))!.map(unescape).join('');
  });
}

/** Yiyecek ve porsiyon adları kodda değil, yiyecek tablosundadır. */
const foods: { group: string; name: string; portions: { label: string }[] }[] = JSON.parse(readFileSync(resolve(root, 'contract/foods.json'), 'utf8'));

/** Tariflerin metinleri de kendi dosyasındadır. */
const book: { ingredients: { name: string }[]; recipes: { name: string; about: string; serving?: string; ingredients: { unit?: string }[]; steps: string[] }[] } =
  JSON.parse(readFileSync(resolve(root, 'contract/recipes.json'), 'utf8'));
const recipeTexts = [...book.ingredients.map((i) => i.name), ...book.recipes.flatMap((r) => [r.name, r.about, r.serving ?? [], r.ingredients.flatMap((i) => i.unit ?? []), r.steps].flat())];

const used = new Set([...recipeTexts, ...foods.flatMap((f) => [f.group, f.name, ...f.portions.map((p) => p.label)]), ...SOURCES.flatMap((folder) =>
  readdirSync(resolve(root, folder), { recursive: true, encoding: 'utf8' })
    .map((name) => `${folder}/${name}`)
    .filter((name) => /\.(tsx?|java|kt|swift)$/.test(name) && !DEFINITIONS.test(name))
    .flatMap((name) => keysIn(name, readFileSync(resolve(root, name), 'utf8'))))]);

const places = (text: string) => [...new Set([...text.matchAll(/\{(\d+)/g)].map((m) => m[1]))].sort();
/** Eşikler, gramlar ve telefon numaraları çeviride değişmemelidir. */
const numbers = (text: string) => (text.replace(/\{[^}]*\}/g, ' ').match(/\d+(?:[.,:]\d+)*/g) ?? []).map((n) => n.replace(',', '.')).sort();

afterEach(() => setLanguage('tr'));

/** Kullanılan bütün metinleri listelemek için: METINLER=/tmp/metinler.json npx vitest run test/i18n.test.ts */
if (process.env.METINLER) writeFileSync(process.env.METINLER, JSON.stringify([...used].sort(), null, 1));

test('kaynak okuyucu birleştirilen ve kaçışlı metni tanır', () => {
  expect(keysIn('a', `tr("112'yi " + \n "ara") + tr('Taşı\\'ya bas', 1); str("x"); a.tr("y")`)).toEqual(["112'yi ara", "Taşı'ya bas"]);
  expect(() => keysIn('a', 'tr(title)')).toThrow('metnin kendisi');
});

for (const { code } of languages.filter((l) => l.code !== 'tr')) {
  const texts: Record<string, string> = json(`${code}.json`);

  test(`${code}: ekrandaki her metnin çevirisi vardır, fazlası yoktur`, () => {
    expect([...used].filter((key) => !texts[key]?.trim())).toEqual([]);
    expect(Object.keys(texts).filter((key) => !used.has(key))).toEqual([]);
  });

  test(`${code}: çeviride değişkenler ve sayılar aynıdır`, () => {
    for (const [key, text] of Object.entries(texts)) {
      expect(places(text), key).toEqual(places(key));
      expect(numbers(text), key).toEqual(numbers(key));
    }
  });

  test(`${code}: dosya sıralıdır; aynı anda eklenen metinler çakışmasın`, () => {
    expect(Object.keys(texts)).toEqual(Object.keys(texts).sort());
  });
}

test('dil değişince metin, ondalık işareti ve sunucuya bildirilen dil değişir, seçim saklanır', async () => {
  const changed = vi.fn();
  const stop = onLanguageChange(changed);
  expect([language(), decimalMark(), languageHeader()]).toEqual(['tr', ',', {}]);
  await setLanguage('en');
  expect(changed).toHaveBeenCalledOnce();
  expect([tr('Dil'), decimalMark(), languageHeader()]).toEqual(['Language', '.', { 'App-Language': 'en' }]);
  expect(document.documentElement.lang).toBe('en');
  stop();
  localStorage.setItem('dil', 'en');
  await setLanguage('tr');
  expect(tr('Dil')).toBe('Dil');
  localStorage.setItem('dil', 'en');
  await restoreLanguage();
  expect(language()).toBe('en');
});

test('çevirisi olmayan metin bütünüyle Türkçe kalır, değişkenler yine yerleşir', async () => {
  await setLanguage('en');
  expect(tr('Çevrilmemiş {0} metin, {1}', 3, '$&')).toBe('Çevrilmemiş 3 metin, $&');
  expect([1, 2].map((n) => tr('{0} {0|reading|readings}', n))).toEqual(['1 reading', '2 readings']);
});

test('bilinmeyen dilde Türkçe kalır', async () => {
  await setLanguage('xx');
  expect(language()).toBe('tr');
});
