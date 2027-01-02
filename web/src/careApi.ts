// contract/openapi.yaml ile aynı tipler ve bakım bölümünün istekleri.
import { csrf, send, SignedOut } from './api';
import { requestHeaders } from './diary';
import { tr } from './i18n';

export type Item = 'sensor' | 'set' | 'reservoir' | 'battery';
export type Status = 'ok' | 'soon' | 'due' | 'unrecorded';
export type Level = 'ok' | 'caution' | 'stop' | 'emergency';
export type Kind = 'change' | 'ketone' | 'exercise' | 'checkup' | 'supply' | 'sleep' | 'note' | 'question' | 'trip' | 'medicine' | 'hypo';
export type Place = 'home' | 'school' | 'bag' | 'other';
export type Role = 'responsible' | 'backup' | 'trained';
export interface CareInput {
  kind: Kind; at: string; item?: Item; lastsDays?: number; site?: string; ketoneMmolL?: number; vomiting?: boolean;
  name?: string; minutes?: number; test?: string; everyMonths?: number; valuePercent?: number; count?: number; expires?: string;
  place?: Place; text?: string; share?: boolean; startsOn?: string; endsOn?: string; done?: string[]; plan?: TripPlan;
  /** Yalnız hypo: bilinç kaybı, nöbet veya başkasının yardımı. */
  severe?: boolean;
}
export interface CareRecord extends CareInput { id: string; editable?: boolean }
export interface Advice { level: Level; title: string; steps: string[] }
export interface Card {
  name?: string; weightKg?: number; devices?: string; glucagon?: string; notes?: string; contacts?: { name: string; phone: string; role?: Role }[];
  supplies?: string; approvedOn?: string; approvedBy?: string; validUntil?: string; updatedAt?: string;
}
/** Parçanın bütün yerlerdeki toplamı; bitiş tahmini yoksa nedeni note içindedir. */
export interface Stock { item: Item; name: string; remaining: number; finishFrom?: string; finishTo?: string; note?: string }
/** country yoksa seyahat Türkiye içindedir. */
export interface TripPlan { country?: string; zone?: string; flight?: boolean; insulinPerDay?: number }
export interface Country { code: string; name: string; zones: { id: string; name: string }[] }
export interface Trip {
  recordId: string; name: string; startsOn: string; endsOn: string; days: number; country?: string; countryName?: string; note: string;
  steps: { code: string; on: string; text: string; done: boolean; due: boolean }[];
  guides: { title: string; lines: string[]; sources: { name: string; url: string }[] }[];
  items: { code: string; text: string; need?: number; inBag?: number; done: boolean }[];
}
export interface Supply { recordId: string; name: string; item?: Item; remaining: number; daysLeft?: number; expires?: string; status: 'ok' | 'low' | 'out' | 'expiring' | 'expired'; place?: Place }
export interface Checkup { test: string; everyMonths: number; recordId?: string; last?: string; next?: string; valuePercent?: number; status: Status }
export interface CareView {
  now: string;
  todos: { level: Level; text: string }[];
  devices: { item: Item; recordId?: string; changedAt?: string; dueAt?: string; site?: string; status: Status }[];
  sites: { site: string; lastUsedAt?: string }[];
  nextSite?: string;
  supplies: Supply[];
  checkups: Checkup[];
  ketone?: { recordId: string; at: string; ketoneMmolL: number; remeasureDue: boolean; advice: Advice };
  lowWatchUntil?: string;
  card: { card?: Card; sections: { title: string; steps: string[] }[]; status: 'ok' | 'soon' | 'expired' | 'undated' };
  records: CareRecord[];
  stocks: Stock[];
  trips: Trip[];
  /** Kişiyle paylaşılmayan bölüm. */
  hidden?: ('card' | 'care')[];
}
export interface ExerciseCheck { glucoseMgDl: number; ketoneMmolL?: number; falling: boolean; severeLow: boolean; loop: boolean }

export const ITEMS = (): Record<Item, string> => ({ sensor: tr('Sensör'), set: tr('İnfüzyon seti'), reservoir: tr('Rezervuar'), battery: tr('Pompa pili') });
/** İlk kayıtta önerilen süre; sonrakilerde kullanıcının son yazdığı kullanılır. */
export const DEFAULT_DAYS: Record<Item, number> = { sensor: 10, set: 3, reservoir: 3, battery: 14 };
export const SITES = (): Record<string, string> => ({
  abdomenLeft: tr('Karın sol'), abdomenRight: tr('Karın sağ'), thighLeft: tr('Uyluk sol'), thighRight: tr('Uyluk sağ'),
  armLeft: tr('Kol sol'), armRight: tr('Kol sağ'), buttockLeft: tr('Kalça sol'), buttockRight: tr('Kalça sağ'),
});
export const PLACES = (): Record<Place, string> => ({ home: tr('Ev'), school: tr('Okul'), bag: tr('Çanta'), other: tr('Başka yer') });
export const ROLES = (): Record<Role, string> => ({ responsible: tr('Sorumlu'), backup: tr('Yedek'), trained: tr('Eğitimli destek kişisi') });
export const TESTS = (): Record<string, string> => ({
  hba1c: 'HbA1c', kidney: tr('İdrarda albümin (böbrek)'), nerve: tr('Ayak ve sinir muayenesi'), thyroid: tr('Tiroit'), celiac: tr('Çölyak'), eye: tr('Göz dibi'), lipid: tr('Kan yağları'),
});

export async function fetchCare(signal?: AbortSignal): Promise<CareView> {
  const response = await fetch('/api/v1/care', { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

export async function fetchCountries(signal?: AbortSignal): Promise<Country[]> {
  const response = await fetch('/api/v1/care/countries', { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

const UNSURE = () => tr('Kaydedildiği doğrulanamadı. Yeniden Kaydet\'e basın; kayıt iki kez eklenmez.');
export const saveCare = (id: string, input: CareInput) => send(`care/records/${id}`, 'PUT', input, UNSURE(), tr('Kaydedilmedi: '));
export const deleteCare = (id: string) => send(`care/records/${id}`, 'DELETE', undefined, tr('Silindiği doğrulanamadı. Yeniden deneyin.'), tr('Silinmedi: '));
export const moveSupply = (id: string, newId: string, to: Place, count: number) =>
  send(`care/supplies/${id}/move`, 'POST', { newId, to, count }, tr('Taşındığı doğrulanamadı. Yeniden Taşı\'ya basın; adet iki kez taşınmaz.'), tr('Taşınmadı: '));
export const saveCard = (card: Card) => send('care/card', 'PUT', card, UNSURE(), tr('Kaydedilmedi: '));

export async function checkExercise(check: ExerciseCheck): Promise<Advice> {
  const response = await fetch('/api/v1/care/exercise-check', {
    method: 'POST', headers: { ...csrf(), ...requestHeaders(), 'Content-Type': 'application/json' }, body: JSON.stringify(check),
  });
  if (response.status === 401) throw new SignedOut(tr('Oturum kapandı. Yeniden giriş yapın.'));
  const body = await response.json().catch(() => undefined);
  if (!response.ok) throw new Error(response.status < 500 && body?.detail ? `${body.detail}.` : tr('Kontrol yapılamadı. Yeniden deneyin.'));
  return body;
}
