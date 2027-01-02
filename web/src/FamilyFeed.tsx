import { useEffect, useRef, useState, type FormEvent } from 'react';
import { SignedOut } from './api';
import { Sheet, useRun } from './careParts';
import { diaryUrl } from './diary';
import { EntryForm, newId } from './EntryForm';
import { deleteMessage, doseLike, fetchChoice, fetchFeed, MAX_MESSAGE, photoPath, saveChoice, writeMessage, type FeedChoice, type FeedItem, type FeedView } from './feedApi';
import { addDays, formatDay, formatTime } from './format';
import { tr } from './i18n';
import { Icon, type IconName } from './Icon';
import { useMay } from './me';
import { newest } from './newest';
import { useAutoRefresh } from './useAutoRefresh';

const REFRESH_MS = 20_000;
const ICONS: Record<FeedItem['kind'], IconName> = { glucose: 'sensor', fingerstick: 'fingerstick', meal: 'meal', insulin: 'insulin', task: 'note', attention: 'phone', message: 'note' };
const HIDDEN = () => ({ glucose: tr('şeker değerleri'), insulin: tr('insülin kayıtları'), meals: tr('öğünler'), tasks: tr('bakım görevleri') });

/** Ölçüm, öğün, doz, görev ve mesajlar tek akışta. Kayıtlar günlükten okunur; mesaj kayıt oluşturmaz. */
export function FamilyFeed({ personal, onSignedOut }: { personal: boolean; onSignedOut: () => void }) {
  const may = useMay();
  const [day, setDay] = useState<string>();
  const [result, setResult] = useState<{ day?: string; view?: FeedView; failed?: boolean }>();
  const [replying, setReplying] = useState<FeedItem>();
  const [form, setForm] = useState(false);
  const [choosing, setChoosing] = useState(false);
  const [photo, setPhoto] = useState<string>();
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const load = useRef((): Promise<void> => Promise.resolve());
  const end = useRef<HTMLDivElement>(null);
  const atEnd = useRef(true);

  useEffect(() => {
    const abort = new AbortController();
    const start = newest();
    load.current = () => {
      const fresh = start();
      return fetchFeed(day, abort.signal).then(
        (view) => { if (!abort.signal.aborted && fresh()) setResult({ day, view }); },
        (e) => {
          if (abort.signal.aborted || !fresh()) return;
          if (e instanceof SignedOut) signedOut.current();
          // Eski liste güncel sanılmasın diye hata onunla birlikte gösterilir.
          else setResult((old) => ({ day, view: old?.day === day ? old?.view : undefined, failed: true }));
        },
      );
    };
    atEnd.current = true;
    load.current();
    const timer = personal && !day ? setInterval(() => { if (document.visibilityState !== 'hidden') load.current(); }, REFRESH_MS) : undefined;
    return () => { abort.abort(); clearInterval(timer); };
  }, [day, personal]);
  useAutoRefresh(personal, form || choosing, () => load.current(), onSignedOut);

  const current = result && result.day === day ? result : undefined;
  const view = current?.view;
  const count = view?.items.length;
  // Yeni satır, kişi zaten sondaysa görünür kalır; eskileri okuyanın yeri değişmez.
  useEffect(() => { if (count && atEnd.current) end.current?.scrollIntoView?.({ block: 'end' }); }, [count]);
  useEffect(() => {
    const scrolled = () => { atEnd.current = window.innerHeight + window.scrollY > document.documentElement.scrollHeight - 160; };
    window.addEventListener('scroll', scrolled, { passive: true });
    return () => window.removeEventListener('scroll', scrolled);
  }, []);

  const go = (next: string) => { setReplying(undefined); setDay(next === view?.today ? undefined : next); };
  return (
    <main className="feed">
      <div className="top">
        <h1>{tr('Aile akışı')}</h1>
        <button onClick={() => setChoosing(true)}>{tr('Bildirimler')}</button>
      </div>
      {!current && <p role="status">{tr('Yükleniyor…')}</p>}
      {current?.failed && (
        <div role="alert" className="banner">
          {tr('Akış alınamadı. Görünenler eski olabilir; yeni kayıt olmadığı anlamına gelmez.')}{' '}<button onClick={() => load.current()}>{tr('Yeniden dene')}</button>
        </div>
      )}
      {view && (
        <>
          <nav className="days" aria-label={tr('Gün')}>
            {may('history') && <button className="square" aria-label={tr('Önceki gün')} onClick={() => go(addDays(view.day, -1))}><Icon name="back" /></button>}
            <h2>{view.day === view.today && tr('Bugün ')}<span>{formatDay(view.day)}</span></h2>
            {may('history') && <button className="square" aria-label={tr('Sonraki gün')} disabled={view.day === view.today} onClick={() => go(addDays(view.day, 1))}><Icon name="next" /></button>}
          </nav>
          {view.day === view.today && view.live && <Live live={view.live} />}
          <p className="meta">{tr('Akışı görenler: {0}. Herkes yalnız kendisiyle paylaşılan türleri görür.', view.readers.join(', '))}</p>
          {view.hidden && <p className="meta">{tr('Sizinle paylaşılmayanlar:')}{' '}{view.hidden.map((h) => HIDDEN()[h]).join(', ')}.</p>}
          {!view.items.length && <p className="panel meta">{tr('Bu gün için akışta bir şey yok. Kayıt olmaması, insülin verilmediği veya öğün yenmediği anlamına gelmez.')}</p>}
          <ol className="feed-items">
            {view.items.map((item) => <Row key={item.id} item={item} onReply={() => setReplying(item)} onPhoto={setPhoto} onDeleted={() => load.current()}
              onRecord={may('write', 'insulin') ? () => setForm(true) : undefined} />)}
          </ol>
          <div ref={end} />
          <Composer view={view} replying={replying} onCancelReply={() => setReplying(undefined)} onSent={() => { setReplying(undefined); atEnd.current = true; if (day) setDay(undefined); else load.current(); }}
            onRecord={may('write') ? () => setForm(true) : undefined} />
        </>
      )}
      {form && view && (
        <EntryForm personal={personal} day={view.today} today={view.today} now={view.now} onClose={() => setForm(false)}
          onSaved={() => { setForm(false); load.current(); }} onDeleted={() => setForm(false)} />
      )}
      {choosing && <Choices onClose={() => setChoosing(false)} />}
      {photo && <Sheet title={tr('Öğün fotoğrafı')} onClose={() => setPhoto(undefined)}><img className="feed-photo" src={photo} alt={tr('Öğün fotoğrafı')} /></Sheet>}
    </main>
  );
}

