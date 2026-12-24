import type { CareEvent, Gap, Status } from './api';

const OFFSET_MS = 3 * 3600_000; // Türkiye saati, sabit UTC+3
const MONTHS = ['Ocak', 'Şubat', 'Mart', 'Nisan', 'Mayıs', 'Haziran', 'Temmuz', 'Ağustos', 'Eylül', 'Ekim', 'Kasım', 'Aralık'];
const WEEKDAYS = ['Pazar', 'Pazartesi', 'Salı', 'Çarşamba', 'Perşembe', 'Cuma', 'Cumartesi'];
const local = (iso: string) => new Date(Date.parse(iso) + OFFSET_MS);

export const turkeyDay = (iso: string) => local(iso).toISOString().slice(0, 10);
export const formatTime = (iso: string) => local(iso).toISOString().slice(11, 16);
export const formatDateTime = (iso: string) => {
  const d = local(iso);
  return `${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${formatTime(iso)}`;
};
export const formatDay = (day: string) => {
  const d = new Date(`${day}T00:00:00Z`);
  return `${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${d.getUTCFullYear()}, ${WEEKDAYS[d.getUTCDay()]}`;
};
export const addDays = (day: string, delta: number) =>
  new Date(Date.parse(`${day}T00:00:00Z`) + delta * 86_400_000).toISOString().slice(0, 10);
export const formatAge = (minutes: number) =>
  minutes < 60 ? `${minutes} dakika önce` : `${Math.floor(minutes / 60)} saat ${minutes % 60} dakika önce`;

/** "23 Aralık" */
export const formatShortDay = (day: string) => `${Number(day.slice(8))} ${MONTHS[Number(day.slice(5, 7)) - 1]}`;
export const formatDuration = (minutes: number) => {
  const total = Math.round(minutes);
  const hours = Math.floor(total / 60);
  return [hours && `${hours} saat`, (total % 60 || !hours) && `${total % 60} dakika`].filter(Boolean).join(' ');
};
export const formatPercent = (n: number) => `%${formatNumber(n)}`;

export const formatNumber = (n: number) => String(Math.round(n * 1000) / 1000).replace('.', ',');
/** Virgül de nokta da ondalık ayırıcıdır; sayı değilse NaN. */
export const parseNumber = (text: string) =>
  /^\d+([.,]\d+)?$/.test(text.trim()) ? Number(text.trim().replace(',', '.')) : NaN;
export const formatUnits = (n?: number) => (n === undefined ? 'bilinmiyor' : `${formatNumber(n)} ünite`);

const STATUS: Record<Status, string> = {
  recommended: 'Önerildi, uygulanmadı',
  started: 'Başlatıldı, teyit bekliyor',
  completed: 'Tamamlandı',
  partial: 'Kısmen uygulandı',
  cancelled: 'İptal edildi',
};
const DELIVERY = { bolus: 'Pompa bolusu', microbolus: 'Otomatik mikrobolus', basal: 'Bazal', longActing: 'Uzun etkili insülin' };
const VERIFICATION = { verified: 'Doğrulandı', unverified: 'Doğrulanmadı', conflict: 'Çelişkili: kaynaklar farklı bilgi veriyor' };

export const gapText = ({ code, count }: Gap) =>
  ({
    PENDING: `${count} uygulama teyit bekliyor`,
    UNKNOWN_AMOUNT: `${count} kayıtta verilen miktar bilinmiyor`,
    CONFLICT: `${count} kayıtta kaynaklar çelişiyor`,
    POSSIBLE_DUPLICATE: `${count} kayıt başka bir kaydın kopyası olabilir`,
    CANCELLED_AMOUNT: `${count} iptal kaydında bildirilen miktar toplama katılmadı`,
    BASAL_UNFINISHED: `${count} bazal dilimi henüz bitmedi, miktarı sayılmadı`,
    BASAL_UNSPLIT: `${count} kısmi bazal dilimi günlere bölünemedi, sayılmadı`,
    BASAL_HOLE: 'Bazal verisinde boşluk var',
  })[code];

