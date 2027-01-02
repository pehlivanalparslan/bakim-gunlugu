// contract/openapi.yaml ile aynı tipler.
import { requestHeaders } from './diary';
import { languageHeader, tr } from './i18n';
import type { Me } from './me';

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
  delivery?: 'bolus' | 'microbolus' | 'basal' | 'longActing';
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
  summary: { total?: number; bolus?: number; microbolus?: number; basal?: number; longActing?: number; lastBolusId?: string; estimated?: boolean; gaps: Gap[] };
  events: CareEvent[];
  /** Kişiyle paylaşılmayan türler; "kayıt yok" ile karışmamalıdır. */
  hidden?: ('glucose' | 'insulin' | 'meals')[];
  /** Paylaşılmayan bölümün alanları yoktur. carbsG yalnız miktarı bilinen öğünlerin toplamıdır. */
  overview?: { readings?: number; averageMgDl?: number; lowestMgDl?: number; highestMgDl?: number; meals?: number; carbsG?: number; mealsWithoutCarbs?: number };
  /** Kişinin belirlediği aralık; belirlenmediyse veya şeker paylaşılmıyorsa yoktur. */
  target?: Target;
}
/** Son 30 günde yinelenen öğün; carbsG en son yazılan miktardır. */
export interface FrequentMeal { name: string; carbsG?: number; times: number }

/** Oturum kapanmış; giriş ekranı gösterilir. */
export class SignedOut extends Error {}

/** me: giriş yapan kişi ve izinleri. communityUrl: ayrı topluluk sayfası; kapalıysa yoktur. screen: cihaz eşlenmiş bir gece veya televizyon ekranıdır.
 *  manyDiaries: herkesin kendi hesabı vardır ve günlük seçilir (People.tsx).
 *  consent: açık rıza isteniyorsa vardır; givenAt yoksa kayıt alınmaz. */
export interface Session { personal: boolean; accountExists: boolean; signedIn: boolean; me?: Me; communityUrl?: string; screen?: boolean; manyDiaries?: boolean; consent?: { version: string; controller: string; place: string; givenAt?: string } }

