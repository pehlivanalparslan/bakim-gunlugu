import { useEffect, useRef, useState, type FormEvent } from 'react';
import { SignedOut, signOut } from './api';
import { Sheet, useRun } from './careParts';
import { newId } from './EntryForm';
import { formatDateTime, formatNumber, formatTime, formatUnits, parseNumber, turkeyDay } from './format';
import { Icon } from './Icon';
import { actOnTask, createTask, fetchTasks, readTask, type ActionInput, type Task, type TaskInput, type TaskKind, type TasksView } from './shareApi';
import { newest } from './newest';
import { useAutoRefresh } from './useAutoRefresh';
import { tr } from './i18n';
import { append, Dictate } from './VoiceSheet';

const KINDS = (): [TaskKind, string][] => [['insulin', tr('İnsülin')], ['longInsulin', tr('Uzun etkili insülin')], ['glucose', tr('Şeker')], ['meal', tr('Öğün')], ['other', tr('Diğer')]];
const OUTCOMES = () => ([['done', tr('Yapıldı')], ['partial', tr('Kısmen')], ['notDone', tr('Yapılmadı')]] as const);
const INSULIN_TASKS = (): [TaskKind, string][] => [['insulin', tr('Hızlı etkili')], ['longInsulin', tr('Uzun etkili')]];
const isInsulin = (kind: TaskKind) => kind === 'insulin' || kind === 'longInsulin';
/** Durum renk dışında simge ve sözle de anlatılır. */
const STATES = () => ({ done: ['✓', tr('Tamam')], waiting: ['○', tr('Bekliyor')], review: ['!', tr('İnceleme gerekir')], off: ['–', tr('Yok')] } as const);