/** Sensör 40–400 dışında sayı vermez; kaynaklar bu durumda 39 ve 401 gönderir. */
export const glucoseText = (e: CareEvent) =>
  e.type === 'sensor' && e.value! < 40 ? '40 mg/dL altı' : e.type === 'sensor' && e.value! > 400 ? '400 mg/dL üstü' : `${e.value} mg/dL`;

export interface Row { title: string; value: string; status?: string }

export function describe(e: CareEvent): Row {
  if (e.type === 'meal') {
    return {
      title: `Öğün: ${e.name}`,
      value: e.consumedCarbsG === undefined ? 'Karbonhidrat bilinmiyor' : `${formatNumber(e.consumedCarbsG)} g karbonhidrat`,
    };
  }
  if (e.type !== 'insulin') {
    return { title: e.type === 'sensor' ? 'Sensör ölçümü' : 'Parmak ucu ölçümü', value: glucoseText(e) };
  }
  const title = e.status === 'recommended' ? 'Bolus önerisi'
    : e.delivery === 'bolus' && e.source.kind === 'manual' ? 'Elle girilen bolus' : DELIVERY[e.delivery!];
  const status = e.verification === 'conflict' ? 'Çelişkili kayıt' : e.possibleDuplicateOf ? 'Olası kopya'
    : STATUS[e.status!] + (e.separateFrom ? ' · Ayrı doz olarak onaylandı' : '');
  const counted = e.countedUnits;
  let value =
    counted !== undefined ? `${formatUnits(counted)} ${e.splitEstimate ? 'bu güne düşen tahmini pay' : 'verildi'}`
    : e.verification === 'conflict' ? 'Verilen miktar belirsiz'
    : e.possibleDuplicateOf ? `${formatUnits(e.deliveredUnits)} bildirildi`
    : e.status === 'recommended' ? `${formatUnits(e.requestedUnits)} öneri`
    : e.status === 'started' ? `${formatUnits(e.requestedUnits)} istendi`
    : e.status === 'cancelled' && e.deliveredUnits ? `${formatUnits(e.deliveredUnits)} bildirildi`
    : e.status === 'cancelled' ? `${formatUnits(e.requestedUnits)} istenmişti`
    : 'Verilen miktar bilinmiyor';
  if (e.delivery === 'basal' && e.rateUnitsPerHour !== undefined) value += ` · hız ${formatNumber(e.rateUnitsPerHour)} ünite/saat`;
  return { title, value, status: counted === undefined ? `${status}. Toplama katılmadı` : status };
}

export function detailFields(e: CareEvent): [string, string][] {
  const timeLabel = e.type === 'insulin' ? 'Uygulama zamanı' : e.type === 'meal' ? 'Tüketim zamanı' : 'Ölçüm zamanı';
  const fields: [string, string][] = [
    [timeLabel, formatDateTime(e.effectiveAt)],
    ['Sisteme ulaştı', formatDateTime(e.receivedAt)],
    ['Kaynak', e.source.name],
    ['Kaynak olay kimliği', e.sourceEventId],
    ['Doğrulama', VERIFICATION[e.verification]],
  ];
  if (e.type === 'meal') {
    fields.push(['Tüketilen karbonhidrat', e.consumedCarbsG === undefined ? 'bilinmiyor' : `${formatNumber(e.consumedCarbsG)} g`]);
  } else if (e.type === 'insulin') {
    fields.push(
      ['Durum', STATUS[e.status!]],
      ['İstenen veya önerilen', formatUnits(e.requestedUnits)],
      ['Verildiği bildirilen', formatUnits(e.deliveredUnits)],
      ['Teslim toplamına katılan', e.countedUnits === undefined ? 'katılmadı'
        : `${formatUnits(e.countedUnits)}${e.splitEstimate ? ' (süreye göre tahmin)' : ''}`],
      ['Birim', 'ünite (U)'],
    );
    if (e.delivery === 'basal') {
      fields.push(
        ['Bazal hız', e.rateUnitsPerHour === undefined ? 'bilinmiyor' : `${formatNumber(e.rateUnitsPerHour)} ünite/saat`],
        ['Dilim bitişi', e.endsAt ? formatDateTime(e.endsAt) : 'bilinmiyor'],
      );
    }
    if (e.possibleDuplicateOf) fields.push(['Olası kopyası olduğu kayıt', e.possibleDuplicateOf]);
    if (e.separateFrom) fields.push(['Ayrı doz olarak onaylandığı kayıt', e.separateFrom]);
    for (const other of e.mergedFrom ?? []) {
      fields.push([
        'Eşleşen kopya',
        `${other.source.name} (${other.sourceEventId}), ${STATUS[other.status].toLocaleLowerCase('tr')}, verilen: ${formatUnits(other.deliveredUnits)}, ulaştı: ${formatDateTime(other.receivedAt)}`,
      ]);
    }
  } else {
    fields.push(['Değer', String(e.value)], ['Birim', e.unit ?? 'mg/dL']);
  }
  return fields;
}