/** Eski ölçüm büyük yazılmaz. */
function Live({ live }: { live: NonNullable<FeedView['live']> }) {
  return (
    <section className="panel feed-live" aria-label={tr('Son şeker')}>
      {live.stale
        ? <><strong>{tr('Güncel değil')}</strong><span className="meta">{tr('Son ölçüm {0} mg/dL, saat {1}', live.mgDl, formatTime(live.at))}</span></>
        : <><span className="big">{live.mgDl} <small>mg/dL</small></span><span className="meta">{tr('Sensör')} · {formatTime(live.at)}</span></>}
    </section>
  );
}

function Row({ item, onReply, onPhoto, onDeleted, onRecord }: { item: FeedItem; onReply: () => void; onPhoto: (url: string) => void; onDeleted: () => void; onRecord?: () => void }) {
  const [asking, setAsking] = useState(false);
  const { busy, error, run } = useRun();
  const message = item.kind === 'message';
  const urls = item.entry ? (item.photos ?? []).map((photo) => diaryUrl(photoPath(item.entry!, photo))) : [];
  return (
    <li className={`feed-item ${item.kind}${item.mine ? ' mine' : ''}${item.tone ? ` ${item.tone}` : ''}`}>
      {!message && <span className={`kind ${item.kind}`}><Icon name={ICONS[item.kind]} size={19} /></span>}
      <div className="feed-body">
        {item.reply && <p className="quote meta">{tr('Yanıt:')}{' '}{item.reply.title}{item.reply.at && ` · ${formatTime(item.reply.at)}`}</p>}
        {message && !item.mine && <strong className="meta">{item.by}</strong>}
        <p className={message ? 'text' : 'name'}>{item.title}</p>
        {item.detail && <p className="meta">{item.detail}</p>}
        {item.tone === 'low' && <p className="tag">{tr('Düşük')}</p>}
        {item.tone === 'high' && <p className="tag">{tr('Yüksek')}</p>}
        {item.values && item.values.length > 2 && <Spark values={item.values} />}
        {item.note && <p className="note">{item.note}</p>}
        {urls.length > 0 && (
          <div className="feed-photos">
            {urls.map((url, i) => <button key={url} type="button" aria-label={tr('{0}. fotoğrafı büyüt', i + 1)} onClick={() => onPhoto(url)}><img src={url} alt="" loading="lazy" /></button>)}
          </div>
        )}
        {item.doseLike && (
          <p className="note">{tr('Bu bir mesajdır, doz kaydı değildir; toplama ve doz hesabına girmez.')}{onRecord && <>{' '}<button type="button" onClick={onRecord}>{tr('Kayıt ekle')}</button></>}</p>
        )}
        <div className="feed-foot">
          <span className="meta">{formatTime(item.at)}{!message && item.by && item.kind !== 'task' && item.kind !== 'attention' && ` · ${tr('{0} ekledi', item.by)}`}</span>
          <button type="button" className="link" aria-label={tr('Yanıtla: {0}', item.title)} onClick={onReply}>{tr('Yanıtla')}</button>
          {item.deletable && !asking && <button type="button" className="link" onClick={() => setAsking(true)}>{tr('Mesajı sil')}</button>}
          {asking && <><button type="button" disabled={busy} onClick={() => run(deleteMessage(item.id.slice('message:'.length)), onDeleted)}>{tr('Kalıcı olarak sil')}</button> <button type="button" disabled={busy} onClick={() => setAsking(false)}>{tr('Kalsın')}</button></>}
        </div>
        {error && <p role="alert" className="banner">{error}</p>}
      </div>
    </li>
  );
}

