import { useState } from 'react';
import { Sheet } from '../careParts';
import { formatDateTime } from '../format';
import { tr } from '../i18n';
import { appeal, fetchBlocks, fetchMyData, fetchRemoved, leave, signOut, unblock, type Me } from './api';
import { Failed, useLoad } from './parts';
import { Privacy } from './Privacy';
import { Rules } from './Rules';

export function Account({ me, contact, sample, onSignedOut }: { me: Me; contact: string; sample: boolean; onSignedOut: () => void }) {
  const removed = useLoad(fetchRemoved, 'removed', onSignedOut);
  const blocks = useLoad(fetchBlocks, 'blocks', onSignedOut);
  const [leaving, setLeaving] = useState(false);
  const [password, setPassword] = useState('');
  const [appealing, setAppealing] = useState<string>();
  const [note, setNote] = useState('');
  const [problem, setProblem] = useState<string>();
  const fail = (e: Error) => setProblem(e.message);
  const download = () => fetchMyData().then((data) => {
    const link = document.createElement('a');
    link.href = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
    link.download = 'topluluk-verilerim.json';
    link.click();
    URL.revokeObjectURL(link.href);
  }, fail);
  return (
    <>
      {problem && !leaving && !appealing && <p role="alert" className="banner">{problem}</p>}
      <section className="panel meeting" aria-label={tr('Hesap')}>
        <h2>{me.name}</h2>
        <p className="meta">{me.moderator ? tr('Denetçi. İki yaş alanını da görürsünüz.') : me.space === 'youth' ? tr('15–17 yaş alanı. Yetişkinler sizi göremez ve size yazamaz.') : tr('Yetişkin alanı.')}</p>
        <div className="buttons">
          <button onClick={() => signOut().then(onSignedOut, fail)}>{tr('Çıkış yap')}</button>
          <button onClick={download}>{tr('Verilerimi indir')}</button>
          <button onClick={() => { setProblem(undefined); setLeaving(true); }}>{tr('Hesabımı sil')}</button>
        </div>
      </section>
      <Failed error={removed.error ?? blocks.error} retry={() => { removed.reload(); blocks.reload(); }} />
      {!!removed.data?.length && (
        <section className="panel meeting" aria-label={tr('Kaldırılan yazılarınız')}>
          <h2>{tr('Kaldırılan yazılarınız')}</h2>
          <ul className="posts">{removed.data.map((r) => (
            <li key={r.id} className="post"><p className="written">{r.text}</p><p>{tr('Neden: {0}', r.reason)}</p><p className="meta">{formatDateTime(r.at)}</p>
              {r.appealed ? <p className="meta">{tr('İtirazınız alındı. Kararı bir kişi verir.')}</p> : <button onClick={() => { setProblem(undefined); setNote(''); setAppealing(r.id); }}>{tr('İtiraz et')}</button>}</li>
          ))}</ul>
        </section>
      )}
      <section className="panel meeting" aria-label={tr('Engellediğiniz üyeler')}>
        <h2>{tr('Engellediğiniz üyeler')}</h2>
        {!blocks.data?.length ? <p className="meta">{tr('Kimseyi engellemediniz.')}</p>
          : <ul className="care-rows">{blocks.data.map((b) => <li key={b.id} className="care-row"><strong>{b.name}</strong><button onClick={() => unblock(b.id).then(blocks.reload, fail)}>{tr('Engeli kaldır')}</button></li>)}</ul>}
      </section>
      <section className="panel meeting" aria-label={tr('Kurallar')}><h2>{tr('Kurallar')}</h2><Rules /><details><summary>{tr('Aydınlatma metni')}</summary><Privacy contact={contact} /></details><Contact contact={contact} /></section>
      {appealing && (
        <Sheet title={tr('Karara itiraz et')} onClose={() => setAppealing(undefined)}>
          <form onSubmit={(e) => { e.preventDefault(); appeal(appealing, note).then(() => { setAppealing(undefined); removed.reload(); }, fail); }}>
            <label>{tr('Neden yanlış olduğunu düşünüyorsunuz?')}<textarea value={note} required rows={4} maxLength={500} onChange={(e) => setNote(e.target.value)} /></label>
            {problem && <p role="alert" className="banner">{problem}</p>}
            <button type="submit" className="primary">{tr('Gönder')}</button>
          </form>
        </Sheet>
      )}
      {leaving && (
        <Sheet title={tr('Hesabı sil')} onClose={() => setLeaving(false)}>
          <form onSubmit={(e) => { e.preventDefault(); leave(password).then(onSignedOut, fail); }}>
            <p>{tr('Hesabınız, sorularınız, cevaplarınız ve iletileriniz hemen ve kalıcı olarak silinir. Başkalarının sorunuza yazdığı cevaplar kalır. Bildirilmiş bir yazınızın kopyası karara ve sonraki 90 güne kadar denetçilerde kalır.')}</p>
            {!sample && <label>{tr('Şifre')}<input type="password" value={password} required autoComplete="current-password" onChange={(e) => setPassword(e.target.value)} /></label>}
            {problem && <p role="alert" className="banner">{problem}</p>}
            <button type="submit" className="primary">{tr('Kalıcı olarak sil')}</button>
            <button type="button" onClick={() => setLeaving(false)}>{tr('Vazgeç')}</button>
          </form>
        </Sheet>
      )}
    </>
  );
}

export const Contact = ({ contact }: { contact: string }) =>
  <p className="meta">{contact ? tr('İletişim: {0}', contact) : tr('İletişim adresi henüz belirlenmedi.')}</p>;
