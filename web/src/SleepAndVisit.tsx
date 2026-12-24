import { useState, type FormEvent } from 'react';
import { saveSleepHours, type SleepReport, type VisitSummary } from './api';
import { deleteCare, saveCare } from './careApi';
import { Remove, Row, Rows, Sheet, useRun } from './careParts';
import { newId } from './EntryForm';
import { formatDateTime, formatDay, formatDuration, formatPercent, formatShortDay, formatTime, turkeyDay } from './format';

const date = (day: string) => formatDay(day).split(',')[0];

/** Şekerin takvim günü yerine kişinin uykusuna göre dağılımı; vardiyalı çalışan için. */
export function SleepView({ report, personal, reload }: { report: SleepReport; personal: boolean; reload: () => void }) {
  const [form, setForm] = useState<{ start: string; end: string; recordId?: string } | 'new'>();
  return (
    <>
      <p className="meta full">{formatShortDay(report.from)} – {formatShortDay(report.to)}. Gece yarısını aşan uyku tek uyku sayılır.{!personal && ' Sentetik örnek veri.'}</p>
      {report.notes.map((n) => <p key={n} className="banner full">{n}</p>)}
      {report.groups.length > 0 && (
        <section className="panel full" aria-label="Uyku ve uyanıklık">
          <h2>Uykuda ve uyanıkken</h2>
          <table className="plain">
            <thead><tr className="meta"><th scope="col">Dönem</th><th scope="col">Altında</th><th scope="col">Hedefte</th><th scope="col">Üstünde</th></tr></thead>
            <tbody>
              {report.groups.map((g) => (
                <tr key={g.code}>
                  <th scope="row"><span><strong>{g.title}</strong>{' '}<span className="meta">{g.averageMgDl === undefined ? 'Ölçüm yok' : `ortalama ${g.averageMgDl} mg/dL, ${formatDuration(g.measuredMinutes)} ölçüm`}</span></span></th>
                  {[g.belowPercent, g.inRangePercent, g.abovePercent].map((p, i) => <td key={i}>{p === undefined ? 'veri yok' : formatPercent(p)}</td>)}
                </tr>
              ))}
            </tbody>
          </table>
          <p className="meta last">Hedef {report.target.lowMgDl}–{report.target.highMgDl} mg/dL. Her ölçüm tek dönemde sayılır.</p>
        </section>
      )}
      <Hours report={report} onSaved={reload} />
      <section className="panel" aria-label="Uykular">
        <div className="panel-top"><h2>Uykular</h2><button className="no-print" onClick={() => setForm('new')}>Uyku kaydet</button></div>
        <Rows>
          {report.sleeps.map((s) => (
            <Row key={s.start} title={`${formatDateTime(s.start)} – ${formatTime(s.end)}`}
              about={s.lowestMgDl === undefined ? 'Bu uykuda ölçüm yok' : `En düşük ${s.lowestMgDl} mg/dL${s.lowMinutes ? `, ${formatDuration(s.lowMinutes)} 70 altında` : ''}`}
              status={s.recordId ? 'Kaydınız' : 'Alışılmış saat'} onClick={personal && s.recordId ? () => setForm(s) : undefined} />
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
    <section className="panel" aria-label="Alışılmış uyku saati">
      <h2>Alışılmış uyku saati</h2>
      <p className="meta">Uyku kaydı olmayan günlerde kullanılır. Vardiya değişen günlerde uykuyu ayrıca kaydedin.</p>
      <form onSubmit={submit}>
        <div className="when">
          <label>Uyku<input type="time" required value={sleepAt} onChange={(e) => setSleepAt(e.target.value)} /></label>
          <label>Uyanma<input type="time" required value={wakeAt} onChange={(e) => setWakeAt(e.target.value)} /></label>
        </div>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" disabled={busy}>Saatleri kaydet</button>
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
    if (from === to) return setError('Uyku ve uyanma saati aynı olamaz.');
    const end = Date.parse(`${day}T${to}:00+03:00`);
    if (end > Date.parse(now)) return setError('Uyku uyanınca kaydedilir; uyanma saati gelecekte olamaz.');
    let start = Date.parse(`${day}T${from}:00+03:00`);
    // Uyanma saatinden sonraki uyku saati bir önceki güne aittir.
    if (start > end) start -= 86_400_000;
    run(saveCare(id, { kind: 'sleep', at: new Date(start).toISOString(), minutes: (end - start) / 60_000 }), onDone);
  };
  return (
    <Sheet title={sleep ? 'Uykuyu düzelt' : 'Uyku kaydet'} onClose={onClose}>
      <form onSubmit={submit}>
        <label>Uyandığınız gün<input type="date" required max={turkeyDay(now)} value={day} onChange={(e) => setDay(e.target.value)} /></label>
        <div className="when">
          <label>Uyuduğunuz saat<input type="time" required value={from} onChange={(e) => setFrom(e.target.value)} /></label>
          <label>Uyandığınız saat<input type="time" required value={to} onChange={(e) => setTo(e.target.value)} /></label>
        </div>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>Kaydet</button>
      </form>
      {sleep?.recordId && <Remove busy={busy} remove={() => run(deleteCare(id), onDone)} />}
    </Sheet>
  );
}

/** Doktora götürülecek tek sayfa. Uygulama göndermez; kişi yazdırır veya PDF kaydeder. */
export function VisitView({ summary, personal }: { summary: VisitSummary; personal: boolean }) {
  return (
    <section className="panel full visit" aria-label="Randevu özeti">
      <div className="panel-top"><h2>Randevu özeti</h2><button className="no-print" onClick={() => window.print()}>Yazdır veya PDF kaydet</button></div>
      <p className="meta">{summary.name && `${summary.name} · `}{date(summary.from)} – {date(summary.to)} · {formatDateTime(summary.now)} durumudur{!personal && ' · Sentetik örnek veri'}</p>
      <h3>Sorularım</h3>
      {summary.questions.length ? <ol>{summary.questions.map((q) => <li key={q}>{q}</li>)}</ol>
        : <p className="meta">Soru seçilmedi. Bakım bölümündeki Notlar ve sorular kartından en çok 3 soru ekleyebilirsiniz.</p>}
      {summary.sections.map((s) => <div key={s.title}><h3>{s.title}</h3><ul>{s.lines.map((l) => <li key={l}>{l}</li>)}</ul></div>)}
      <p className="meta">Günlükteki kayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir. Raporlar, belgeler ve seçilmeyen notlar eklenmedi.</p>
    </section>
  );
}
