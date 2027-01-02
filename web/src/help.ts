// Acil numaralar uygulamanın içindedir: internet, giriş veya konum izni olmadan görünür.
import numbers from '../../contract/emergency-numbers.json';
import { csrf, SignedOut } from './api';
import { requestHeaders } from './diary';
import { decimalMark, language, tr } from './i18n';

export type PlaceKind = 'hospital' | 'pharmacy';
export interface Place { name?: string; phone?: string; address?: string; emergency?: boolean; hours?: string; dutyUntil?: string; latitude: number; longitude: number; distanceM: number }
export interface PlacesView { test: boolean; country?: string; duty: 'off' | 'failed' | 'listed'; places: Place[] }
export interface Spot { latitude: number; longitude: number }

const known = numbers as Record<string, string>;
export const FALLBACK = '112';
/** Listede olmayan ülkenin numarası uydurulmaz. */
export const emergencyNumber = (country: string): string | undefined => known[country];

export const countryName = (code: string) => new Intl.DisplayNames([language()], { type: 'region' }).of(code) ?? code;
/** Türkiye başta, gerisi seçilen dilin alfabesiyle. */
export const countries = () =>
  Object.keys(known).map((code) => ({ code, name: countryName(code) })).sort((a, b) => Number(b.code === 'TR') - Number(a.code === 'TR') || a.name.localeCompare(b.name, language()));

const KEY = 'yardim-ulkesi';
export const savedCountry = () => { try { return localStorage.getItem(KEY) ?? 'TR'; } catch { return 'TR'; } };
export const keepCountry = (code: string) => { try { localStorage.setItem(KEY, code); } catch { /* Saklanamazsa sonraki açılışta Türkiye seçilidir. */ } };

/** Yaklaşık 100 metre; daha kesin konum cihazdan çıkmaz. */
const round = (degrees: number) => Math.round(degrees * 1000) / 1000;

export function locate(): Promise<Spot> {
  return new Promise((resolve, reject) => {
    if (!navigator.geolocation) return reject(new Error(tr('Bu tarayıcı konum veremiyor.')));
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => resolve({ latitude: round(coords.latitude), longitude: round(coords.longitude) }),
      (e) => reject(new Error(e.code === 1 ? tr('Konum izni verilmedi.') : tr('Konum bulunamadı.'))),
      { timeout: 15_000, maximumAge: 60_000 },
    );
  });
}

export async function findPlaces(kind: PlaceKind, spot: Spot, signal?: AbortSignal): Promise<PlacesView> {
  const response = await fetch('/api/v1/places', {
    method: 'POST', signal, headers: { 'Content-Type': 'application/json', ...csrf(), ...requestHeaders() }, body: JSON.stringify({ kind, ...spot }),
  }).catch(() => { throw new Error(tr('Sunucuya ulaşılamadı.')); });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(tr('Arama servisi yanıt vermedi.'));
  return response.json();
}

export const formatDistance = (metres: number) =>
  metres < 950 ? tr('yaklaşık {0} m', Math.max(100, Math.round(metres / 100) * 100)) : tr('yaklaşık {0} km', (metres / 1000).toFixed(1).replace('.', decimalMark()));

/** Türkiye dışında haritada İngilizce sözcük daha çok yerde sonuç verir. */
export const mapSearch = (kind: PlaceKind, country: string) =>
  `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(country === 'TR' ? { hospital: 'acil servis hastane', pharmacy: 'nöbetçi eczane' }[kind] : kind)}`;
export const directions = ({ latitude, longitude }: Place) => `https://www.google.com/maps/dir/?api=1&destination=${latitude},${longitude}`;
export const dial = (phone: string) => `tel:${phone.replace(/[^+\d]/g, '')}`;
