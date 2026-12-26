import { useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Sheet } from '../careParts';
import { newId } from '../EntryForm';
import { formatDateTime } from '../format';
import { tr } from '../i18n';
import { block, decide, Problem, removePost, reportPost, type Author, type NewPost, type Post, type Reason } from './api';

/** Veriyi alır, istenirse düzenli yeniler. Oturum kapandıysa onSignedOut çağrılır. */
export function useLoad<T>(fetcher: () => Promise<T>, key: string, onSignedOut: () => void, every?: number) {
  const [result, setResult] = useState<{ key: string; data?: T; error?: string }>();
  const latest = useRef({ fetcher, onSignedOut });
  latest.current = { fetcher, onSignedOut };
  const load = useRef(() => Promise.resolve());
  useEffect(() => {
    let alive = true;
    load.current = () => latest.current.fetcher().then(
      (data) => { if (alive) setResult({ key, data }); },
      (e: Problem) => {
        if (!alive) return;
        if (e.code === 'signed-out') latest.current.onSignedOut();
        else setResult((old) => ({ key, data: old?.key === key ? old.data : undefined, error: e.message }));
      });
    let timer: ReturnType<typeof setTimeout> | undefined;
    // Yavaş yanıtta istekler üst üste binmesin diye sonraki istek öncekinin bitmesini bekler.
    const next = () => { timer = setTimeout(async () => { if (document.visibilityState !== 'hidden') await load.current(); if (alive) next(); }, every); };
    load.current();
    if (every) next();
    return () => { alive = false; clearTimeout(timer); };
  }, [key, every]);
  // Başka alanın verisi yeni başlık altında görünmesin.
  const current = result?.key === key ? result : undefined;
  return { data: current?.data, error: current?.error, reload: () => load.current() };
}

export const Failed = ({ error, retry }: { error?: string; retry: () => void }) =>
  error ? <div role="alert" className="banner">{error} <button onClick={retry}>{tr('Yeniden dene')}</button></div> : null;

/** Her sayfada durur. Adımlar günlükteki acil durum kartıyla aynıdır. */
export function EmergencySteps() {
  return (
    <>
      <ul>
        <li>{tr("Bayılma veya kasılma: ağzına hiçbir şey vermeyin, yan yatırın ve 112'yi arayın.")}</li>
        <li>{tr("2 saatten uzun süren kusma, sıvı içememe, hızlı ve derin soluma, şiddetli karın ağrısı, uyku hâli, şekerin 70'in üzerinde tutulamaması: beklemeden acile gidin veya 112'yi arayın.")}</li>
        <li>{tr("Kendinize zarar vermeyi düşünüyorsanız: 112'yi arayın ve yanınızdaki birine şimdi söyleyin.")}</li>
      </ul>
      <a className="call" href="tel:112">{tr("112'yi ara")}</a>
    </>
  );
}