export interface SeparateChoice { otherId: string; other?: CareEvent; separate: boolean; text: string; button: string }

/** Kayıt için sunulacak "ayrı doz" seçimi: onaylama ya da onayı geri alma. */
export function separateChoice(e: CareEvent, events: CareEvent[]): SeparateChoice | undefined {
  const otherId = e.possibleDuplicateOf ? (e.separateConfirmable ? e.possibleDuplicateOf : undefined) : e.separateFrom;
  if (!otherId) return undefined;
  const other = events.find((o) => o.id === otherId);
  const units = formatUnits(e.deliveredUnits);
  return e.possibleDuplicateOf
    ? { otherId, other, separate: true, button: 'Ayrı doz olarak onayla',
        text: `Yalnız iki doz da gerçekten verildiyse onaylayın. Onaylarsanız ${units} toplama eklenir.` }
    : { otherId, other, separate: false, button: 'Onayı geri al',
        text: `Ayrı doz olarak onaylandı, iki doz da toplama katılıyor. Onayı geri alırsanız ${units} toplamdan çıkar.` };
}

export type Filter = 'all' | 'glucose' | 'meal' | 'insulin';
export interface Item { key: string; time: string; events: CareEvent[] }

export const isGlucose = (e: CareEvent) => e.type === 'sensor' || e.type === 'fingerstick';

/** Sensör ölçümleri saatlik gruplanır; liste en yeniden eskiye sıralanır. */
export function toItems(events: CareEvent[], filter: Filter): Item[] {
  const items: Item[] = [];
  const hours = new Map<string, Item>();
  for (const e of events) {
    if (filter !== 'all' && !(filter === 'glucose' ? isGlucose(e) : e.type === filter)) continue;
    if (e.type !== 'sensor') {
      items.push({ key: e.id, time: e.effectiveAt, events: [e] });
      continue;
    }
    const hour = formatTime(e.effectiveAt).slice(0, 2);
    let group = hours.get(hour);
    if (!group) {
      group = { key: `sensor-${hour}`, time: e.effectiveAt, events: [] };
      hours.set(hour, group);
      items.push(group);
    }
    group.events.push(e);
  }
  return items.sort((a, b) => Date.parse(b.time) - Date.parse(a.time));
}

export function itemRow(item: Item): Row & { time: string; source: string } {
  const [first] = item.events;
  if (first.type !== 'sensor') {
    const time = first.carriedOver ? formatDateTime(first.effectiveAt) : formatTime(first.effectiveAt);
    return { ...describe(first), time, source: first.source.name };
  }
  const values = item.events.map((e) => e.value!);
  return {
    time: `${formatTime(first.effectiveAt).slice(0, 2)}:00`,
    title: `Sensör · ${values.length} ölçüm`,
    value: `${Math.min(...values)}–${Math.max(...values)} mg/dL`,
    source: first.source.name,
  };
}
