import type { DayView } from './api';
import { formatAge, formatNumber, formatTime, formatUnits, glucoseText, isGlucose, turkeyDay } from './format';
import { tr } from './i18n';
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

const unsureText = (code: Unsure) => ({
  amount: tr('Miktardan emin olunamadı, boş bırakıldı.'),
  time: tr('Saat anlaşılamadı, boş bırakıldı.'),
  weight: tr('Söylenen gram yiyeceğin ağırlığı olabilir, karbonhidrat boş bırakıldı.'),
})[code];

/** Ekranda gösterilen ve istenirse okunan geri bildirim. Kaydın henüz yapılmadığı her zaman söylenir. */
export function readBack(entry: SpokenEntry, now: string): string {
  const { amount, type } = entry;
  const { time } = spokenTime(entry, now);
  const what = type === 'insulin' ? (entry.delivery === 'longActing' ? tr('Uzun etkili insülin') : tr('Hızlı etkili insülin')) : type === 'fingerstick' ? tr('Parmak ucu şekeri') : entry.name ? `${tr('Öğün')}, ${entry.name}` : tr('Öğün');
  const much = amount === undefined ? undefined : type === 'insulin' ? formatUnits(amount) : type === 'fingerstick' ? `${amount} mg/dL` : tr('{0} gram karbonhidrat', formatNumber(amount));
  const notes = (entry.unsure ?? []).map((u) => unsureText(u));
  if (type === 'insulin' && !entry.delivery) notes.unshift(tr('Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin.'));
  if (!time && !entry.unsure?.includes('time')) notes.push(tr('Söylenen saat henüz gelmedi, boş bırakıldı.'));
  return [tr('Anlaşılan: {0}.', [what, much, time && tr('saat {0}', time)].filter(Boolean).join(', ')), ...notes, tr('Henüz kaydedilmedi. Kontrol edip Kaydet\'e basın.')].join(' ');
}

export const refusal = (command: Extract<Command, { kind: 'refused' | 'unknown' }>): string =>
  command.kind === 'unknown' ? tr('Bu komut anlaşılamadı. Örneklere bakıp yeniden deneyin.') : {
    two: tr('Birden çok kayıt söylendi. Her kaydı ayrı ayrı söyleyin.'),
    notDone: tr('Yapılmamış veya iptal edilmiş bir iş söylendi, kayıt açılmadı.'),
    pump: tr('Pompanın verdiği doz elle kaydedilmez; iki kez sayılabilir.'),
  }[command.why];

/** Sorunun günlükteki yanıtı. Yorum ve doz önerisi içermez. */
export function answer(what: 'glucose' | 'insulin' | 'carbs', view: DayView): string {
  const { events, summary, overview, now, hidden = [] } = view;
  if (hidden.includes(what === 'carbs' ? 'meals' : what)) return tr('Bu bilgi sizinle paylaşılmadı.');
  if (what === 'glucose') {
    const last = events.filter(isGlucose).at(-1);
    if (!last) return tr('Bugün şeker ölçümü yok.');
    const age = Math.floor((Date.parse(now) - Date.parse(last.effectiveAt)) / 60_000);
    const text = last.type === 'sensor' ? tr('Son şeker {0}, sensör, saat {1}, {2}.', glucoseText(last), formatTime(last.effectiveAt), formatAge(age))
      : tr('Son şeker {0}, parmak ucu, saat {1}, {2}.', glucoseText(last), formatTime(last.effectiveAt), formatAge(age));
    return age > 15 ? `${text} ${tr('Güncel değil.')}` : text;
  }
  if (what === 'insulin') {
    const last = events.find((e) => e.id === summary.lastBolusId);
    return [
      last ? tr('Son teyitli bolus saat {0}, {1}.', formatTime(last.effectiveAt), formatUnits(last.countedUnits)) : tr('Bugün teyitli bolus yok.'),
      summary.total === undefined ? '' : tr('Bugünkü teyitli insülin {0}.', formatUnits(summary.total)),
      summary.gaps.length ? tr('Toplamda eksik var; ayrıntısı günlükte.') : '',
    ].filter(Boolean).join(' ');
  }
  if (!overview?.meals) return tr('Bugün öğün kaydı yok. Bu, öğün yenmediği anlamına gelmez.');
  const missing = overview.mealsWithoutCarbs ?? 0;
  return [
    tr('Bugün {0} öğün kaydı var.', overview.meals),
    missing === overview.meals ? tr('Hiçbirinin karbonhidratı yazılmadı.') : tr('Yazılan karbonhidrat {0} gram.', formatNumber(overview.carbsG ?? 0)),
    missing && missing < overview.meals ? tr('{0} öğünün miktarı yazılmadı.', missing) : '',
  ].filter(Boolean).join(' ');
}
