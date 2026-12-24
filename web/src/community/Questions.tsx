import { useState } from 'react';
import { Sheet } from '../careParts';
import { formatDateTime } from '../format';
import { Icon } from '../Icon';
import { tr } from '../i18n';
import { append, Dictate } from '../VoiceSheet';
import { answer, ask, fetchQuestion, fetchQuestions, type Me, type Post, type Space } from './api';
import { Failed, post, PostBody, useLoad, useWriter } from './parts';

const topics = (): [string, string][] => [
  ['daily', tr('Günlük yaşam')], ['food', tr('Yemek')], ['sport', tr('Spor')], ['devices', tr('Sensör ve pompa')], ['school', tr('Okul ve iş')], ['travel', tr('Seyahat')], ['feelings', tr('Duygular')], ['other', tr('Diğer')],
];
const PAGE = 30;

export function Questions({ me, space, onSignedOut }: { me: Me; space: Space; onSignedOut: () => void }) {
  const [topic, setTopic] = useState('');
  const [open, setOpen] = useState<string>();
  const [asking, setAsking] = useState(false);
  const [older, setOlder] = useState<{ key: string; list: Post[]; end: boolean; error?: string }>();
  const key = `${space}/${topic}`;
  const { data, error, reload } = useLoad(() => fetchQuestions(space, topic), key, onSignedOut);
  const more = older?.key === key ? older : undefined;
  const list = [...(data ?? []), ...(more?.list ?? [])];
  const refresh = () => { setOlder(undefined); reload(); };

  if (open) return <Question id={open} me={me} onSignedOut={onSignedOut} onBack={() => { setOpen(undefined); refresh(); }} />;
  return (
    <>
      <div className="ask-row">
        <label>{tr('Konu')}
          <select value={topic} onChange={(e) => setTopic(e.target.value)}>
            <option value="">{tr('Bütün konular')}</option>
            {topics().map(([code, label]) => <option key={code} value={code}>{label}</option>)}
          </select></label>
        <button className="primary with-icon" disabled={!!me.suspendedUntil} onClick={() => setAsking(true)}><Icon name="plus" />{tr('Soru sor')}</button>
      </div>
      <Failed error={error} retry={reload} />
      {!data && !error && <p role="status">{tr('Yükleniyor…')}</p>}
      {data && !list.length && <p className="panel">{tr('Bu konuda henüz soru yok. İlk soruyu siz sorabilirsiniz.')}</p>}
      {!!list.length && (
        <ul className="list questions">
          {list.map((q) => (
            <li key={q.id}><button className="care-row" onClick={() => setOpen(q.id)}>
              <span><strong>{q.title ?? tr('Silinen soru')}</strong>
                <span className="meta">{[q.author?.name, topics().find(([code]) => code === q.topic)?.[1], formatDateTime(q.at)].filter(Boolean).join(' · ')}</span></span>
              <span className="end meta">{q.answers ? tr('{0} cevap', q.answers) : tr('Cevap yok')}</span>
            </button></li>
          ))}
        </ul>
      )}
      {more?.error && <p role="alert" className="banner">{more.error}</p>}
      {/* Sonsuz kaydırma bilerek yoktur. */}
      {data && data.length === PAGE && !more?.end && <button onClick={() => fetchQuestions(space, topic, list.at(-1)!.id).then(
        (next) => setOlder({ key, list: [...(more?.list ?? []), ...next], end: next.length < PAGE }),
        (e: Error) => setOlder({ key, list: more?.list ?? [], end: false, error: e.message }))}>{tr('Daha eski sorular')}</button>}
      {asking && <Ask space={space} onClose={() => setAsking(false)} onDone={(id) => { setAsking(false); setOpen(id); }} />}
    </>
  );
}

function Ask({ space, onClose, onDone }: { space: Space; onClose: () => void; onDone: (id: string) => void }) {
  const [topic, setTopic] = useState('');
  const [title, setTitle] = useState('');
  const [body, setBody] = useState('');
  const [sent, setSent] = useState('');
  const writer = useWriter((id, notUrgent) => { setSent(id); return ask(space, id, post(body, notUrgent, { topic, title })); }, () => onDone(sent));
  return (
    <Sheet title={tr('Soru sor')} onClose={onClose}>
      <form onSubmit={writer.onSubmit}>
        <p className="meta">{tr('Gerçek ad, okul, adres ve telefon yazmayın. Yazdığınız sağlık bilgisini topluluktaki herkes görür.')}</p>
        <label>{tr('Konu')}
          <select value={topic} required onChange={(e) => setTopic(e.target.value)}>
            <option value="" disabled>{tr('Seçin')}</option>
            {topics().map(([code, label]) => <option key={code} value={code}>{label}</option>)}
          </select></label>
        <label>{tr('Başlık')}<input value={title} required maxLength={120} onChange={(e) => setTitle(e.target.value)} /></label>
        <label>{tr('Sorunuz')}<textarea value={body} required rows={5} maxLength={2000} onChange={(e) => setBody(e.target.value)} /></label>
        <Dictate onText={(said) => setBody((old) => append(old, said, 2000))} />
        {writer.alerts}
        {!writer.urgent && <button type="submit" className="primary" disabled={writer.busy}>{tr('Yayımla')}</button>}
      </form>
    </Sheet>
  );
}

function Question({ id, me, onBack, onSignedOut }: { id: string; me: Me; onBack: () => void; onSignedOut: () => void }) {
  const { data, error, reload } = useLoad(() => fetchQuestion(id), id, onSignedOut);
  const [body, setBody] = useState('');
  const writer = useWriter((answerId, notUrgent) => answer(id, answerId, post(body, notUrgent)), () => { setBody(''); reload(); });
  return (
    <>
      <button className="with-icon back" onClick={onBack}><Icon name="back" />{tr('Sorulara dön')}</button>
      <Failed error={error} retry={reload} />
      {!data && !error && <p role="status">{tr('Yükleniyor…')}</p>}
      {data && (
        <>
          <section className="panel"><PostBody item={data.question} removable={me.moderator} onChanged={onBack}><h2>{data.question.title ?? tr('Silinen soru')}</h2></PostBody></section>
          <p className="meta context">{tr('Cevaplar üyelerin kendi deneyimidir, tıbbi tavsiye değildir.')}</p>
          {!!data.answers.length && <ul className="panel posts" aria-label={tr('Cevaplar')}>{data.answers.map((a) => <li key={a.id}><PostBody item={a} removable={me.moderator} onChanged={reload} /></li>)}</ul>}
          {data.question.author && !me.suspendedUntil && (
            <form className="panel" onSubmit={writer.onSubmit}>
              <label>{tr('Cevabınız')}<textarea value={body} required rows={3} maxLength={2000} onChange={(e) => setBody(e.target.value)} /></label>
        <Dictate onText={(said) => setBody((old) => append(old, said, 2000))} />
              {writer.alerts}
              {!writer.urgent && <button type="submit" className="primary" disabled={writer.busy}>{tr('Cevapla')}</button>}
            </form>
          )}
        </>
      )}
    </>
  );
}
