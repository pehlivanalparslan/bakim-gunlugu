import { useEffect, useRef, useState } from 'react';
import { fetchDay, setSeparate, type CareEvent, type DayView } from './api';
import { addDays, detailFields, formatAge, formatDateTime, formatDay, formatTime, formatUnits, gapText, isGlucose, itemRow, separateChoice, toItems, type Filter, type Item } from './format';
import { GlucoseChart } from './GlucoseChart';

const FILTERS: [Filter, string][] = [['all', 'Tümü'], ['glucose', 'Glukoz'], ['meal', 'Öğün'], ['insulin', 'İnsülin']];

export function App() {
  const [requested, setRequested] = useState('today');
  const [result, setResult] = useState<{ requested: string; view?: DayView; error?: boolean }>();
  const [attempt, setAttempt] = useState(0);
  const [filter, setFilter] = useState<Filter>('all');
  const [open, setOpen] = useState<Item>();

  useEffect(() => {
    const abort = new AbortController();
    setResult(undefined);
    fetchDay(requested, abort.signal).then(
      (view) => setResult({ requested, view }),
      () => { if (!abort.signal.aborted) setResult({ requested, error: true }); },
    );
    return () => abort.abort();
  }, [requested, attempt]);

  // Yalnız istenen güne ait yanıt gösterilir; başka günün verisi yeni tarih altında görünmez.
  const current = result?.requested === requested ? result : undefined;

  return (
    <main>
      <h1>Bakım Günlüğü</h1>
      {!current && <p role="status">Yükleniyor…</p>}
      {current?.error && (
        <div role="alert" className="banner">
          Veri alınamadı. Bu, kayıt olmadığı anlamına gelmez. Arka ucun çalıştığını kontrol edin.{' '}
          <button onClick={() => setAttempt(attempt + 1)}>Yeniden dene</button>
          {requested !== 'today' && <button onClick={() => setRequested('today')}>Bugüne dön</button>}
        </div>
      )}
      {current?.view && <Day view={current.view} filter={filter} setFilter={setFilter} go={setRequested} open={setOpen} />}
      {open && current?.view && (
        <Details item={open} events={current.view.events} onClose={() => setOpen(undefined)}
          onChanged={() => { setOpen(undefined); setAttempt((n) => n + 1); }} />
      )}
    </main>
  );
}

