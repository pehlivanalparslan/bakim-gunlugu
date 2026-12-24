import { useEffect, useRef, useState, type FormEvent } from 'react';
import { SignedOut, signOut } from './api';
import { Sheet, useRun } from './careParts';
import { newId } from './EntryForm';
import { formatDateTime, formatNumber, formatTime, formatUnits, parseNumber, turkeyDay } from './format';
import { Icon } from './Icon';
import { actOnTask, createTask, fetchTasks, readTask, type ActionInput, type Task, type TaskInput, type TaskKind, type TasksView } from './shareApi';
import { useAutoRefresh } from './useAutoRefresh';
import { append, Dictate } from './VoiceSheet';

const KINDS: [TaskKind, string][] = [['insulin', 'İnsülin'], ['longInsulin', 'Uzun etkili insülin'], ['glucose', 'Şeker'], ['meal', 'Öğün'], ['other', 'Diğer']];
const OUTCOMES = [['done', 'Yapıldı'], ['partial', 'Kısmen'], ['notDone', 'Yapılmadı']] as const;
const INSULIN_TASKS: [TaskKind, string][] = [['insulin', 'Hızlı etkili'], ['longInsulin', 'Uzun etkili']];
const isInsulin = (kind: TaskKind) => kind === 'insulin' || kind === 'longInsulin';
/** Durum renk dışında simge ve sözle de anlatılır. */
const STATES = { done: ['✓', 'Tamam'], waiting: ['○', 'Bekliyor'], review: ['!', 'İnceleme gerekir'], off: ['–', 'Yok'] } as const;

/** Bakım devri: kim okudu, kim üstlendi, ne bildirildi ve cihaz neyi teyit etti. */
export function Tasks({ personal = false, onSignedOut = () => {} }: { personal?: boolean; onSignedOut?: () => void }) {
  const [view, setView] = useState<TasksView>();
  const [failed, setFailed] = useState(false);
  const [form, setForm] = useState<{ kind: 'new' } | { kind: 'report' | 'cancel'; task: Task }>();
  const [notice, setNotice] = useState<string>();
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const alive = useRef(true);

  const load = () => fetchTasks().then(
    (next) => { if (alive.current) { setView(next); setFailed(false); } },
    (e) => { if (e instanceof SignedOut) signedOut.current(); else if (alive.current) setFailed(true); });
  useEffect(() => { alive.current = true; load(); return () => { alive.current = false; }; }, []);
  useAutoRefresh(personal, !!form, load, onSignedOut);

  const done = (text: string) => { setForm(undefined); setNotice(text); load(); };
  const open = view?.tasks.filter((t) => !t.closed) ?? [];
  const closed = view?.tasks.filter((t) => t.closed) ?? [];
  const card = (t: Task) => <TaskCard key={t.id} task={t} ask={(kind) => { setNotice(undefined); setForm({ kind, task: t }); }} reload={load} />;
  return (
    <main className="care tasks">
      <div className="top">
        <h1>Kim ilgileniyor?</h1>
        {personal && <button onClick={() => signOut().then(onSignedOut, () => setNotice('Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.'))}>Çıkış yap</button>}
      </div>
      {!personal && <p className="meta context">Örnek kip. Gerçek sağlık verisi girmeyin.</p>}
      {failed && (
        <div role="alert" className="banner">
          Görevler alınamadı.{view && ` Aşağıdakiler ${formatDateTime(view.now)} durumudur; başkası bu arada üstlenmiş olabilir.`} <button onClick={load}>Yeniden dene</button>
        </div>
      )}
      {!view && !failed && <p role="status">Yükleniyor…</p>}
      {notice && <p role="status" className="banner">{notice}</p>}
      {view && (
        <>
          <button className="primary" onClick={() => { setNotice(undefined); setForm({ kind: 'new' }); }}>Görev ekle</button>
          {!open.length && <p className="meta">Açık görev yok.</p>}
          {open.map(card)}
          {!!closed.length && <><h2>Son 7 günde kapananlar</h2>{closed.map(card)}</>}
          <p className="meta">Bu ekran telefona bildirim göndermez; yeni görevi görmek için ekranı açmak gerekir. Acil durumda telefonla arayın.</p>
        </>
      )}
      {form && view && (form.kind === 'new' ? <NewTask view={view} personal={personal} onClose={() => setForm(undefined)} onDone={done} />
        : form.kind === 'report' ? <Report task={form.task} now={personal ? new Date().toISOString() : view.now} onClose={() => { setForm(undefined); load(); }} onDone={done} />
          : <Cancel task={form.task} onClose={() => { setForm(undefined); load(); }} onDone={done} />)}
    </main>
  );
}

