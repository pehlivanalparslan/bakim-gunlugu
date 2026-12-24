import { useEffect, useRef, useState } from 'react';
import { tr } from '../i18n';
import { append, Dictate } from '../VoiceSheet';
import { fetchChat, say, type Me, type Space } from './api';
import { Failed, post, PostBody, useLoad, useWriter } from './parts';

const REFRESH_MS = 2000;

/** Canlı sohbet: iki saniyede bir yenilenir. Yazmak için nöbette denetçi gerekir. */
export function Chat({ me, space, onSignedOut }: { me: Me; space: Space; onSignedOut: () => void }) {
  const { data, error, reload } = useLoad(() => fetchChat(space), space, onSignedOut, REFRESH_MS);
  const [body, setBody] = useState('');
  const writer = useWriter((id, notUrgent) => say(space, id, post(body, notUrgent)), () => { setBody(''); reload(); });
  const list = useRef<HTMLUListElement>(null);
  const atEnd = useRef(true);
  const last = data?.messages.at(-1)?.id;
  // Eski iletileri okuyan kişi, yeni ileti gelince aşağı atılmaz.
  useEffect(() => { if (atEnd.current && list.current) list.current.scrollTop = list.current.scrollHeight; }, [last]);
  return (
    <>
      <Failed error={error} retry={reload} />
      {!data && !error && <p role="status">{tr('Yükleniyor…')}</p>}
      {data && (
        <>
          <p role="status" className={data.open ? 'meta context' : 'banner'}>{data.open ? tr('Sohbet açık, bir denetçi burada.') : tr('Sohbet şu an yazmaya kapalı. Bir denetçi nöbete başlayınca açılır.')}</p>
          <ul className="panel posts chat" ref={list} role="log" tabIndex={0} aria-label={tr('Sohbet')} onScroll={(e) => { const l = e.currentTarget; atEnd.current = l.scrollHeight - l.scrollTop - l.clientHeight < 60; }}>
            {data.messages.map((m) => <li key={m.id} className={m.mine ? 'mine' : undefined}><PostBody item={m} removable={me.moderator} onChanged={reload} /></li>)}
            {!data.messages.length && <li className="meta">{tr('Henüz ileti yok.')}</li>}
          </ul>
          {data.open && !me.suspendedUntil && (
            <form className="panel" onSubmit={writer.onSubmit}>
              <label>{tr('İletiniz')}<input value={body} required maxLength={500} autoComplete="off" onChange={(e) => setBody(e.target.value)} /></label>
        <Dictate onText={(said) => setBody((old) => append(old, said, 500))} />
              {writer.alerts}
              {!writer.urgent && <button type="submit" className="primary" disabled={writer.busy}>{tr('Gönder')}</button>}
            </form>
          )}
          <p className="meta context">{tr('İletiler 30 gün sonra silinir.')}</p>
        </>
      )}
    </>
  );
}
