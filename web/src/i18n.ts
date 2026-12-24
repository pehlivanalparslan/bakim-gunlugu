// Türkçe metin anahtardır; çeviriler contract/i18n içindedir ve sunucu, web, Android, iPhone aynı dosyayı okur.
import languages from '../../contract/i18n/languages.json';

type Texts = Record<string, string>;
export type LanguageCode = string;
export interface Choice { code: LanguageCode; name: string; decimal: string }

const DEFAULT = 'tr';
const STORED = 'dil';
/** Seçilmeyen dilin metinleri indirilmez. */
const files = import.meta.glob<Texts>(['../../contract/i18n/*.json', '!../../contract/i18n/languages.json'], { import: 'default' });
const listeners = new Set<() => void>();
let current: Choice = languages[0];
let texts: Texts = {};

export const choices: Choice[] = languages;
export const language = (): LanguageCode => current.code;
/** Yalnız gösterimde kullanılır; girişte virgül de nokta da kabul edilir. */
export const decimalMark = () => current.decimal;
/** Sunucunun yazdığı metinler de aynı dilde gelsin. */
export const languageHeader = (): Record<string, string> => (current.code === DEFAULT ? {} : { 'App-Language': current.code });

/** Çevirisi olmayan metin, yarım kalmasın diye bütünüyle Türkçe gösterilir. */
export function tr(text: string, ...values: (string | number)[]): string {
  return (texts[text] ?? text).replace(/\{(\d+)(?:\|([^|{}]*)\|([^|{}]*))?\}/g, (_, index: string, one?: string, many?: string) => {
    const value = String(values[Number(index)]);
    return one === undefined ? value : value === '1' ? one : many!;
  });
}

export async function setLanguage(code: LanguageCode): Promise<void> {
  const next = languages.find((l) => l.code === code) ?? languages[0];
  // Metinler inmeden dil değişmez; başarısız olursa önceki dil kalır.
  const loaded = next.code === DEFAULT ? {} : await files[`../../contract/i18n/${next.code}.json`]();
  current = next;
  texts = loaded;
  document.documentElement.lang = next.code;
  try { localStorage.setItem(STORED, next.code); } catch { /* Gizli pencerede seçim saklanmaz. */ }
  listeners.forEach((listener) => listener());
}

/** Uygulama çizilmeden önce çağrılır. Metinler alınamazsa Türkçe açılır. */
export async function restoreLanguage(): Promise<void> {
  let stored: string | null = null;
  try { stored = localStorage.getItem(STORED); } catch { /* Seçim yoktur. */ }
  if (stored && stored !== DEFAULT) await setLanguage(stored).catch(() => undefined);
}

export function onLanguageChange(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}
