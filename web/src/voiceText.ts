import type { DayView } from './api';
import { formatAge, formatNumber, formatTime, formatUnits, glucoseText, isGlucose, turkeyDay } from './format';
import type { Command, SpokenEntry, Unsure } from './voice';

/** Forma yazılacak tarih ve saat. Emin olunmayan veya gelecekte kalan saat boş bırakılır; kişi yazar. */
export function spokenTime(entry: SpokenEntry, now: string): { date: string; time: string } {
  const today = turkeyDay(now);
  if (entry.unsure?.includes('time')) return { date: today, time: '' };
  if (entry.minutesAgo !== undefined) {
    const at = new Date(Date.parse(now) - entry.minutesAgo * 60_000).toISOString();
    return { date: turkeyDay(at), time: formatTime(at) };
  }
  if (!entry.time) return { date: today, time: formatTime(now) };
  return { date: today, time: Date.parse(`${today}T${entry.time}:00+03:00`) > Date.parse(now) ? '' : entry.time };
}

const UNSURE: Record<Unsure, string> = {
  amount: 'Miktardan emin olunamadı, boş bırakıldı.',
  time: 'Saat anlaşılamadı, boş bırakıldı.',
  weight: 'Söylenen gram yiyeceğin ağırlığı olabilir, karbonhidrat boş bırakıldı.',
};

/** Ekranda gösterilen ve istenirse okunan geri bildirim. Kaydın henüz yapılmadığı her zaman söylenir. */
export function readBack(entry: SpokenEntry, now: string): string {
  const { amount, type } = entry;
  const { time } = spokenTime(entry, now);
  const what = type === 'insulin' ? 'İnsülin' : type === 'fingerstick' ? 'Parmak ucu şekeri' : entry.name ? `Öğün, ${entry.name}` : 'Öğün';
  const much = amount === undefined ? undefined : type === 'insulin' ? formatUnits(amount) : type === 'fingerstick' ? `${amount} mg/dL` : `${formatNumber(amount)} gram karbonhidrat`;
  const notes = (entry.unsure ?? []).map((u) => UNSURE[u]);
  if (!time && !entry.unsure?.includes('time')) notes.push('Söylenen saat henüz gelmedi, boş bırakıldı.');
  return [`Anlaşılan: ${[what, much, time && `saat ${time}`].filter(Boolean).join(', ')}.`, ...notes, 'Henüz kaydedilmedi. Kontrol edip Kaydet\'e basın.'].join(' ');
}

export const refusal = (command: Extract<Command, { kind: 'refused' | 'unknown' }>): string =>
  command.kind === 'unknown' ? 'Bu komut anlaşılamadı. Aşağıdaki örneklere bakıp yeniden deneyin.' : {
    two: 'Birden çok kayıt söylendi. Her kaydı ayrı ayrı söyleyin.',
    notDone: 'Yapılmamış veya iptal edilmiş bir iş söylendi, kayıt açılmadı.',
    basal: 'Uzun etkili (bazal) insülin bu sürümde kaydedilemez.',
    pump: 'Pompanın verdiği doz elle kaydedilmez; iki kez sayılırdı.',
  }[command.why];

/** Sorunun günlükteki yanıtı. Yorum ve doz önerisi içermez. */
export function answer(what: 'glucose' | 'insulin' | 'carbs', view: DayView): string {
  const { events, summary, overview, now, hidden = [] } = view;
  if (hidden.includes(what === 'carbs' ? 'meals' : what)) return 'Bu bilgi sizinle paylaşılmadı.';
  if (what === 'glucose') {
    const last = events.filter(isGlucose).at(-1);
    if (!last) return 'Bugün şeker ölçümü yok.';
    const age = Math.floor((Date.parse(now) - Date.parse(last.effectiveAt)) / 60_000);
    const text = `Son şeker ${glucoseText(last)}, ${last.type === 'sensor' ? 'sensör' : 'parmak ucu'}, saat ${formatTime(last.effectiveAt)}, ${formatAge(age)}.`;
    return age > 15 ? `${text} Güncel değil.` : text;
  }
  if (what === 'insulin') {
    const last = events.find((e) => e.id === summary.lastBolusId);
    return [
      last ? `Son teyitli bolus saat ${formatTime(last.effectiveAt)}, ${formatUnits(last.countedUnits)}.` : 'Bugün teyitli bolus yok.',
      summary.total === undefined ? '' : `Bugünkü teyitli insülin ${formatUnits(summary.total)}.`,
      summary.gaps.length ? 'Toplamda eksik var; ayrıntısı günlükte.' : '',
    ].filter(Boolean).join(' ');
  }
  if (!overview?.meals) return 'Bugün öğün kaydı yok. Bu, öğün yenmediği anlamına gelmez.';
  const missing = overview.mealsWithoutCarbs ?? 0;
  return `Bugün ${overview.meals} öğün kaydı var. `
    + (missing === overview.meals ? 'Hiçbirinin karbonhidratı yazılmadı.' : `Yazılan karbonhidrat ${formatNumber(overview.carbsG ?? 0)} gram.${missing ? ` ${missing} öğünün miktarı yazılmadı.` : ''}`);
}