function Day({ view, filter, setFilter, go, open }: {
  view: DayView; filter: Filter; setFilter: (f: Filter) => void; go: (day: string) => void; open: (item: Item) => void;
}) {
  const { day, today, now, summary, events } = view;
  const isToday = day === today;
  const readings = events.filter(isGlucose);
  const last = readings[readings.length - 1];
  const age = last ? Math.floor((Date.parse(now) - Date.parse(last.effectiveAt)) / 60_000) : 0;
  const lastBolus = events.find((e) => e.id === summary.lastBolusId);
  const items = toItems(events, filter);

  return (
    <>
      <p className="banner">Sentetik örnek veri. Örnek saat: {formatDateTime(now)} (Türkiye). Tedavi önerisi vermez.</p>
      <h2>{isToday ? 'Bugün · ' : ''}{formatDay(day)}</h2>
      <nav className="days">
        <button onClick={() => go(addDays(day, -1))}>‹ Önceki gün</button>
        <button disabled={isToday} onClick={() => go(addDays(day, 1) === today ? 'today' : addDays(day, 1))}>Sonraki gün ›</button>
      </nav>

      <div className="cards">
        <section className="panel" aria-label="Glukoz özeti">
          <h3>{isToday ? 'Son glukoz' : 'Günün son glukozu'}</h3>
          {last ? (
            <>
              <p className="big">{last.value} mg/dL</p>
              <p className="meta">{last.type === 'sensor' ? 'Sensör' : 'Parmak ucu'} · {formatTime(last.effectiveAt)}</p>
              <p className="meta">{isToday ? `${formatAge(age)}${age > 15 ? ' · Güncel değil' : ''}` : 'Geçmiş ölçüm'}</p>
              <p className="meta">{last.source.name}</p>
            </>
          ) : <p className="meta">Veri yok</p>}
        </section>
        <section className="panel" aria-label="İnsülin özeti">
          <h3>Teyitli insülin</h3>
          <p className="big" data-testid="total">{summary.total === undefined ? 'Veri yok' : formatUnits(summary.total)}</p>
          {summary.total !== undefined && (
            <p className="meta">{summary.gaps.length ? 'Kısmi toplam' : 'Kaynaklarda bilinen eksik yok'}{isToday ? ` · ${formatTime(now)} itibarıyla` : ''}</p>
          )}
          {summary.estimated && <p className="meta">Toplamın bir kısmı gece yarısını aşan bazaldan süreye göre tahmin edildi</p>}
          <p className="meta">Bolus: {formatUnits(summary.bolus)}</p>
          <p className="meta">Mikrobolus: {summary.microbolus === undefined ? 'kayıt yok' : formatUnits(summary.microbolus)}</p>
          <p className="meta">Bazal: {formatUnits(summary.basal)}</p>
          {lastBolus && <p className="meta">Son teyitli bolus: {formatTime(lastBolus.effectiveAt)}, {formatUnits(lastBolus.countedUnits)}, {lastBolus.source.name}</p>}
          {summary.gaps.map((g) => <p key={g.code} className="gap">Eksik: {gapText(g)}</p>)}
        </section>
      </div>

      <GlucoseChart key={day} readings={readings} day={day} />

      <h2>Zaman çizelgesi</h2>
      <div className="filters" role="group" aria-label="Kayıt türü">
        {FILTERS.map(([key, label]) => (
          <button key={key} aria-pressed={filter === key} onClick={() => setFilter(key)}>{filter === key ? '✓ ' : ''}{label}</button>
        ))}
      </div>
      {!items.length && <p className="meta">Bu gün ve filtre için kayıt yok. Kayıt olmaması, insülin verilmediği veya öğün yenmediği anlamına gelmez.</p>}
      <ul>
        {items.map((item) => {
          const row = itemRow(item);
          return (
            <li key={item.key}>
              <button className="row" onClick={() => open(item)}>
                <strong>{row.time} · {row.title}</strong>
                <span>{row.value}</span>
                {row.status && <span className="meta">{row.status}</span>}
                <span className="meta">Kaynak: {row.source}</span>
              </button>
            </li>
          );
        })}
      </ul>
    </>
  );
}

function Details({ item, events, onClose, onChanged }: { item: Item; events: CareEvent[]; onClose: () => void; onChanged: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  // showModal odağı içeride tutar ve Esc ile kapanır; jsdom desteklemediği için yedek var.
  useEffect(() => {
    const dialog = ref.current!;
    if (dialog.showModal) dialog.showModal();
    else dialog.setAttribute('open', '');
  }, []);
  return (
    <dialog ref={ref} onClose={onClose} aria-labelledby="detail-title">
      <button onClick={onClose}>Kapat</button>
      <h2 id="detail-title">{itemRow(item).title}</h2>
      {item.events.map((e) => <Separate key={e.id} event={e} events={events} onChanged={onChanged} />)}
      {item.events.map((e) => (
        <dl key={e.id} className="panel">
          {detailFields(e).map(([label, value], i) => (
            <div key={i}><dt className="meta">{label}</dt><dd>{value}</dd></div>
          ))}
        </dl>
      ))}
    </dialog>
  );
}

/** Olası kopyayı ayrı doz olarak onaylama veya onayı geri alma. */
function Separate({ event, events, onChanged }: { event: CareEvent; events: CareEvent[]; onChanged: () => void }) {
  const [state, setState] = useState<'idle' | 'saving' | 'failed'>('idle');
  const choice = separateChoice(event, events);
  if (!choice) return null;
  const save = () => {
    setState('saving');
    setSeparate(event.id, choice.otherId, choice.separate).then(onChanged, () => setState('failed'));
  };
  return (
    <section className="banner" aria-label="Ayrı doz onayı">
      <p>{choice.text}</p>
      <button disabled={state === 'saving'} onClick={save}>{choice.button}</button>
      {state === 'failed' && <p role="alert">İşlem tamamlanamadı. Kapatıp günü yenileyin ve kaydın durumunu kontrol edin.</p>}
    </section>
  );
}
