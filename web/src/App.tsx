import { useEffect, useRef, useState } from 'react';
import { fetchDay, fetchSession, setSeparate, SignedOut, signOut, type CareEvent, type DayView, type Session } from './api';
import { addDays, describe, detailFields, formatAge, formatDateTime, formatDay, formatTime, formatUnits, gapText, isGlucose, itemRow, separateChoice, toItems, type Filter, type Item } from './format';
import { EntryForm } from './EntryForm';
import { GlucoseChart } from './GlucoseChart';
import { SignIn } from './SignIn';

const FILTERS: [Filter, string][] = [['all', 'Tümü'], ['glucose', 'Glukoz'], ['meal', 'Öğün'], ['insulin', 'İnsülin']];

/** Oturum durumuna göre giriş ekranını veya günlüğü gösterir. */
export function App() {
  const [session, setSession] = useState<Session | 'error'>();
  const [attempt, setAttempt] = useState(0);
  const check = () => setAttempt((n) => n + 1);

  useEffect(() => {
    const abort = new AbortController();
    fetchSession(abort.signal).then(setSession, () => { if (!abort.signal.aborted) setSession('error'); });
    return () => abort.abort();
  }, [attempt]);

  if (session && session !== 'error' && session.signedIn) return <Diary personal={session.personal} onSignedOut={check} />;
  return (
    <main>
      <h1>Bakım Günlüğü</h1>
      {!session && <p role="status">Yükleniyor…</p>}
      {session === 'error' && (
        <div role="alert" className="banner">
          Sunucuya ulaşılamadı. Arka ucun çalıştığını kontrol edin. <button onClick={check}>Yeniden dene</button>
        </div>
      )}
      {session && session !== 'error' && <SignIn accountExists={session.accountExists} onSignedIn={check} />}
    </main>
  );
}

const REFRESH_MS = 60_000;
const IDLE_MS = 30 * 60_000;

export function Diary({ personal = false, onSignedOut = () => {} }: { personal?: boolean; onSignedOut?: () => void }) {
  const [requested, setRequested] = useState('today');
  const [result, setResult] = useState<{ requested: string; view?: DayView; error?: boolean }>();
  const [attempt, setAttempt] = useState(0);
  const [filter, setFilter] = useState<Filter>('all');
  const [open, setOpen] = useState<Item>();
  const [form, setForm] = useState<{ event?: CareEvent }>();
  const [notice, setNotice] = useState<{ savedId?: string }>();

  const [leaveFailed, setLeaveFailed] = useState(false);
  const lastActivity = useRef(Date.now());
  // Geri çağrı her çizimde değişse de gün yeniden yüklenmesin; açık pencere varken yenileme yapılmaz.
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const busy = useRef(false);
  busy.current = !!open || !!form;

  useEffect(() => {
    const abort = new AbortController();
    const load = () => fetchDay(requested, abort.signal).then(
      (view) => { if (!abort.signal.aborted) setResult({ requested, view }); },
      (e) => {
        if (abort.signal.aborted) return;
        if (e instanceof SignedOut) signedOut.current();
        else setResult({ requested, error: true });
      },
    );
    setResult(undefined);
    load();
    if (!personal) return () => abort.abort();

    // Gerçek saatte açık kalan ekran eski değeri yeni gibi göstermemelidir; yenilenemezse hata yazılır.
    // Yenileme oturumu açık tuttuğu için uzun süre dokunulmayan ekranda çıkış yapılır.
    const active = () => { lastActivity.current = Date.now(); };
    const refresh = () => {
      if (document.visibilityState === 'hidden') return;
      if (Date.now() - lastActivity.current > IDLE_MS) signOut().catch(() => {}).then(() => signedOut.current());
      else if (!busy.current) load();
    };
    const timer = setInterval(refresh, REFRESH_MS);
    document.addEventListener('visibilitychange', refresh);
    document.addEventListener('pointerdown', active);
    document.addEventListener('keydown', active);
    return () => {
      abort.abort();
      clearInterval(timer);
      document.removeEventListener('visibilitychange', refresh);
      document.removeEventListener('pointerdown', active);
      document.removeEventListener('keydown', active);
    };
  }, [requested, attempt, personal]);

  // Yalnız istenen güne ait yanıt gösterilir; başka günün verisi yeni tarih altında görünmez.
  const current = result?.requested === requested ? result : undefined;

  const go = (day: string) => { setNotice(undefined); setRequested(day); };
  const reload = () => setAttempt((n) => n + 1);

  return (
    <main>
      <h1>Bakım Günlüğü</h1>
      {personal && <p><button onClick={() => signOut().then(onSignedOut, () => setLeaveFailed(true))}>Çıkış yap</button></p>}
      {leaveFailed && <p role="alert" className="banner">Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.</p>}
      {!current && <p role="status">Yükleniyor…</p>}
      {current?.error && (
        <div role="alert" className="banner">
          Veri alınamadı. Bu, kayıt olmadığı anlamına gelmez. Arka ucun çalıştığını kontrol edin.{' '}
          <button onClick={() => setAttempt(attempt + 1)}>Yeniden dene</button>
          {requested !== 'today' && <button onClick={() => setRequested('today')}>Bugüne dön</button>}
        </div>
      )}
      {current?.view && notice && <Notice saved={current.view.events.find((e) => e.id === notice.savedId)} deleted={!notice.savedId} />}
      {current?.view && (
        <Day personal={personal} view={current.view} filter={filter} setFilter={setFilter} go={go} open={setOpen}
          add={() => { setNotice(undefined); setForm({}); }} />
      )}
      {open && current?.view && (
        <Details item={open} events={current.view.events} onClose={() => setOpen(undefined)}
          onChanged={() => { setOpen(undefined); setNotice(undefined); reload(); }}
          onEdit={(event) => { setOpen(undefined); setNotice(undefined); setForm({ event }); }} />
      )}
      {form && current?.view && (
        <EntryForm personal={personal} event={form.event} day={current.view.day} today={current.view.today} now={current.view.now}
          onClose={() => setForm(undefined)}
          onSaved={(savedId, day) => {
            setForm(undefined);
            setNotice({ savedId });
            setRequested(day === current.view!.today ? 'today' : day);
            reload();
          }}
          onDeleted={() => { setForm(undefined); setNotice({}); reload(); }} />
      )}
    </main>
  );
}

