import { useState, type FormEvent } from 'react';
import { saveSleepHours, type SleepReport, type VisitSummary } from './api';
import { deleteCare, saveCare } from './careApi';
import { Remove, Row, Rows, Sheet, useRun } from './careParts';
import { newId } from './EntryForm';
import { formatDateTime, formatDay, formatDuration, formatPercent, formatShortDay, formatTime, turkeyDay } from './format';
import { tr } from './i18n';

const date = (day: string) => formatDay(day).split(',')[0];

/** Şekerin takvim günü yerine kişinin uykusuna göre dağılımı; vardiyalı çalışan için. */
export function SleepView({ report, personal, reload }: { report: SleepReport; personal: boolean; reload: () => void }) {
  const [form, setForm] = useState<{ start: string; end: string; recordId?: string } | 'new'>();
  return (
    <>
      <p className="meta full">{tr('{0} – {1}. Gece yarısını aşan uyku tek uyku sayılır.', formatShortDay(report.from), formatShortDay(report.to))}{!personal && tr(' Sentetik örnek veri.')}</p>
      {report.notes.map((n) => <p key={n} className="banner full">{n}</p>)}
      {report.groups.length > 0 && (
        <section className="panel full" aria-label={tr('Uyku ve uyanıklık')}>
          <h2>{tr('Uykuda ve uyanıkken')}</h2>
          <table className="plain">
            <thead><tr className="meta"><th scope="col">{tr('Dönem')}</th><th scope="col">{tr('Altında')}</th><th scope="col">{tr('Hedefte')}</th><th scope="col">{tr('Üstünde')}</th></tr></thead>
            <tbody>
              {report.groups.map((g) => (
                <tr key={g.code}>
                  <th scope="row"><span><strong>{g.title}</strong>{' '}<span className="meta">{g.averageMgDl === undefined ? tr('Ölçüm yok') : tr('ortalama {0} mg/dL, {1} ölçüm', g.averageMgDl, formatDuration(g.measuredMinutes))}</span></span></th>
                  {[g.belowPercent, g.inRangePercent, g.abovePercent].map((p, i) => <td key={i}>{p === undefined ? tr('veri yok') : formatPercent(p)}</td>)}
                </tr>
              ))}
            </tbody>
          </table>
          <p className="meta last">{tr('Hedef {0}–{1} mg/dL. Her ölçüm tek dönemde sayılır.', report.target.lowMgDl, report.target.highMgDl)}</p>
        </section>
      )}
      <Hours report={report} onSaved={reload} />
      <section className="panel" aria-label={tr('Uykular')}>
        <div className="panel-top"><h2>{tr('Uykular')}</h2><button className="no-print" onClick={() => setForm('new')}>{tr('Uyku kaydet')}</button></div>
        <Rows>
          {report.sleeps.map((s) => (
            <Row key={s.start} title={`${formatDateTime(s.start)} – ${formatTime(s.end)}`}
              about={s.lowestMgDl === undefined ? tr('Bu uykuda ölçüm yok') : tr('En düşük {0} mg/dL{1}', s.lowestMgDl, s.lowMinutes ? tr(', {0} 70 altında', formatDuration(s.lowMinutes)) : '')}
              status={s.recordId ? tr('Kaydınız') : tr('Alışılmış saat')} onClick={personal && s.recordId ? () => setForm(s) : undefined} />
          ))}
        </Rows>
      </section>
      {form && <SleepForm sleep={form === 'new' ? undefined : form} now={personal ? new Date().toISOString() : report.now} onClose={() => setForm(undefined)} onDone={() => { setForm(undefined); reload(); }} />}
    </>
  );
}