/** diary verilmezse yalnız kişinin girişi sorulur; birden çok günlüklü sunucuda me ve consent.givenAt günlükle birlikte gelir. */
export async function fetchSession(signal?: AbortSignal, diary?: string): Promise<Session> {
  const response = await fetch('/api/v1/session', { signal, headers: { ...languageHeader(), ...(diary && { 'Diary-Id': diary }) } });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

/** Sunucunun verdiği CSRF belirteci; örnek kipte yoktur. */
export function csrf(): Record<string, string> {
  const token = /(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1];
  return token ? { 'X-XSRF-TOKEN': decodeURIComponent(token) } : {};
}

export async function fetchDay(day: string, signal?: AbortSignal): Promise<DayView> {
  const response = await fetch(`/api/v1/days/${day}`, { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

export interface Target { lowMgDl: number; highMgDl: number; goalPercent: number }
export interface Band { code: 'VERY_LOW' | 'LOW' | 'IN_RANGE' | 'HIGH' | 'VERY_HIGH'; fromMgDl?: number; toMgDl?: number; minutes: number; percent: number }
export interface HourBand { hour: number; p10: number; p25: number; median: number; p75: number; p90: number; days: number }
export interface ReportDay { day: string; measuredMinutes: number; belowPercent?: number; inRangePercent?: number; abovePercent?: number }
export interface Advice { kind: 'LOW' | 'HIGH' | 'VARIATION' | 'GOAL' | 'DATA'; title: string; finding: string; action: string }
export interface Report {
  days: number;
  from: string;
  to: string;
  now: string;
  target: Target;
  measuredMinutes: number;
  coveragePercent: number;
  daysWithData: number;
  bands: Band[];
  averageMgDl?: number;
  deviationMgDl?: number;
  variationPercent?: number;
  estimatedA1cPercent?: number;
  lowEpisodes?: number;
  highEpisodes?: number;
  previous?: { inRangePercent: number; coveragePercent: number };
  hours: HourBand[];
  daily: ReportDay[];
  sources: { name: string; readings: number }[];
  adviceDays: number;
  advice: Advice[];
}

export const fetchReport = (days: number, signal?: AbortSignal) => read<Report>(`reports/${days}`, signal);

/** Hesaplanamayan alan yoktur; nedeni notes içindedir. */
export interface MealOutcome {
  id: string;
  at: string;
  name?: string;
  carbsG?: number;
  state: 'measured' | 'ongoing' | 'mixed' | 'insufficient';
  startMgDl?: number;
  /** minutesBefore eksiyse bolus öğünden sonradır. */
  bolus?: { units: number; minutesBefore: number };
  peakMgDl?: number;
  peakMinute?: number;
  riseMgDl?: number;
  lowestMgDl?: number;
  lowestMinute?: number;
  notes: string[];
  points: { minute: number; mgDl: number }[];
  same?: { meals: number; medianRiseMgDl: number };
}
export interface MealGroup { meals: number; medianRiseMgDl: number; lows: number }
export interface MealOutcomes {
  days: number;
  from: string;
  to: string;
  now: string;
  target: Target;
  timing: { text: string; note: string; early?: MealGroup; late?: MealGroup };
  meals: MealOutcome[];
  similar: SimilarMeals[];
}
/** Aynı adı taşıyan öğünler. Yükselişler, en az iki öğün ölçüldüyse vardır. */
export interface SimilarMeals {
  name: string; meals: number; measured: number; lowestRiseMgDl?: number; medianRiseMgDl?: number; highestRiseMgDl?: number; lows: number; withEvents: number; mealIds: string[];
}

export interface SleepHours { sleepAt: string; wakeAt: string }
export interface SleepReport {
  days: number;
  from: string;
  to: string;
  now: string;
  target: Target;
  usual?: SleepHours;
  groups: { code: 'asleep' | 'wake' | 'awake'; title: string; measuredMinutes: number; averageMgDl?: number; belowPercent?: number; inRangePercent?: number; abovePercent?: number }[];
  sleeps: { recordId?: string; start: string; end: string; measuredMinutes: number; lowestMgDl?: number; lowMinutes: number }[];
  notes: string[];
}
export interface VisitSummary { days: number; from: string; to: string; now: string; name?: string; questions: string[]; sections: { title: string; lines: string[] }[] }

async function read<T>(path: string, signal?: AbortSignal): Promise<T> {
  const response = await fetch(`/api/v1/${path}`, { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}
export const fetchSleep = (days: number, signal?: AbortSignal) => read<SleepReport>(`sleep-report/${days}`, signal);
export const fetchVisit = (days: number, signal?: AbortSignal) => read<VisitSummary>(`visit-summary/${days}`, signal);
export const saveSleepHours = (hours: SleepHours) =>
  send('sleep-hours', 'PUT', hours, tr('Kaydedildiği doğrulanamadı. Yeniden deneyin.'), tr('Kaydedilmedi: '));

export const fetchFrequentMeals = (signal?: AbortSignal) => read<FrequentMeal[]>('frequent-meals', signal);
export const fetchMeals = (days: number, signal?: AbortSignal) => read<MealOutcomes>(`meals/${days}`, signal);

/** Kişinin kendi girdiği doz hesabı değerleri; varsayılan yoktur. */
export interface DoseSettings {
  periods: { from: string; gramsPerUnit: number; mgDlPerUnit: number }[];
  targetMgDl: number;
  actionHours: number;
  stepUnits: number;
  maxUnits: number;
  automatic: boolean;
}
export interface NowQuestion { carbsG?: number; dosesComplete?: boolean; ketones?: 'none' | 'present' | 'unknown' }
export interface NowAdvice {
  now: string;
  glucose?: { mgDl: number; at: string; source: string; changePerMinute?: number };
  level: 'UNKNOWN' | 'VERY_LOW' | 'LOW' | 'FALLING' | 'IN_RANGE' | 'HIGH' | 'VERY_HIGH';
  title: string;
  action: string;
  activeUnits?: number;
  activeDoses: { at: string; units: number; remainingUnits: number }[];
  dose?: { units: number; mealUnits: number; correctionUnits: number; activeSubtracted: number; steps: string[]; validUntil: string };
  noDose: string[];
  notes: string[];
  /** Hesabın dayandığı ölçüm, doz, öğün ve ayarların özeti; değiştiyse önceki rakam geçersizdir. */
  basis?: string;
  /** Yalnız sabit güvenlik adımları geçerlidir, yapay zekaya sorulmaz. Eski sunucuda yoktur. */
  rulesOnly?: boolean;
}

export async function fetchDoseSettings(): Promise<DoseSettings | undefined> {
  const response = await send('dose-settings', 'GET', undefined, tr('Doz ayarları alınamadı. Yeniden deneyin.'));
  return response.status === 204 ? undefined : response.json();
}

export const saveDoseSettings = (settings: DoseSettings) =>
  send('dose-settings', 'PUT', settings, tr('Kaydedildiği doğrulanamadı. Yeniden deneyin.'), tr('Kaydedilmedi: '));

/** Oranların kayıtlardan tahmini. offer: bir seferde uygulanabilecek değer; yoksa nedeni text içindedir. */
export interface EstimateRow {
  id: string;
  kind: 'carbs' | 'correction';
  title: string;
  unit: string;
  current?: number;
  value?: number;
  offer?: number;
  text: string;
  records: { id: string; at: string; name?: string; carbsG?: number; units: number; startMgDl: number; endMgDl: number; value?: number }[];
}
export interface DoseEstimate {
  days: number;
  from: string;
  to: string;
  now: string;
  /** Doluysa hiçbir değer hesaplanmamıştır. */
  blocked?: string;
  rows: EstimateRow[];
  skipped: { text: string; count: number }[];
  notes: string[];
  /** Yalnız ayar girilmemişken: formu dolduracak değerler, hesaplanamayanlar boştur. */
  draft?: { from: string; gramsPerUnit?: number; mgDlPerUnit?: number }[];
  previous?: { at: string; periods: DoseSettings['periods'] };
}
export const fetchEstimate = async (): Promise<DoseEstimate> =>
  (await send('dose-estimate', 'GET', undefined, tr('Hesap alınamadı. Yeniden deneyin.'))).json();

/** lowMgDl ve highMgDl yoksa güvenilir aralık çıkmamıştır, nedeni text içindedir. */
export interface SensitivityGroup { title: string; records: number; lows: number; lowMgDl?: number; highMgDl?: number; currentMgDl?: number; text: string }
export interface Sensitivity {
  days: number;
  from: string;
  to: string;
  now: string;
  /** Doluysa hiçbir şey hesaplanmamıştır. */
  blocked?: string;
  records: number;
  hours: SensitivityGroup[];
  /** Yeniden eskiye; haftalar yetmiyorsa dörder haftadır. */
  periods: SensitivityGroup[];
  links: { title: string; text: string; groups: SensitivityGroup[] }[];
  skipped: { text: string; count: number }[];
  notes: string[];
}
export const fetchSensitivity = (signal?: AbortSignal) => read<Sensitivity>('insulin-sensitivity', signal);

/** ai: uygulamanın değil yapay zekanın önerdiği değer; sunucu sınırları yeniden denetler. */
export interface EstimateChange { id: string; from: number; to: number; ai?: true }

/** Yalnız seçilen satırları uygular; ekrandaki değer artık geçerli değilse sunucu reddeder. */
export const applyEstimate = async (changes: EstimateChange[]): Promise<DoseSettings> =>
  (await send('dose-estimate/applied', 'PUT', { changes },
    tr('Uygulandığı doğrulanamadı. Yeniden deneyin.'), tr('Uygulanmadı: '))).json();

export const restoreRatios = async (): Promise<DoseSettings> =>
  (await send('dose-estimate/applied', 'DELETE', undefined, tr('Geri alındığı doğrulanamadı. Yeniden deneyin.'), tr('Geri alınmadı: '))).json();

/** Şu anki duruma göre öneri; sunucuda kayıt oluşturmaz. */
export const askNow = async (question: NowQuestion): Promise<NowAdvice> =>
  (await send('now', 'POST', question, tr('Öneri alınamadı. Yeniden deneyin.'))).json();

/** service none ise sunucuda yapay zeka bağlı değildir. consent: açmadan önce gösterilen bilgi. */
export interface AiView { service: 'none' | 'test' | 'claude'; on: boolean; mayChange: boolean; consent: string[] }
/** by "rules" ise yorum yoktur, nedeni note içindedir. basis: "Şimdi ne yapmalı?" yanıtındakiyle aynı değilse yorum eskimiştir. */
export interface AiAnswer {
  by: 'ai' | 'rules';
  test: boolean;
  note?: string;
  summary?: string;
  points: string[];
  proposals: { id: string; from: number; to: number; reason: string }[];
  /** Aynı durum için yeniden sormak sonuç verebilir. */
  retry: boolean;
  basis?: string;
}
const AI_FAILED = () => tr('Yapay zeka ayarı değiştirilemedi. Yeniden deneyin.');
export const fetchAi = async (): Promise<AiView> => (await send('ai', 'GET', undefined, AI_FAILED())).json();
export const saveAi = async (on: boolean): Promise<AiView> => (await send('ai', 'PUT', { on }, AI_FAILED())).json();
/** Aynı kayıtlar için saklanan yorum yerine yenisi istenir. */
const AGAIN = '?again=true';
export const askAiNow = async (again: boolean): Promise<AiAnswer> => (await send(`now/ai${again ? AGAIN : ''}`, 'POST', undefined, AI_FAILED())).json();
export const askAiEstimate = async (again: boolean): Promise<AiAnswer> => (await send(`dose-estimate/ai${again ? AGAIN : ''}`, 'POST', undefined, AI_FAILED())).json();

/** Kullanıcının "ayrı doz" onayını kaydeder veya geri alır. */
export async function setSeparate(id: string, otherId: string, separate: boolean): Promise<void> {
  const response = await fetch(`/api/v1/insulin/${encodeURIComponent(id)}/separate-from/${encodeURIComponent(otherId)}`,
    { method: separate ? 'PUT' : 'DELETE', headers: { ...csrf(), ...requestHeaders() } });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
}

export type EntryType = 'meal' | 'fingerstick' | 'insulin';
/** Uzun etkili doz etkisi süren insüline ve oran tahminine girmez; hızlı etkiliyle karışmamalıdır. */
export type InsulinKind = 'bolus' | 'longActing';
export interface Entry { type: EntryType; effectiveAt: string; glucoseMgDl?: number; mealName?: string; carbsG?: number; units?: number; delivery?: InsulinKind }

/** Kaydı ekler veya aynı kimlikli kaydı düzeltir; yinelenen istek ikinci kayıt oluşturmaz. */
export const saveEntry = (id: string, entry: Entry) =>
  send(`entries/${id}`, 'PUT', entry, tr('Kaydedildiği doğrulanamadı. Yeniden Kaydet\'e basın; kayıt iki kez eklenmez.'), tr('Kaydedilmedi: '));

export const deleteEntry = (id: string) =>
  send(`entries/${id}`, 'DELETE', undefined, tr('Silindiği doğrulanamadı. Yeniden deneyin.'), tr('Silinmedi: '));

export const saveTarget = (target: Target) =>
  send('target', 'PUT', target, tr('Kaydedildiği doğrulanamadı. Yeniden deneyin.'), tr('Kaydedilmedi: '));

/** Kaynaktan aktarılmış bütün ölçümleri siler. */
export const deleteGlucoseSource = (name: string) =>
  send(`glucose?source=${encodeURIComponent(name)}`, 'DELETE', undefined, tr('Silindiği doğrulanamadı. Yeniden deneyin.'), tr('Silinmedi: '));

const OFFLINE = () => tr('Sunucuya ulaşılamadı. Çalıştığını kontrol edip yeniden deneyin.');
/** Ad boşsa günlük sahibi girer. */
export const signIn = (name: string, password: string) => send('session', 'POST', { name: name.trim() || undefined, password }, OFFLINE());
export const join = (code: string, password: string) => send('join', 'POST', { code, password }, OFFLINE());
export const createAccount = (setupCode: string, password: string) => send('account', 'POST', { setupCode, password }, OFFLINE());
export const signOut = () => send('session', 'DELETE', undefined, tr('Çıkış yapılamadı. Yeniden deneyin.'));

/** Üç onay da formda ayrı ayrı işaretlenir. */
export const giveConsent = (version: string) => send('consent', 'PUT', { version, health: true, abroad: true, entitled: true }, OFFLINE());
export const withdrawConsent = () => send('consent', 'DELETE', undefined, OFFLINE());

/** Hata iletisi kullanıcıya gösterilir: sunucu isteği geri çevirdiyse nedeni, yoksa genel ileti. */
export async function send(path: string, method: string, body: unknown, failure: string, prefix = ''): Promise<Response> {
  const file = body instanceof Blob;
  const response = await fetch(`/api/v1/${path}`, {
    method,
    headers: { ...csrf(), ...requestHeaders(), ...(body !== undefined && { 'Content-Type': file ? body.type : 'application/json' }) },
    body: body === undefined ? undefined : file ? body : JSON.stringify(body),
  }).catch(() => undefined);
  if (response?.ok) return response;
  if (response?.status === 401) throw new SignedOut(tr('Oturum kapandı. Bu pencereyi kapatıp yeniden giriş yapın; yazdıklarınız kaydedilmedi.'));
  const problem = response && response.status < 500 ? await response.json().catch(() => undefined) : undefined;
  throw new Error(problem?.detail ? `${prefix}${problem.detail}.` : failure);
}

export type Measure = 'g' | 'ml';
/** `own`: günlüğe kaydedilen kendi besini. `measure` yazılmazsa gramdır. */
export interface Food { id: string; group?: string; name: string; carbsPer100g: number; margin: number; portions: { label: string; grams: number }[]; measure?: Measure; own?: boolean; staple?: boolean }
/** `labelMargin`: etiketin kendi payı; eski sunucu göndermez. */
export interface FoodTable { photo: 'none' | 'test' | 'claude'; weighedMargin: number; photoMargin: number; labelMargin?: number; foods: Food[] }
export interface PhotoItem { food?: string; name: string; grams: number; carbsPer100g: number; margin: number }

const SIGNED_OUT = () => tr('Oturum kapandı. Bu pencereyi kapatıp yeniden giriş yapın.');

export async function fetchFoods(): Promise<FoodTable> {
  const response = await fetch('/api/v1/foods', { headers: requestHeaders() }).catch(() => undefined);
  if (response?.status === 401) throw new SignedOut(SIGNED_OUT());
  if (!response?.ok) throw new Error(tr('Yiyecek listesi alınamadı. Pencereyi kapatıp yeniden deneyin.'));
  return response.json();
}

/** Aynı adla kaydedilen eskisinin yerine geçer. */
export const saveFood = (id: string, food: { name: string; carbsPer100g: number; portion?: number; measure: Measure }) =>
  send(`foods/${id}`, 'PUT', food, tr('Besin kaydedildiği doğrulanamadı. Yeniden deneyin.'), tr('Kaydedilmedi: '));
export const deleteFood = (id: string) =>
  send(`foods/${id}`, 'DELETE', undefined, tr('Silindiği doğrulanamadı. Yeniden deneyin.'), tr('Silinmedi: '));

/** Fotoğraf saklanmaz; `test` doğruysa sonuç uydurmadır. */
export async function readPhoto(jpeg: Blob): Promise<{ test: boolean; items: PhotoItem[] }> {
  const response = await fetch('/api/v1/meal-photo', { method: 'POST', headers: { ...csrf(), ...requestHeaders(), 'Content-Type': 'image/jpeg' }, body: jpeg })
    .catch(() => undefined);
  if (response?.status === 401) throw new SignedOut(SIGNED_OUT());
  if (!response?.ok) throw new Error(tr('Fotoğraf incelenemedi. Yeniden deneyin veya yiyecekleri listeden seçin.'));
  return response.json();
}
