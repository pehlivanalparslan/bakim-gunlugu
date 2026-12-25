import type { CareEvent, Gap, Status } from './api';
import { decimalMark, language, tr } from './i18n';

const OFFSET_MS = 3 * 3600_000; // Türkiye saati, sabit UTC+3
const MONTHS = () => [tr('Ocak'), tr('Şubat'), tr('Mart'), tr('Nisan'), tr('Mayıs'), tr('Haziran'), tr('Temmuz'), tr('Ağustos'), tr('Eylül'), tr('Ekim'), tr('Kasım'), tr('Aralık')];
const WEEKDAYS = () => [tr('Pazar'), tr('Pazartesi'), tr('Salı'), tr('Çarşamba'), tr('Perşembe'), tr('Cuma'), tr('Cumartesi')];
const local = (iso: string) => new Date(Date.parse(iso) + OFFSET_MS);

export const turkeyDay = (iso: string) => local(iso).toISOString().slice(0, 10);
export const formatTime = (iso: string) => local(iso).toISOString().slice(11, 16);
export const formatDateTime = (iso: string) => {
  const d = local(iso);
  return `${d.getUTCDate()} ${MONTHS()[d.getUTCMonth()]} ${formatTime(iso)}`;
};
export const formatDay = (day: string) => {
  const d = new Date(`${day}T00:00:00Z`);
  return `${d.getUTCDate()} ${MONTHS()[d.getUTCMonth()]} ${d.getUTCFullYear()}, ${WEEKDAYS()[d.getUTCDay()]}`;
};
export const addDays = (day: string, delta: number) =>
  new Date(Date.parse(`${day}T00:00:00Z`) + delta * 86_400_000).toISOString().slice(0, 10);
export const formatAge = (minutes: number) =>
  minutes < 60 ? tr('{0} dakika önce', minutes) : tr('{0} saat {1} dakika önce', Math.floor(minutes / 60), minutes % 60);

/** "23 Aralık" */
export const formatShortDay = (day: string) => `${Number(day.slice(8))} ${MONTHS()[Number(day.slice(5, 7)) - 1]}`;
export const formatDuration = (minutes: number) => {
  const total = Math.round(minutes);
  const hours = Math.floor(total / 60);
  return [hours && tr('{0} saat', hours), (total % 60 || !hours) && tr('{0} dakika', total % 60)].filter(Boolean).join(' ');
};
export const formatPercent = (n: number) => tr('%{0}', formatNumber(n));

export const formatNumber = (n: number) => String(Math.round(n * 1000) / 1000).replace('.', decimalMark());
/** Virgül de nokta da ondalık ayırıcıdır. "1,500" gibi binlik sanılabilecek yazım okunmaz (NaN); [decimals] 3 yalnız binlere ulaşmayan tahlillerdedir. */
export const parseNumber = (text: string, decimals = 2) =>
  new RegExp(`^(\\d+([.,]\\d{1,${decimals}})?|0[.,]\\d{1,9})$`).test(text.trim()) ? Number(text.trim().replace(',', '.')) : NaN;
export const formatUnits = (n?: number) => (n === undefined ? tr('bilinmiyor') : tr('{0} ünite', formatNumber(n)));

const STATUS = (): Record<Status, string> => ({
  recommended: tr('Önerildi, uygulanmadı'),
  started: tr('Başlatıldı, teyit bekliyor'),
  completed: tr('Tamamlandı'),
  partial: tr('Kısmen uygulandı'),
  cancelled: tr('İptal edildi'),
});
const DELIVERY = () => ({ bolus: tr('Pompa bolusu'), microbolus: tr('Otomatik mikrobolus'), basal: tr('Bazal'), longActing: tr('Uzun etkili insülin') });
const VERIFICATION = () => ({ verified: tr('Doğrulandı'), unverified: tr('Doğrulanmadı'), conflict: tr('Çelişkili: kaynaklar farklı bilgi veriyor') });

export const gapText = ({ code, count }: Gap) =>
  ({
    PENDING: tr('{0} uygulama teyit bekliyor', count!),
    UNKNOWN_AMOUNT: tr('{0} kayıtta verilen miktar bilinmiyor', count!),
    CONFLICT: tr('{0} kayıtta kaynaklar çelişiyor', count!),
    POSSIBLE_DUPLICATE: tr('{0} kayıt başka bir kaydın kopyası olabilir', count!),
    CANCELLED_AMOUNT: tr('{0} iptal kaydında bildirilen miktar toplama katılmadı', count!),
    BASAL_UNFINISHED: tr('{0} bazal dilimi henüz bitmedi, miktarı sayılmadı', count!),
    BASAL_UNSPLIT: tr('{0} kısmi bazal dilimi günlere bölünemedi, sayılmadı', count!),
    BASAL_HOLE: tr('Bazal verisinde boşluk var'),
  })[code];

/** Sensör 40–400 dışında sayı vermez; kaynaklar bu durumda 39 ve 401 gönderir. */
export const glucoseText = (e: CareEvent) =>
  e.type === 'sensor' && e.value! < 40 ? tr('40 mg/dL altı') : e.type === 'sensor' && e.value! > 400 ? tr('400 mg/dL üstü') : `${e.value} mg/dL`;

export interface Row { title: string; value: string; status?: string }