function Hours({ report, onSaved }: { report: SleepReport; onSaved: () => void }) {
  const [sleepAt, setSleepAt] = useState(report.usual?.sleepAt ?? '');
  const [wakeAt, setWakeAt] = useState(report.usual?.wakeAt ?? '');
  const { busy, error, run } = useRun();
  const submit = (e: FormEvent) => { e.preventDefault(); run(saveSleepHours({ sleepAt, wakeAt }), onSaved); };
  return (
    <section className="panel" aria-label={tr('Alışılmış uyku saati')}>
      <h2>{tr('Alışılmış uyku saati')}</h2>
      <p className="meta">{tr('Uyku kaydı olmayan günlerde kullanılır. Vardiya değişen günlerde uykuyu ayrıca kaydedin.')}</p>
      <form onSubmit={submit}>
        <div className="when">
          <label>{tr('Uyku')}<input type="time" required value={sleepAt} onChange={(e) => setSleepAt(e.target.value)} /></label>
          <label>{tr('Uyanma')}<input type="time" required value={wakeAt} onChange={(e) => setWakeAt(e.target.value)} /></label>
        </div>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" disabled={busy}>{tr('Saatleri kaydet')}</button>
      </form>
    </section>
  );
}

export function SleepForm({ sleep, now, onClose, onDone }: { sleep?: { start: string; end: string; recordId?: string }; now: string; onClose: () => void; onDone: () => void }) {
  const [id] = useState(() => sleep?.recordId ?? newId());
  const [day, setDay] = useState(turkeyDay(sleep?.end ?? now));
  const [from, setFrom] = useState(sleep ? formatTime(sleep.start) : '');
  const [to, setTo] = useState(sleep ? formatTime(sleep.end) : '');
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (from === to) return setError(tr('Uyku ve uyanma saati aynı olamaz.'));
    const end = Date.parse(`${day}T${to}:00+03:00`);
    if (end > Date.parse(now)) return setError(tr('Uyku uyanınca kaydedilir; uyanma saati gelecekte olamaz.'));
    let start = Date.parse(`${day}T${from}:00+03:00`);
    // Uyanma saatinden sonraki uyku saati bir önceki güne aittir.
    if (start > end) start -= 86_400_000;
    run(saveCare(id, { kind: 'sleep', at: new Date(start).toISOString(), minutes: (end - start) / 60_000 }), onDone);
  };
  return (
    <Sheet title={sleep ? tr('Uykuyu düzelt') : tr('Uyku kaydet')} onClose={onClose}>
      <form onSubmit={submit}>
        <label>{tr('Uyandığınız gün')}<input type="date" required max={turkeyDay(now)} value={day} onChange={(e) => setDay(e.target.value)} /></label>
        <div className="when">
          <label>{tr('Uyuduğunuz saat')}<input type="time" required value={from} onChange={(e) => setFrom(e.target.value)} /></label>
          <label>{tr('Uyandığınız saat')}<input type="time" required value={to} onChange={(e) => setTo(e.target.value)} /></label>
        </div>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
      </form>
      {sleep?.recordId && <Remove busy={busy} remove={() => run(deleteCare(id), onDone)} />}
    </Sheet>
  );
}

/** Doktora götürülecek tek sayfa. Uygulama göndermez; kişi yazdırır veya PDF kaydeder. */
export function VisitView({ summary, personal }: { summary: VisitSummary; personal: boolean }) {
  return (
    <section className="panel full visit" aria-label={tr('Randevu özeti')}>
      <div className="panel-top"><h2>{tr('Randevu özeti')}</h2><button className="no-print" onClick={() => window.print()}>{tr('Yazdır veya PDF kaydet')}</button></div>
      <p className="meta">{summary.name && `${summary.name} · `}{date(summary.from)} – {date(summary.to)} · {tr('{0} durumudur', formatDateTime(summary.now))}{!personal && tr(' · Sentetik örnek veri')}</p>
      <h3>{tr('Sorularım')}</h3>
      {summary.questions.length ? <ol>{summary.questions.map((q) => <li key={q}>{q}</li>)}</ol>
        : <p className="meta">{tr('Soru seçilmedi. Bakım bölümündeki Notlar ve sorular kartından en çok 3 soru ekleyebilirsiniz.')}</p>}
      {summary.sections.map((s) => <div key={s.title}><h3>{s.title}</h3><ul>{s.lines.map((l) => <li key={l}>{l}</li>)}</ul></div>)}
      <p className="meta">{tr('Günlükteki kayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir. Raporlar, belgeler ve seçilmeyen notlar eklenmedi.')}</p>
    </section>
  );
}
