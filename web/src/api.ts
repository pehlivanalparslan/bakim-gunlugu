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

export async function fetchDay(day: string, signal?: AbortSignal): Promise<DayView> {
  const response = await fetch(`/api/v1/days/${day}`, { signal });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

/** Kullanıcının "ayrı doz" onayını kaydeder veya geri alır. */
export async function setSeparate(id: string, otherId: string, separate: boolean): Promise<void> {
  const response = await fetch(`/api/v1/insulin/${encodeURIComponent(id)}/separate-from/${encodeURIComponent(otherId)}`,
    { method: separate ? 'PUT' : 'DELETE' });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
}

export type EntryType = 'meal' | 'fingerstick' | 'insulin';
export interface Entry { type: EntryType; effectiveAt: string; glucoseMgDl?: number; mealName?: string; carbsG?: number; units?: number }

/** Kaydı ekler veya aynı kimlikli kaydı düzeltir; yinelenen istek ikinci kayıt oluşturmaz. */
export const saveEntry = (id: string, entry: Entry) =>
  send(id, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(entry) },
    'Kaydedildiği doğrulanamadı. Yeniden Kaydet\'e basın; kayıt iki kez eklenmez.');

export const deleteEntry = (id: string) =>
  send(id, { method: 'DELETE' }, 'Silindiği doğrulanamadı. Yeniden deneyin.');

/** Hata iletisi kullanıcıya gösterilir: sunucu kaydı geri çevirdiyse nedeni, yoksa genel ileti. */
async function send(id: string, init: RequestInit, failure: string): Promise<void> {
  const response = await fetch(`/api/v1/entries/${id}`, init).catch(() => undefined);
  if (response?.ok) return;
  const problem = response?.status === 400 ? await response.json().catch(() => undefined) : undefined;
  throw new Error(problem?.detail ? `Kaydedilmedi: ${problem.detail}.` : failure);
}