export function describe(e: CareEvent): Row {
  if (e.type === 'meal') {
    return {
      title: tr('Öğün: {0}', e.name!),
      value: e.consumedCarbsG === undefined ? tr('Karbonhidrat bilinmiyor') : tr('{0} g karbonhidrat', formatNumber(e.consumedCarbsG)),
    };
  }
  if (e.type !== 'insulin') {
    return { title: e.type === 'sensor' ? tr('Sensör ölçümü') : tr('Parmak ucu ölçümü'), value: glucoseText(e) };
  }
  const title = e.status === 'recommended' ? tr('Bolus önerisi')
    : e.delivery === 'bolus' && e.source.kind === 'manual' ? tr('Elle girilen bolus') : DELIVERY()[e.delivery!];
  const status = e.verification === 'conflict' ? tr('Çelişkili kayıt') : e.possibleDuplicateOf ? tr('Olası kopya')
    : STATUS()[e.status!] + (e.separateFrom ? tr(' · Ayrı doz olarak onaylandı') : '');
  const counted = e.countedUnits;
  let value =
    counted !== undefined ? e.splitEstimate ? tr('{0} bu güne düşen tahmini pay', formatUnits(counted)) : tr('{0} verildi', formatUnits(counted))
    : e.verification === 'conflict' ? tr('Verilen miktar belirsiz')
    : e.possibleDuplicateOf ? tr('{0} bildirildi', formatUnits(e.deliveredUnits))
    : e.status === 'recommended' ? tr('{0} öneri', formatUnits(e.requestedUnits))
    : e.status === 'started' ? tr('{0} istendi', formatUnits(e.requestedUnits))
    : e.status === 'cancelled' && e.deliveredUnits ? tr('{0} bildirildi', formatUnits(e.deliveredUnits))
    : e.status === 'cancelled' ? tr('{0} istenmişti', formatUnits(e.requestedUnits))
    : tr('Verilen miktar bilinmiyor');
  if (e.delivery === 'basal' && e.rateUnitsPerHour !== undefined) value += tr(' · hız {0} ünite/saat', formatNumber(e.rateUnitsPerHour));
  return { title, value, status: counted === undefined ? tr('{0}. Toplama katılmadı', status) : status };
}

export function detailFields(e: CareEvent): [string, string][] {
  const timeLabel = e.type === 'insulin' ? tr('Uygulama zamanı') : e.type === 'meal' ? tr('Tüketim zamanı') : tr('Ölçüm zamanı');
  const fields: [string, string][] = [
    [timeLabel, formatDateTime(e.effectiveAt)],
    [tr('Sisteme ulaştı'), formatDateTime(e.receivedAt)],
    [tr('Kaynak'), e.source.name],
    [tr('Kaynak olay kimliği'), e.sourceEventId],
    [tr('Doğrulama'), VERIFICATION()[e.verification]],
  ];
  if (e.type === 'meal') {
    fields.push([tr('Tüketilen karbonhidrat'), e.consumedCarbsG === undefined ? tr('bilinmiyor') : `${formatNumber(e.consumedCarbsG)} g`]);
  } else if (e.type === 'insulin') {
    fields.push(
      [tr('Durum'), STATUS()[e.status!]],
      [tr('İstenen veya önerilen'), formatUnits(e.requestedUnits)],
      [tr('Verildiği bildirilen'), formatUnits(e.deliveredUnits)],
      [tr('Teslim toplamına katılan'), e.countedUnits === undefined ? tr('katılmadı')
        : `${formatUnits(e.countedUnits)}${e.splitEstimate ? tr(' (süreye göre tahmin)') : ''}`],
      [tr('Birim'), tr('ünite (U)')],
    );
    if (e.delivery === 'basal') {
      fields.push(
        [tr('Bazal hız'), e.rateUnitsPerHour === undefined ? tr('bilinmiyor') : tr('{0} ünite/saat', formatNumber(e.rateUnitsPerHour))],
        [tr('Dilim bitişi'), e.endsAt ? formatDateTime(e.endsAt) : tr('bilinmiyor')],
      );
    }
    if (e.possibleDuplicateOf) fields.push([tr('Olası kopyası olduğu kayıt'), e.possibleDuplicateOf]);
    if (e.separateFrom) fields.push([tr('Ayrı doz olarak onaylandığı kayıt'), e.separateFrom]);
    for (const other of e.mergedFrom ?? []) {
      fields.push([
        tr('Eşleşen kopya'),
        tr('{0} ({1}), {2}, verilen: {3}, ulaştı: {4}', other.source.name, other.sourceEventId, STATUS()[other.status].toLocaleLowerCase(language()), formatUnits(other.deliveredUnits), formatDateTime(other.receivedAt)),
      ]);
    }
  } else {
    fields.push([tr('Değer'), String(e.value)], [tr('Birim'), e.unit ?? 'mg/dL']);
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
    ? { otherId, other, separate: true, button: tr('Ayrı doz olarak onayla'),
        text: tr('Yalnız iki doz da gerçekten verildiyse onaylayın. Onaylarsanız {0} toplama eklenir.', units) }
    : { otherId, other, separate: false, button: tr('Onayı geri al'),
        text: tr('Ayrı doz olarak onaylandı, iki doz da toplama katılıyor. Onayı geri alırsanız {0} toplamdan çıkar.', units) };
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
    title: tr('Sensör · {0} ölçüm', values.length),
    value: `${Math.min(...values)}–${Math.max(...values)} mg/dL`,
    source: first.source.name,
  };
}
