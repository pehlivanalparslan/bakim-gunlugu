// contract/openapi.yaml ile aynı tipler.
export interface Source { kind: 'sensor' | 'meter' | 'pump' | 'loop' | 'manual'; name: string }
export type Status = 'recommended' | 'started' | 'completed' | 'partial' | 'cancelled';
export interface CareEvent {
  type: 'sensor' | 'fingerstick' | 'meal' | 'insulin';
  id: string;
  sourceEventId: string;
  source: Source;
  effectiveAt: string;
  receivedAt: string;
  verification: 'verified' | 'unverified' | 'conflict';
  unit?: string;
  value?: number;
  name?: string;
  consumedCarbsG?: number;
  delivery?: 'bolus' | 'microbolus' | 'basal';
  status?: Status;
  requestedUnits?: number;
  deliveredUnits?: number;
  countedUnits?: number;
  carriedOver?: boolean;
  splitEstimate?: boolean;
  rateUnitsPerHour?: number;
  endsAt?: string;
  possibleDuplicateOf?: string;
  separateConfirmable?: boolean;
  separateFrom?: string;
  editable?: boolean;
  mergedFrom?: { source: Source; sourceEventId: string; receivedAt: string; status: Status; deliveredUnits?: number }[];
}
export interface Gap { code: 'PENDING' | 'UNKNOWN_AMOUNT' | 'CONFLICT' | 'POSSIBLE_DUPLICATE' | 'CANCELLED_AMOUNT' | 'BASAL_UNFINISHED' | 'BASAL_UNSPLIT' | 'BASAL_HOLE'; count?: number }
export interface DayView {
  day: string;
  today: string;
  now: string;
  summary: { total?: number; bolus?: number; microbolus?: number; basal?: number; lastBolusId?: string; estimated?: boolean; gaps: Gap[] };
  events: CareEvent[];
}

/** Oturum kapanmış; giriş ekranı gösterilir. */
export class SignedOut extends Error {}

export interface Session { personal: boolean; accountExists: boolean; signedIn: boolean }

export async function fetchSession(signal?: AbortSignal): Promise<Session> {
  const response = await fetch('/api/v1/session', { signal });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

/** Sunucunun verdiği CSRF belirteci; örnek kipte yoktur. */
export function csrf(): Record<string, string> {
  const token = /(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1];
  return token ? { 'X-XSRF-TOKEN': decodeURIComponent(token) } : {};
}

export async function fetchDay(day: string, signal?: AbortSignal): Promise<DayView> {
  const response = await fetch(`/api/v1/days/${day}`, { signal });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

/** Kullanıcının "ayrı doz" onayını kaydeder veya geri alır. */
export async function setSeparate(id: string, otherId: string, separate: boolean): Promise<void> {
  const response = await fetch(`/api/v1/insulin/${encodeURIComponent(id)}/separate-from/${encodeURIComponent(otherId)}`,
    { method: separate ? 'PUT' : 'DELETE', headers: csrf() });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
}

export type EntryType = 'meal' | 'fingerstick' | 'insulin';
export interface Entry { type: EntryType; effectiveAt: string; glucoseMgDl?: number; mealName?: string; carbsG?: number; units?: number }

/** Kaydı ekler veya aynı kimlikli kaydı düzeltir; yinelenen istek ikinci kayıt oluşturmaz. */
export const saveEntry = (id: string, entry: Entry) =>
  send(`entries/${id}`, 'PUT', entry, 'Kaydedildiği doğrulanamadı. Yeniden Kaydet\'e basın; kayıt iki kez eklenmez.', 'Kaydedilmedi: ');

export const deleteEntry = (id: string) =>
  send(`entries/${id}`, 'DELETE', undefined, 'Silindiği doğrulanamadı. Yeniden deneyin.', 'Silinmedi: ');

const OFFLINE = 'Sunucuya ulaşılamadı. Çalıştığını kontrol edip yeniden deneyin.';
export const signIn = (password: string) => send('session', 'POST', { password }, OFFLINE);
export const createAccount = (setupCode: string, password: string) => send('account', 'POST', { setupCode, password }, OFFLINE);
export const signOut = () => send('session', 'DELETE', undefined, 'Çıkış yapılamadı. Yeniden deneyin.');

/** Hata iletisi kullanıcıya gösterilir: sunucu isteği geri çevirdiyse nedeni, yoksa genel ileti. */
export async function send(path: string, method: string, body: unknown, failure: string, prefix = ''): Promise<void> {
  const response = await fetch(`/api/v1/${path}`, {
    method,
    headers: { ...csrf(), ...(body !== undefined && { 'Content-Type': 'application/json' }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  }).catch(() => undefined);
  if (response?.ok) return;
  if (response?.status === 401) throw new SignedOut('Oturum kapandı. Bu pencereyi kapatıp yeniden giriş yapın; yazdıklarınız kaydedilmedi.');
  const problem = response && response.status < 500 ? await response.json().catch(() => undefined) : undefined;
  throw new Error(problem?.detail ? `${prefix}${problem.detail}.` : failure);
}
