import { useSyncExternalStore } from 'react';

/** Yalnız bu tarayıcıda saklanır; sağlık verisi içermez. */
export interface Prefs { text: 100 | 125 | 150 | 175; contrast: boolean; big: boolean; speak: boolean; /** Tahmini seyir eğrisi */ forecast: boolean }
const KEY = 'erisilebilirlik';
const USUAL: Prefs = { text: 100, contrast: false, big: false, speak: false, forecast: true };
export const TEXT_SIZES = [100, 125, 150, 175] as const;

function load(): Prefs {
  try {
    const saved = JSON.parse(localStorage.getItem(KEY) ?? '{}') as Partial<Prefs>;
    return {
      text: TEXT_SIZES.includes(saved.text!) ? saved.text! : 100,
      contrast: saved.contrast === true, big: saved.big === true, speak: saved.speak === true, forecast: saved.forecast !== false,
    };
  } catch {
    return USUAL;
  }
}

let current = load();
const listeners = new Set<() => void>();
const moreContrast = () => (typeof matchMedia === 'function' ? matchMedia('(prefers-contrast: more)') : undefined);

export const prefs = () => current;

/** Cihazın "daha fazla karşıtlık" ayarı açıksa seçim gerekmeden uygulanır. */
export function applyPrefs() {
  const root = document.documentElement;
  // Yüzde, tarayıcının kendi yazı boyutu ayarının üstüne eklenir.
  root.style.fontSize = current.text === 100 ? '' : `${current.text}%`;
  // Çok büyük yazıda yan yana duranlar alt satıra geçer.
  root.toggleAttribute('data-large', current.text >= 150);
  root.toggleAttribute('data-contrast', current.contrast || !!moreContrast()?.matches);
  root.toggleAttribute('data-big', current.big);
}

export function startPrefs() {
  applyPrefs();
  moreContrast()?.addEventListener('change', applyPrefs);
}

export function setPrefs(change: Partial<Prefs>) {
  current = { ...current, ...change };
  try { localStorage.setItem(KEY, JSON.stringify(current)); } catch { /* Gizli pencerede saklanamayabilir; bu oturumda yine geçerlidir. */ }
  applyPrefs();
  listeners.forEach((l) => l());
}

export const usePrefs = () => useSyncExternalStore((l) => { listeners.add(l); return () => { listeners.delete(l); }; }, prefs);