/** Saatin gidişi; sayılar başlıkta ve ayrıntıda yazar. */
function Spark({ values }: { values: number[] }) {
  const min = Math.min(...values, 70), max = Math.max(...values, 180);
  const point = (v: number, i: number) => `${(i / (values.length - 1)) * 120},${30 - ((v - min) / (max - min)) * 28}`;
  return <svg className="spark" viewBox="-2 0 124 32" aria-hidden="true"><polyline points={values.map(point).join(' ')} /></svg>;
}

function Composer({ view, replying, onCancelReply, onSent, onRecord }: { view: FeedView; replying?: FeedItem; onCancelReply: () => void; onSent: () => void; onRecord?: () => void }) {
  const [text, setText] = useState('');
  // Kimlik ve metin aynı kaldıkça yinelenen gönderim ikinci mesaj oluşturmaz.
  const sent = useRef<{ id: string; text: string }>(undefined);
  const field = useRef<HTMLTextAreaElement>(null);
  const { busy, error, run } = useRun();
  const [done, setDone] = useState(0);
  useEffect(() => { if (replying) field.current?.focus(); }, [replying]);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const value = text.trim();
    if (!value) return;
    const key = `${replying?.id ?? ''}\n${value}`;
    if (sent.current?.text !== key) sent.current = { id: newId(), text: key };
    run(writeMessage(sent.current.id, value, replying && { id: replying.id, day: view.day }), () => {
      sent.current = undefined;
      setText('');
      setDone((n) => n + 1);
      onSent();
    });
  };
  return (
    <form key={done} className="composer" onSubmit={submit}>
      {replying && <p className="quote">{tr('Yanıt:')}{' '}{replying.title} <button type="button" onClick={onCancelReply}>{tr('Vazgeç')}</button></p>}
      <label className="hidden-text" htmlFor="feed-text">{tr('Mesaj')}</label>
      <textarea id="feed-text" ref={field} rows={2} maxLength={MAX_MESSAGE} value={text} placeholder={tr('Mesaj yazın')} aria-describedby="feed-hint" onChange={(e) => setText(e.target.value)} />
      {doseLike(text) && <p role="status" className="banner">{tr('Mesaj doz kaydı oluşturmaz. Verilen insülini "Kayıt ekle" ile girin; yoksa toplamda ve doz hesabında görünmez.')}</p>}
      <p id="feed-hint" className="meta">{replying && replying.kind !== 'message' ? tr('Bu yanıtı yalnız yanıtladığınız kaydı görebilenler görür.') : tr('Mesajı akışı görenlerin hepsi okur. Acil durumda mesaj yazıp beklemeyin, arayın.')}</p>
      {error && <p role="alert" className="banner">{error}</p>}
      <div className="buttons">
        <button type="submit" className="primary" disabled={busy || !text.trim()}>{busy ? tr('Gönderiliyor…') : tr('Gönder')}</button>
        {onRecord && <button type="button" onClick={onRecord}>{tr('Kayıt ekle')}</button>}
      </div>
    </form>
  );
}

function Choices({ onClose }: { onClose: () => void }) {
  const [choice, setChoice] = useState<FeedChoice>();
  const { busy, error, setError, run } = useRun();
  useEffect(() => { fetchChoice().then(setChoice, (e: Error) => setError(e.message)); }, []);
  const row = (key: keyof FeedChoice, label: string, about: string) => choice && (
    <label className="tick"><input type="checkbox" checked={choice[key]} onChange={(e) => setChoice({ ...choice, [key]: e.target.checked })} /><span>{label}<br /><span className="meta">{about}</span></span></label>
  );
  return (
    <Sheet title={tr('Akış bildirimleri')} onClose={onClose}>
      <p className="meta">{tr('Bildirimler telefondaki uygulamaya gelir; bu seçim yalnız sizin içindir. Düşük şeker uyarıları buradan değil, kendi ayarından yönetilir ve bundan etkilenmez.')}</p>
      {error && <p role="alert" className="banner">{error}</p>}
      {row('messages', tr('Mesajlar ve yanıtlar'), tr('Bildirimde mesajın metni yazmaz.'))}
      {row('records', tr('Elle eklenen kayıtlar'), tr('Öğün, doz ve parmak ucu ölçümü. Pompadan kendiliğinden gelen doz bildirilmez.'))}
      {row('tasks', tr('Bakım görevleri'), tr('Görev eklendiğinde, üstlenildiğinde veya bildirildiğinde.'))}
      {choice && <button className="primary" disabled={busy} onClick={() => run(saveChoice(choice), onClose)}>{tr('Kaydet')}</button>}
    </Sheet>
  );
}