/** Bakım devri: kim okudu, kim üstlendi, ne bildirildi ve cihaz neyi teyit etti. */
export function Tasks({ personal = false, onSignedOut = () => {} }: { personal?: boolean; onSignedOut?: () => void }) {
  const [view, setView] = useState<TasksView>();
  const [failed, setFailed] = useState(false);
  const [form, setForm] = useState<{ kind: 'new' } | { kind: 'report' | 'cancel'; task: Task }>();
  const [notice, setNotice] = useState<string>();
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const alive = useRef(true);

  const [start] = useState(newest);

  const load = () => {
    const fresh = start();
    return fetchTasks().then(
      (next) => { if (alive.current && fresh()) { setView(next); setFailed(false); } },
      (e) => { if (!fresh()) return; if (e instanceof SignedOut) signedOut.current(); else if (alive.current) setFailed(true); });
  };
  useEffect(() => { alive.current = true; load(); return () => { alive.current = false; }; }, []);
  useAutoRefresh(personal, !!form, load, onSignedOut);

  const done = (text: string) => { setForm(undefined); setNotice(text); load(); };
  const open = view?.tasks.filter((t) => !t.closed) ?? [];
  const closed = view?.tasks.filter((t) => t.closed) ?? [];
  const card = (t: Task) => <TaskCard key={t.id} task={t} ask={(kind) => { setNotice(undefined); setForm({ kind, task: t }); }} reload={load} />;
  return (
    <main className="care tasks">
      <div className="top">
        <h1>{tr('Kim ilgileniyor?')}</h1>
        {personal && <button onClick={() => signOut().then(onSignedOut, () => setNotice(tr('Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.')))}>{tr('Çıkış yap')}</button>}
      </div>
      {!personal && <p className="meta context">{tr('Örnek kip. Gerçek sağlık verisi girmeyin.')}</p>}
      {failed && (
        <div role="alert" className="banner">
          {tr('Görevler alınamadı.')}{view && tr(' Aşağıdakiler {0} durumudur; başkası bu arada üstlenmiş olabilir.', formatDateTime(view.now))} <button onClick={load}>{tr('Yeniden dene')}</button>
        </div>
      )}
      {!view && !failed && <p role="status">{tr('Yükleniyor…')}</p>}
      {notice && <p role="status" className="banner">{notice}</p>}
      {view && (
        <>
          <button className="primary" onClick={() => { setNotice(undefined); setForm({ kind: 'new' }); }}>{tr('Görev ekle')}</button>
          {!open.length && <p className="meta">{tr('Açık görev yok.')}</p>}
          {open.map(card)}
          {!!closed.length && <><h2>{tr('Son 7 günde kapananlar')}</h2>{closed.map(card)}</>}
          <p className="meta">{tr('Bu ekran telefona bildirim göndermez; yeni görevi görmek için ekranı açmak gerekir. Acil durumda telefonla arayın.')}</p>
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
          <span className="meta">{[KINDS().find(([k]) => k === task.kind)![1], task.dueAt && formatDateTime(task.dueAt)].filter(Boolean).join(' · ')}</span>
          <span>{task.statusText}</span></span>
        {task.late && <span className="tag">{tr('Gecikti')}</span>}
        <Icon name="next" size={18} />
      </summary>
      <div className="task-body">
        {task.plannedUnits !== undefined && <p>{tr('Yazılan miktar:')}{' '}<strong>{formatUnits(task.plannedUnits)}</strong> <span className="meta">{tr('({0} yazdı, uygulama hesaplamadı)', task.createdBy)}</span></p>}
        {task.note && <p>{task.note}</p>}
        <ul className="stages">
          {task.stages.map((s) => (
            <li key={s.code} className={s.state}><span aria-hidden="true" className="mark">{STATES()[s.state][0]}</span>
              <span><strong>{s.name}</strong> <span className="hidden-text">{STATES()[s.state][1]}.</span> <span className="meta">{s.text}</span></span></li>
          ))}
        </ul>
        {!!task.candidates.length && has('link') && (
          <section className="banner" aria-label={tr('Yakındaki doz kayıtları')}>
            <strong>{tr('Yakın saatte doz kaydı var. Bildirilen dozla aynı mı?')}</strong>
            {task.candidates.map((c) => (
              <p key={c.eventId}>{formatDateTime(c.at)}, {formatUnits(c.units)}, {c.source}{c.device ? '' : tr(' (elle girilmiş)')}<br />
                {button(tr('Aynı doz, eşleştir'), { action: 'link', eventId: c.eventId })}</p>
            ))}
          </section>
        )}
        {error && <p role="alert" className="banner">{error}</p>}
        <div className="buttons">
          {has('take') && button(task.status === 'taken' ? tr('Görevi devral') : tr('Ben ilgileniyorum'), { action: 'take', ...(task.status === 'taken' && { replace: true }) }, true)}
          {has('report') && <button className={has('take') ? undefined : 'primary'} disabled={busy} onClick={() => ask('report')}>{task.closed || task.status === 'review' ? tr('Bildirimi düzelt') : tr('Sonucu bildir')}</button>}
          {has('record') && button(task.candidates.length ? tr('Ayrı doz, günlüğe ekle') : tr('Dozu günlüğe ekle'), { action: 'record', ...(task.candidates.length && { separate: true }) })}
          {has('unlink') && button(tr('Eşleştirmeyi kaldır'), { action: 'unlink' })}
          {has('release') && button(tr('Görevi bırak'), { action: 'release' })}
          {has('cancel') && <button disabled={busy} onClick={() => ask('cancel')}>{tr('Görevi iptal et')}</button>}
        </div>
        <p className="meta">{tr('Görebilenler: {0}', task.audience.join(', '))}</p>
        <details className="history"><summary><Icon name="next" size={18} />{tr('Geçmiş')}</summary>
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
    if (Number.isNaN(plannedUnits)) return setError(tr('Miktarı sayı olarak yazın, örneğin 2,5. Bilmiyorsanız boş bırakın.'));
    const input: TaskInput = { kind, title, note: note.trim() || undefined, plannedUnits, audience, dueAt: time ? `${date}T${time}:00+03:00` : undefined };
    run(createTask(id, input), () => onDone(tr('Görev eklendi.')));
  };
  return (
    <Sheet title={tr('Görev ekle')} onClose={onClose}>
      {!personal && <p className="banner">{tr('Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.')}</p>}
      <form onSubmit={submit}>
        <div className="segments" role="group" aria-label={tr('Görev türü')}>
          {KINDS().filter(([key]) => key !== 'longInsulin').map(([key, label]) => (
            <button key={key} type="button" aria-pressed={key === 'insulin' ? isInsulin(kind) : kind === key} onClick={() => setKind(key)}>{label}</button>
          ))}
        </div>
        {isInsulin(kind) && <div className="segments" role="group" aria-label={tr('İnsülin türü')}>
          {INSULIN_TASKS().map(([key, label]) => <button key={key} type="button" aria-pressed={kind === key} onClick={() => setKind(key)}>{label}</button>)}
        </div>}
        <label>{tr('Ne yapılacak?')}<input value={title} required maxLength={80} placeholder={tr('Öğle dozu')} onChange={(e) => setTitle(e.target.value)} /></label>
        {isInsulin(kind) && <label>{tr('Miktar (ünite)')}<input value={units} inputMode="decimal" autoComplete="off" aria-describedby="task-units" onChange={(e) => setUnits(e.target.value)} />
          <span id="task-units" className="meta">{tr('Yazdığınız miktar aynen gösterilir; uygulama hesaplamaz. Bilmiyorsanız boş bırakın.')}</span></label>}
        <div className="when">
          <label>{tr('Tarih')}<input type="date" value={date} required onChange={(e) => setDate(e.target.value)} /></label>
          <label>{tr('Saat (isteğe bağlı)')}<input type="time" value={time} onChange={(e) => setTime(e.target.value)} /></label>
        </div>
        <label>{tr('Not (isteğe bağlı)')}<textarea value={note} maxLength={300} rows={3} onChange={(e) => setNote(e.target.value)} /></label>
        <Dictate onText={(said) => setNote((old) => append(old, said, 300))} />
        <fieldset>
          <legend>{tr('Kim görecek?')}</legend>
          {view.people.map((p) => (
            <label key={p.id} className="tick"><input type="checkbox" checked={p.id === 'owner' || audience.includes(p.id)} disabled={p.id === 'owner'}
              onChange={(e) => setAudience(e.target.checked ? [...audience, p.id] : audience.filter((a) => a !== p.id))} />{p.name}</label>
          ))}
        </fieldset>
        <p className="meta">{tr('Görevi, notu ve yapılan işlemleri görecekler: {0}. Görevi siz de görürsünüz.', names)}</p>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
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
    if (!outcome) return setError(tr('Sonucu seçin.'));
    const given = outcome !== 'notDone';
    const amount = given && isInsulin(task.kind) && units.trim() ? parseNumber(units) : undefined;
    if (Number.isNaN(amount)) return setError(tr('Miktarı sayı olarak yazın, örneğin 2,5. Bilmiyorsanız boş bırakın.'));
    const input: ActionInput = { action: 'report', version: task.version, outcome, units: amount, givenAt: given ? `${date}T${time}:00+03:00` : undefined,
      note: note.trim() || undefined, reason: reason.trim() || undefined };
    const key = JSON.stringify(input);
    if (request.current?.key !== key) request.current = { key, id: newId() };
    run(actOnTask(task.id, request.current.id, input), () => onDone(tr('Bildirildi.')));
  };
  return (
    <Sheet title={correcting ? tr('Bildirimi düzelt') : tr('Sonucu bildir')} onClose={onClose}>
      <form onSubmit={submit}>
        <p><strong>{task.title}</strong>{task.plannedUnits !== undefined && tr(' · yazılan miktar {0} ünite', formatNumber(task.plannedUnits))}</p>
        <div className="segments" role="group" aria-label={tr('Sonuç')}>
          {OUTCOMES().map(([key, label]) => <button key={key} type="button" aria-pressed={outcome === key} onClick={() => setOutcome(key)}>{label}</button>)}
        </div>
        {outcome && outcome !== 'notDone' && (
          <>
            {isInsulin(task.kind) && <label>{tr('Gerçekte verilen miktar (ünite)')}<input value={units} inputMode="decimal" autoComplete="off" aria-describedby="given-units" onChange={(e) => setUnits(e.target.value)} />
              <span id="given-units" className="meta">{tr('Bilmiyorsanız boş bırakın; sıfır değil "bilinmiyor" sayılır.')}</span></label>}
            <div className="when">
              <label>{tr('Tarih')}<input type="date" value={date} required onChange={(e) => setDate(e.target.value)} /></label>
              <label>{tr('Saat')}<input type="time" value={time} required onChange={(e) => setTime(e.target.value)} /></label>
            </div>
          </>
        )}
        {correcting && <label>{tr('Neden düzeltiyorsunuz?')}<input value={reason} required maxLength={300} onChange={(e) => setReason(e.target.value)} /></label>}
        <label>{tr('Not (isteğe bağlı)')}<textarea value={note} maxLength={300} rows={3} onChange={(e) => setNote(e.target.value)} /></label>
        <Dictate onText={(said) => setNote((old) => append(old, said, 300))} />
        <p className="meta">{tr('Görecekler: {0}.', task.audience.join(', '))}{isInsulin(task.kind) && tr(' Bildirim insülin toplamını değiştirmez; toplama yalnız cihaz kaydı veya günlüğe eklenen doz girer.')}{correcting && tr(' İlk bildirim geçmişte kalır.')}</p>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Bildir')}</button>
      </form>
    </Sheet>
  );
}

function Cancel({ task, onClose, onDone }: { task: Task; onClose: () => void; onDone: (notice: string) => void }) {
  const [request] = useState(newId);
  const [reason, setReason] = useState('');
  const { busy, error, run } = useRun();
  return (
    <Sheet title={tr('Görevi iptal et')} onClose={onClose}>
      <form onSubmit={(e) => { e.preventDefault(); run(actOnTask(task.id, request, { action: 'cancel', version: task.version, reason: reason.trim() || undefined }), () => onDone(tr('Görev iptal edildi.'))); }}>
        <p>{task.title}. {task.status === 'taken' && tr('{0}; iptal ettiğinizi ayrıca haber verin.', task.statusText)}{' '}{tr('Uygulanmış olabilirse sonucu yine de bildirilebilir.')}</p>
        <label>{tr('Neden (isteğe bağlı)')}<input value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} /></label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('İptal et')}</button>
      </form>
    </Sheet>
  );
}
