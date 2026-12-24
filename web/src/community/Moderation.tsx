import { useState } from 'react';
import { formatDateTime } from '../format';
import { tr } from '../i18n';
import { decide, fetchQueue, setDuty, type Item } from './api';
import { Decide, Failed, reasons, useLoad } from './parts';

/** Nöbet, bu ekran veya topluluğun başka bir ekranı açık kaldıkça sürer. */
const REFRESH_MS = 20_000;

export function Moderation({ onSignedOut }: { onSignedOut: () => void }) {
  const { data, error, reload } = useLoad(fetchQueue, 'queue', onSignedOut, REFRESH_MS);
  const [deciding, setDeciding] = useState<Item>();
  const [problem, setProblem] = useState<string>();
  const run = (action: Promise<unknown>) => { setProblem(undefined); action.then(reload, (e: Error) => setProblem(e.message)); };
  const why = (code: string) => code === 'urgent' ? tr('Acil belirti (kendiliğinden)') : code === 'appeal' ? tr('Yazarın itirazı') : reasons().find(([key]) => key === code)?.[1];
  const states = { visible: tr('Yazı görünüyor'), hidden: tr('Yazı gizli, karar bekliyor'), removed: tr('Yazı kaldırılmış'), deleted: tr('Yazarı silmiş') };
  return (
    <>
      <Failed error={error} retry={reload} />
      {problem && <p role="alert" className="banner">{problem}</p>}
      {!data && !error && <p role="status">{tr('Yükleniyor…')}</p>}
      {data && (
        <>
          <section className="panel meeting" aria-label={tr('Nöbet')}>
            <h2>{data.onDuty ? tr('Nöbettesiniz, sohbet açık') : tr('Nöbette değilsiniz')}</h2>
            <p className="meta">{tr('Sohbet yalnız bir denetçi nöbetteyken yazmaya açılır. Topluluk ekranı kapanırsa nöbet 3 dakika sonra biter.')}</p>
            <button className={data.onDuty ? undefined : 'primary'} onClick={() => run(setDuty(!data.onDuty))}>{data.onDuty ? tr('Nöbeti bitir') : tr('Nöbete başla')}</button>
          </section>
          <h2>{tr('Karar bekleyenler ({0})', data.items.length)}</h2>
          {!data.items.length && <p className="panel">{tr('Karar bekleyen bildirim yok.')}</p>}
          {data.items.map((item) => (
            <article key={item.postId ?? item.memberId} className={item.urgent ? 'panel meeting urgent-item' : 'panel meeting'}>
              <div className="panel-top"><h3>{item.memberName ?? tr('Ayrılan üye')}</h3><span className="meta">{item.space === 'youth' ? tr('15–17 yaş') : tr('Yetişkin')}</span></div>
              {item.text && <p className="written">{item.text}</p>}
              <p className="meta">{item.state ? states[item.state] : tr('Yazıya bağlı değil, toplantıdaki davranış olabilir')}</p>
              <ul className="notes">{item.reports.map((r, i) => <li key={i}><strong>{why(r.reason)}</strong> <span className="meta">{formatDateTime(r.at)}</span>{r.note && <span className="written">{r.note}</span>}</li>)}</ul>
              <div className="buttons">
                <button onClick={() => run(decide({ postId: item.postId, memberId: item.memberId, remove: false, suspendDays: 0 }))}>{item.postId && item.state !== 'deleted' ? tr('Yazı kalsın') : tr('İncelendi')}</button>
                <button onClick={() => setDeciding(item)}>{item.postId && item.state !== 'deleted' ? tr('Kaldır…') : tr('Askıya al…')}</button>
              </div>
            </article>
          ))}
          <details className="panel history"><summary>{tr('Son kararlar')}</summary>
            <ul>{data.log.map((l, i) => <li key={i}><span className="meta">{formatDateTime(l.at)} · {l.moderator}</span><br />{l.text}{l.reason && <span className="written">{tr('Neden: {0}', l.reason)}</span>}</li>)}</ul>
          </details>
        </>
      )}
      {deciding && <Decide title={deciding.memberName ?? tr('Ayrılan üye')} suspendOnly={!deciding.postId || deciding.state === 'deleted'}
        act={(suspendDays, reason) => decide({ postId: deciding.postId, memberId: deciding.memberId, remove: !!deciding.postId, suspendDays, reason })}
        onClose={() => setDeciding(undefined)} onDone={() => { setDeciding(undefined); reload(); }} />}
    </>
  );
}