/** Yazma kutusunun ortak kısmı: hata, bekleme ve acil durum uyarısı. */
export function useWriter(send: (id: string, notUrgent: boolean) => Promise<unknown>, done: (id: string) => void) {
  const [id, setId] = useState(newId);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [urgent, setUrgent] = useState(false);
  const submit = (notUrgent: boolean) => {
    setBusy(true);
    setError(undefined);
    send(id, notUrgent).then(() => { setId(newId()); setUrgent(false); done(id); }, (e: Problem) => {
      if (e.code === 'urgent') setUrgent(true);
      else { setUrgent(false); setError(e.message); }
    }).finally(() => setBusy(false));
  };
  const alerts = (
    <>
      {urgent && (
        <section role="alert" className="advice emergency">
          <h3>{tr('Bu acil bir durum olabilir')}</h3>
          <p>{tr('Burada cevap beklemeyin; kimse zamanında görmeyebilir. Yazınız henüz gönderilmedi.')}</p>
          <EmergencySteps />
          <button type="button" disabled={busy} onClick={() => submit(true)}>{tr('Acil değil, yazıyı gönder')}</button>
          <button type="button" onClick={() => setUrgent(false)}>{tr('Yazıya dön')}</button>
        </section>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
    </>
  );
  return { busy, urgent, alerts, onSubmit: (e: FormEvent) => { e.preventDefault(); submit(false); } };
}

export const post = (body: string, notUrgent: boolean, more?: Partial<NewPost>): NewPost => ({ ...more, body, notUrgent });

export const Who = ({ author }: { author?: Author }) => (
  <span><strong>{author ? author.name : tr('Ayrılan üye')}</strong>{author?.moderator && <span className="tag">{tr('Denetçi')}</span>}</span>
);

/** Kişilerin yazdığı metin düz yazı olarak gösterilir; hiçbir biçim veya bağlantı çalıştırılmaz. */
export function PostBody({ item, children, removable, onChanged }: { item: Post; children?: ReactNode; removable: boolean; onChanged: () => void }) {
  return (
    <article className="post">
      <p className="post-top"><Who author={item.author} /> <span className="meta">{formatDateTime(item.at)}</span></p>
      {children}
      {item.body && <p className="written">{item.body}</p>}
      {item.dose && <p className="tag note">{tr('İnsülin miktarı geçiyor. Başkasının dozu size uymaz; dozunuzu değiştirmeden ekibinize danışın.')}</p>}
      {item.urgent && <p className="tag note">{tr("Acil bir durumdan söz ediliyor. Şu an yaşıyorsanız cevap beklemeyin, 112'yi arayın.")}</p>}
      <PostActions item={item} removable={removable} onChanged={onChanged} />
    </article>
  );
}

type Asking = 'delete' | 'report' | 'block' | 'remove';

function PostActions({ item, removable, onChanged }: { item: Post; removable: boolean; onChanged: () => void }) {
  const [asking, setAsking] = useState<Asking>();
  const close = () => setAsking(undefined);
  const done = () => { close(); onChanged(); };
  return (
    <div className="post-actions">
      {item.mine && <button onClick={() => setAsking('delete')}>{tr('Sil')}</button>}
      {!item.mine && <button onClick={() => setAsking('report')}>{tr('Bildir')}</button>}
      {!item.mine && item.author && !item.author.moderator && !removable && <button onClick={() => setAsking('block')}>{tr('Engelle')}</button>}
      {removable && !item.mine && <button onClick={() => setAsking('remove')}>{tr('Kaldır')}</button>}
      {asking === 'delete' && <Confirm title={tr('Yazıyı sil')} text={tr('Yazınız kalıcı olarak silinir. Sorunuza gelen cevaplar kalır.')} button={tr('Sil')} act={() => removePost(item.id)} onClose={close} onDone={done} />}
      {asking === 'block' && <Confirm title={tr('{0} adlı üyeyi engelle', item.author!.name)} text={tr('Birbirinizin yazılarını görmez ve cevaplayamazsınız. Kendisine haber verilmez. Engeli Hesabım bölümünden kaldırabilirsiniz.')}
        button={tr('Engelle')} act={() => block(item.author!.id)} onClose={close} onDone={done} />}
      {asking === 'report' && <Report title={tr('Yazıyı bildir')} send={(id, reason, note) => reportPost(item.id, id, reason, note)} onClose={close} onDone={done} />}
      {asking === 'remove' && <Decide title={tr('Yazıyı kaldır')} act={(suspendDays, reason) => decide({ postId: item.id, remove: true, suspendDays, reason })} onClose={close} onDone={done} />}
    </div>
  );
}

export function Confirm({ title, text, button, act, onClose, onDone }: { title: string; text: string; button: string; act: () => Promise<unknown>; onClose: () => void; onDone: () => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  return (
    <Sheet title={title} onClose={onClose}>
      <p>{text}</p>
      {error && <p role="alert" className="banner">{error}</p>}
      <div className="buttons">
        <button className="primary" disabled={busy} onClick={() => { setBusy(true); act().then(onDone, (e: Error) => { setBusy(false); setError(e.message); }); }}>{button}</button>
        <button onClick={onClose}>{tr('Vazgeç')}</button>
      </div>
    </Sheet>
  );
}

export const reasons = (): [Reason, string][] => [
  ['danger', tr('Tehlikeli tavsiye veya kendine zarar')], ['child', tr('Bir çocuğun güvenliği')], ['abuse', tr('Hakaret veya taciz')], ['privacy', tr('Birinin özel bilgisi')],
  ['sale', tr('İlaç veya malzeme satışı')], ['spam', tr('Reklam veya konu dışı')], ['other', tr('Başka bir neden')],
];

export function Report({ title, send, onClose, onDone }: { title: string; send: (id: string, reason: Reason, note: string) => Promise<unknown>; onClose: () => void; onDone: () => void }) {
  const [id] = useState(newId);
  const [reason, setReason] = useState<Reason>();
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [sent, setSent] = useState(false);
  const group = useId();
  if (sent) {
    return (
      <Sheet title={tr('Bildiriminiz alındı')} onClose={onDone}>
        <p>{tr('Bir denetçi inceleyecek. Kimin bildirdiği kimseye gösterilmez. Biri şu an tehlikedeyse 112\'yi arayın.')}</p>
        <button className="primary" onClick={onDone}>{tr('Tamam')}</button>
      </Sheet>
    );
  }
  return (
    <Sheet title={title} onClose={onClose}>
      <form onSubmit={(e) => {
        e.preventDefault();
        if (!reason) return setError(tr('Bildirme nedenini seçin.'));
        setBusy(true);
        send(id, reason, note).then(() => setSent(true), (e: Error) => { setBusy(false); setError(e.message); });
      }}>
        <fieldset><legend>{tr('Sorun nedir?')}</legend>
          {reasons().map(([key, label]) => <label key={key} className="tick"><input type="radio" name={group} checked={reason === key} onChange={() => setReason(key)} />{label}</label>)}
        </fieldset>
        <label>{tr('Açıklama (isteğe bağlı)')}<textarea value={note} rows={3} maxLength={500} onChange={(e) => setNote(e.target.value)} /></label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Bildir')}</button>
      </form>
    </Sheet>
  );
}

/** Denetçinin gerekçeli kararı. Gerekçeyi yazar görür. */
export function Decide({ title, act, onClose, onDone, suspendOnly = false }: { title: string; act: (days: number, reason: string) => Promise<unknown>; onClose: () => void; onDone: () => void; suspendOnly?: boolean }) {
  const [days, setDays] = useState(suspendOnly ? 7 : 0);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  return (
    <Sheet title={title} onClose={onClose}>
      <form onSubmit={(e) => { e.preventDefault(); setBusy(true); act(days, reason).then(onDone, (e: Error) => { setBusy(false); setError(e.message); }); }}>
        <label>{tr('Neden')}<textarea value={reason} rows={3} maxLength={300} required aria-describedby="decide-reason" onChange={(e) => setReason(e.target.value)} />
          <span id="decide-reason" className="meta">{tr('Üye bu metni görür ve bir kez itiraz edebilir.')}</span></label>
        <label>{tr('Üyeyi askıya al')}
          <select value={days} onChange={(e) => setDays(Number(e.target.value))}>
            {!suspendOnly && <option value={0}>{tr('Hayır')}</option>}
            <option value={1}>{tr('1 gün')}</option><option value={7}>{tr('7 gün')}</option><option value={30}>{tr('30 gün')}</option><option value={3650}>{tr('Süresiz (10 yıl)')}</option>
          </select></label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{suspendOnly ? tr('Askıya al') : tr('Kaldır')}</button>
      </form>
    </Sheet>
  );
}

