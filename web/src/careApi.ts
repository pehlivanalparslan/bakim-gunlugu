// contract/openapi.yaml ile aynı tipler ve bakım bölümünün istekleri.
import { csrf, send, SignedOut } from './api';

export type Item = 'sensor' | 'set' | 'reservoir' | 'battery';
export type Status = 'ok' | 'soon' | 'due' | 'unrecorded';
export type Level = 'ok' | 'caution' | 'stop' | 'emergency';
export type Kind = 'change' | 'ketone' | 'exercise' | 'checkup' | 'supply';
export interface CareInput {
  kind: Kind; at: string; item?: Item; lastsDays?: number; site?: string; ketoneMmolL?: number; vomiting?: boolean;
  name?: string; minutes?: number; test?: string; everyMonths?: number; valuePercent?: number; count?: number; expires?: string;
}
export interface CareRecord extends CareInput { id: string; editable?: boolean }
export interface Advice { level: Level; title: string; steps: string[] }
export interface Card { name?: string; weightKg?: number; devices?: string; glucagon?: string; notes?: string; contacts?: { name: string; phone: string }[] }
export interface Supply { recordId: string; name: string; item?: Item; remaining: number; daysLeft?: number; expires?: string; status: 'ok' | 'low' | 'out' | 'expiring' | 'expired' }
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
  card: { card?: Card; sections: { title: string; steps: string[] }[] };
  records: CareRecord[];
  /** Kişiyle paylaşılmayan bölüm. */
  hidden?: ('card' | 'care')[];
}
export interface ExerciseCheck { glucoseMgDl: number; ketoneMmolL?: number; falling: boolean; severeLow: boolean; loop: boolean }

export const ITEMS: Record<Item, string> = { sensor: 'Sensör', set: 'İnfüzyon seti', reservoir: 'Rezervuar', battery: 'Pompa pili' };
/** İlk kayıtta önerilen süre; sonrakilerde kullanıcının son yazdığı kullanılır. */
export const DEFAULT_DAYS: Record<Item, number> = { sensor: 10, set: 3, reservoir: 3, battery: 14 };
export const SITES: Record<string, string> = {
  abdomenLeft: 'Karın sol', abdomenRight: 'Karın sağ', thighLeft: 'Uyluk sol', thighRight: 'Uyluk sağ',
  armLeft: 'Kol sol', armRight: 'Kol sağ', buttockLeft: 'Kalça sol', buttockRight: 'Kalça sağ',
};
export const TESTS: Record<string, string> = {
  hba1c: 'HbA1c', kidney: 'İdrarda albümin (böbrek)', nerve: 'Ayak ve sinir muayenesi', thyroid: 'Tiroit', celiac: 'Çölyak', eye: 'Göz dibi', lipid: 'Kan yağları',
};

export async function fetchCare(signal?: AbortSignal): Promise<CareView> {
  const response = await fetch('/api/v1/care', { signal });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

const UNSURE = 'Kaydedildiği doğrulanamadı. Yeniden Kaydet\'e basın; kayıt iki kez eklenmez.';
export const saveCare = (id: string, input: CareInput) => send(`care/records/${id}`, 'PUT', input, UNSURE, 'Kaydedilmedi: ');
export const deleteCare = (id: string) => send(`care/records/${id}`, 'DELETE', undefined, 'Silindiği doğrulanamadı. Yeniden deneyin.', 'Silinmedi: ');
export const saveCard = (card: Card) => send('care/card', 'PUT', card, UNSURE, 'Kaydedilmedi: ');

export async function checkExercise(check: ExerciseCheck): Promise<Advice> {
  const response = await fetch('/api/v1/care/exercise-check', {
    method: 'POST', headers: { ...csrf(), 'Content-Type': 'application/json' }, body: JSON.stringify(check),
  });
  if (response.status === 401) throw new SignedOut('Oturum kapandı. Yeniden giriş yapın.');
  const body = await response.json().catch(() => undefined);
  if (!response.ok) throw new Error(response.status < 500 && body?.detail ? `${body.detail}.` : 'Kontrol yapılamadı. Yeniden deneyin.');
  return body;
}