function TaskCard({ task, ask, reload }: { task: Task; ask: (kind: 'report' | 'cancel') => void; reload: () => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const read = useRef(false);
  // Yanıt kaybolursa aynı işlem aynı kimlikle yeniden gönderilir.
  const request = useRef<{ key: string; id: string }>(undefined);

  const act = (input: Omit<ActionInput, 'version'>) => {
    const key = JSON.stringify([input, task.version]);
    if (request.current?.key !== key) request.current = { key, id: newId() };
    setBusy(true);
    setError(undefined);
    actOnTask(task.id, request.current.id, { ...input, version: task.version })
      .catch((e: Error) => setError(e.message)).finally(() => { setBusy(false); reload(); });
  };
  const has = (action: Task['actions'][number]) => task.actions.includes(action);
  const button = (label: string, input: Omit<ActionInput, 'version'>, primary = false) =>
    <button className={primary ? 'primary' : undefined} disabled={busy} onClick={() => act(input)}>{label}</button>;
  return (
    <details className="panel task" onToggle={(e) => {
      if (!e.currentTarget.open || read.current) return;
      read.current = true;
      readTask(task.id).then(reload, () => { read.current = false; });
    }}>
      <summary>
        <span><strong>{task.title}</strong>
          <span className="meta">{[KINDS.find(([k]) => k === task.kind)![1], task.dueAt && formatDateTime(task.dueAt)].filter(Boolean).join(' · ')}</span>
          <span>{task.statusText}</span></span>
        {task.late && <span className="tag">Gecikti</span>}
        <Icon name="next" size={18} />
      </summary>
      <div className="task-body">
        {task.plannedUnits !== undefined && <p>Yazılan miktar: <strong>{formatUnits(task.plannedUnits)}</strong> <span className="meta">({task.createdBy} yazdı, uygulama hesaplamadı)</span></p>}
        {task.note && <p>{task.note}</p>}
        <ul className="stages">
          {task.stages.map((s) => (
            <li key={s.code} className={s.state}><span aria-hidden="true" className="mark">{STATES[s.state][0]}</span>
              <span><strong>{s.name}</strong> <span className="hidden-text">{STATES[s.state][1]}.</span> <span className="meta">{s.text}</span></span></li>
          ))}
        </ul>
        {!!task.candidates.length && has('link') && (
          <section className="banner" aria-label="Yakındaki doz kayıtları">
            <strong>Yakın saatte doz kaydı var. Bildirilen dozla aynı mı?</strong>
            {task.candidates.map((c) => (
              <p key={c.eventId}>{formatDateTime(c.at)}, {formatUnits(c.units)}, {c.source}{c.device ? '' : ' (elle girilmiş)'}<br />
                {button('Aynı doz, eşleştir', { action: 'link', eventId: c.eventId })}</p>
            ))}
          </section>
        )}
        {error && <p role="alert" className="banner">{error}</p>}
        <div className="buttons">
          {has('take') && button(task.status === 'taken' ? 'Görevi devral' : 'Ben ilgileniyorum', { action: 'take', ...(task.status === 'taken' && { replace: true }) }, true)}
          {has('report') && <button className={has('take') ? undefined : 'primary'} disabled={busy} onClick={() => ask('report')}>{task.closed || task.status === 'review' ? 'Bildirimi düzelt' : 'Sonucu bildir'}</button>}
          {has('record') && button(task.candidates.length ? 'Ayrı doz, günlüğe ekle' : 'Dozu günlüğe ekle', { action: 'record', ...(task.candidates.length && { separate: true }) })}
          {has('unlink') && button('Eşleştirmeyi kaldır', { action: 'unlink' })}
          {has('release') && button('Görevi bırak', { action: 'release' })}
          {has('cancel') && <button disabled={busy} onClick={() => ask('cancel')}>Görevi iptal et</button>}
        </div>
        <p className="meta">Görebilenler: {task.audience.join(', ')}</p>
        <details className="history"><summary><Icon name="next" size={18} />Geçmiş</summary>
          <ul>{task.history.map((h, i) => <li key={i}><span className="meta">{formatDateTime(h.at)}</span> {h.person} {h.text}</li>)}</ul>
        </details>
      </div>
    </details>
  );
}

function NewTask({ view, personal, onClose, onDone }: { view: TasksView; personal: boolean; onClose: () => void; onDone: (notice: string) => void }) {
  const now = personal ? new Date().toISOString() : view.now;
  const [id] = useState(newId);
  const [kind, setKind] = useState<TaskKind>('insulin');
  const [title, setTitle] = useState('');
  const [note, setNote] = useState('');
  const [units, setUnits] = useState('');
  const [date, setDate] = useState(turkeyDay(now));
  const [time, setTime] = useState('');
  const [audience, setAudience] = useState(view.people.map((p) => p.id));
  const { busy, error, setError, run } = useRun();
  const names = view.people.filter((p) => audience.includes(p.id)).map((p) => p.name).join(', ');

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const plannedUnits = isInsulin(kind) && units.trim() ? parseNumber(units) : undefined;
    if (Number.isNaN(plannedUnits)) return setError('Miktarı sayı olarak yazın, örneğin 2,5. Bilmiyorsanız boş bırakın.');
    const input: TaskInput = { kind, title, note: note.trim() || undefined, plannedUnits, audience, dueAt: time ? `${date}T${time}:00+03:00` : undefined };
    run(createTask(id, input), () => onDone('Görev eklendi.'));
  };
  return (
    <Sheet title="Görev ekle" onClose={onClose}>
      {!personal && <p className="banner">Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.</p>}
      <form onSubmit={submit}>
        <div className="segments" role="group" aria-label="Görev türü">
          {KINDS.filter(([key]) => key !== 'longInsulin').map(([key, label]) => (
            <button key={key} type="button" aria-pressed={key === 'insulin' ? isInsulin(kind) : kind === key} onClick={() => setKind(key)}>{label}</button>
          ))}
        </div>
        {isInsulin(kind) && <div className="segments" role="group" aria-label="İnsülin türü">
          {INSULIN_TASKS.map(([key, label]) => <button key={key} type="button" aria-pressed={kind === key} onClick={() => setKind(key)}>{label}</button>)}
        </div>}
        <label>Ne yapılacak?<input value={title} required maxLength={80} placeholder="Öğle dozu" onChange={(e) => setTitle(e.target.value)} /></label>
        {isInsulin(kind) && <label>Miktar (ünite)<input value={units} inputMode="decimal" autoComplete="off" aria-describedby="task-units" onChange={(e) => setUnits(e.target.value)} />
          <span id="task-units" className="meta">Yazdığınız miktar aynen gösterilir; uygulama hesaplamaz. Bilmiyorsanız boş bırakın.</span></label>}
        <div className="when">
          <label>Tarih<input type="date" value={date} required onChange={(e) => setDate(e.target.value)} /></label>
          <label>Saat (isteğe bağlı)<input type="time" value={time} onChange={(e) => setTime(e.target.value)} /></label>
        </div>
        <label>Not (isteğe bağlı)<textarea value={note} maxLength={300} rows={3} onChange={(e) => setNote(e.target.value)} /></label>
        <Dictate onText={(said) => setNote((old) => append(old, said, 300))} />
        <fieldset>
          <legend>Kim görecek?</legend>
          {view.people.map((p) => (
            <label key={p.id} className="tick"><input type="checkbox" checked={p.id === 'owner' || audience.includes(p.id)} disabled={p.id === 'owner'}
              onChange={(e) => setAudience(e.target.checked ? [...audience, p.id] : audience.filter((a) => a !== p.id))} />{p.name}</label>
          ))}
        </fieldset>
        <p className="meta">Görevi, notu ve yapılan işlemleri görecekler: {names}. Görevi siz de görürsünüz.</p>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>Kaydet</button>
      </form>
    </Sheet>
  );
}