function Notice({ saved, deleted }: { saved?: CareEvent; deleted: boolean }) {
  if (deleted) return <p role="status" className="banner">Kayıt silindi.</p>;
  if (!saved) return null;
  return (
    <p role="status" className="banner">
      Kaydedildi: {formatDateTime(saved.effectiveAt)}, {describe(saved).title}, {describe(saved).value}.
      {saved.possibleDuplicateOf && ' Başka bir dozun kopyası olabileceği için toplama katılmadı. Ayrı bir dozsa listeden kaydı açıp onaylayın.'}
    </p>
  );
}

function Day({ personal, view, filter, setFilter, go, open, add }: {
  personal: boolean; view: DayView; filter: Filter; setFilter: (f: Filter) => void; go: (day: string) => void; open: (item: Item) => void; add: () => void;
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
      <p className="banner">
        {personal ? `Kişisel günlük. Saat: ${formatDateTime(now)} (Türkiye). Tedavi önerisi vermez.`
          : `Sentetik örnek veri. Örnek saat: ${formatDateTime(now)} (Türkiye). Tedavi önerisi vermez. Gerçek sağlık verisi girmeyin.`}
      </p>
      <h2>{isToday ? 'Bugün · ' : ''}{formatDay(day)}</h2>
      <nav className="days">
        <button onClick={() => go(addDays(day, -1))}>‹ Önceki gün</button>
        <button disabled={isToday} onClick={() => go(addDays(day, 1) === today ? 'today' : addDays(day, 1))}>Sonraki gün ›</button>
      </nav>
      <p className="add"><button className="primary" onClick={add}>+ Kayıt ekle</button></p>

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

function Details({ item, events, onClose, onChanged, onEdit }: {
  item: Item; events: CareEvent[]; onClose: () => void; onChanged: () => void; onEdit: (event: CareEvent) => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  // showModal odağı içeride tutar ve Esc ile kapanır; jsdom desteklemediği için yedek var.
  useEffect(() => {
    const dialog = ref.current!;
    if (dialog.showModal) dialog.showModal();
    else dialog.setAttribute('open', '');
  }, []);
  return (
    <dialog ref={ref} onClose={onClose} aria-labelledby="detail-title">
      <button onClick={onClose}>Kapat</button>{' '}
      {item.events[0].editable && <button onClick={() => onEdit(item.events[0])}>Düzelt veya sil</button>}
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