function Report({ task, now, onClose, onDone }: { task: Task; now: string; onClose: () => void; onDone: (notice: string) => void }) {
  const correcting = task.closed && task.status !== 'cancelled' || task.status === 'review';
  const request = useRef<{ key: string; id: string }>(undefined);
  const [outcome, setOutcome] = useState<ActionInput['outcome']>();
  const [units, setUnits] = useState('');
  const [date, setDate] = useState(turkeyDay(now));
  const [time, setTime] = useState(formatTime(now));
  const [note, setNote] = useState('');
  const [reason, setReason] = useState('');
  const { busy, error, setError, run } = useRun();

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!outcome) return setError('Sonucu seçin.');
    const given = outcome !== 'notDone';
    const amount = given && isInsulin(task.kind) && units.trim() ? parseNumber(units) : undefined;
    if (Number.isNaN(amount)) return setError('Miktarı sayı olarak yazın, örneğin 2,5. Bilmiyorsanız boş bırakın.');
    const input: ActionInput = { action: 'report', version: task.version, outcome, units: amount, givenAt: given ? `${date}T${time}:00+03:00` : undefined,
      note: note.trim() || undefined, reason: reason.trim() || undefined };
    const key = JSON.stringify(input);
    if (request.current?.key !== key) request.current = { key, id: newId() };
    run(actOnTask(task.id, request.current.id, input), () => onDone('Bildirildi.'));
  };
  return (
    <Sheet title={correcting ? 'Bildirimi düzelt' : 'Sonucu bildir'} onClose={onClose}>
      <form onSubmit={submit}>
        <p><strong>{task.title}</strong>{task.plannedUnits !== undefined && ` · yazılan miktar ${formatNumber(task.plannedUnits)} ünite`}</p>
        <div className="segments" role="group" aria-label="Sonuç">
          {OUTCOMES.map(([key, label]) => <button key={key} type="button" aria-pressed={outcome === key} onClick={() => setOutcome(key)}>{label}</button>)}
        </div>
        {outcome && outcome !== 'notDone' && (
          <>
            {isInsulin(task.kind) && <label>Gerçekte verilen miktar (ünite)<input value={units} inputMode="decimal" autoComplete="off" aria-describedby="given-units" onChange={(e) => setUnits(e.target.value)} />
              <span id="given-units" className="meta">Bilmiyorsanız boş bırakın; sıfır değil "bilinmiyor" sayılır.</span></label>}
            <div className="when">
              <label>Tarih<input type="date" value={date} required onChange={(e) => setDate(e.target.value)} /></label>
              <label>Saat<input type="time" value={time} required onChange={(e) => setTime(e.target.value)} /></label>
            </div>
          </>
        )}
        {correcting && <label>Neden düzeltiyorsunuz?<input value={reason} required maxLength={300} onChange={(e) => setReason(e.target.value)} /></label>}
        <label>Not (isteğe bağlı)<textarea value={note} maxLength={300} rows={3} onChange={(e) => setNote(e.target.value)} /></label>
        <Dictate onText={(said) => setNote((old) => append(old, said, 300))} />
        <p className="meta">Görecekler: {task.audience.join(', ')}.{isInsulin(task.kind) && ' Bildirim insülin toplamını değiştirmez; toplama yalnız cihaz kaydı veya günlüğe eklenen doz girer.'}{correcting && ' İlk bildirim geçmişte kalır.'}</p>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>Bildir</button>
      </form>
    </Sheet>
  );
}

function Cancel({ task, onClose, onDone }: { task: Task; onClose: () => void; onDone: (notice: string) => void }) {
  const [request] = useState(newId);
  const [reason, setReason] = useState('');
  const { busy, error, run } = useRun();
  return (
    <Sheet title="Görevi iptal et" onClose={onClose}>
      <form onSubmit={(e) => { e.preventDefault(); run(actOnTask(task.id, request, { action: 'cancel', version: task.version, reason: reason.trim() || undefined }), () => onDone('Görev iptal edildi.')); }}>
        <p>{task.title}. {task.status === 'taken' && `${task.statusText}; iptal ettiğinizi ayrıca haber verin.`} Uygulanmış olabilirse sonucu yine de bildirilebilir.</p>
        <label>Neden (isteğe bağlı)<input value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} /></label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>İptal et</button>
      </form>
    </Sheet>
  );
}
