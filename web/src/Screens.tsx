import { useEffect, useRef, useState } from 'react';
import { SignedOut, signOut } from './api';
import { Sheet, useRun } from './careParts';
import { formatDateTime } from './format';
import { tr } from './i18n';
import { addScreen, fetchScreens, pairScreen, removeScreen, type PairedScreen, type ScreenCode } from './screenApi';

/** Paylaşım sekmesinde, yalnız günlük sahibine: televizyon ve gece ekranları. */
export function Screens({ onSignedOut }: { onSignedOut: () => void }) {
  const [list, setList] = useState<PairedScreen[]>();
  const [error, setError] = useState<string>();
  const [adding, setAdding] = useState<'code' | 'here'>();
  const [removing, setRemoving] = useState<string>();
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const fail = (e: Error) => { if (e instanceof SignedOut) signedOut.current(); else setError(e.message); };
  const load = () => { setError(undefined); fetchScreens().then(setList, fail); };
  useEffect(load, []);

  return (
    <section className="panel care-panel" aria-label={tr('Gece ve televizyon ekranı')}>
      <div className="panel-top"><h2>{tr('Gece ve televizyon ekranı')}</h2></div>
      <p className="meta">{tr('Ekran yalnız şekeri, yönünü, saatini ve son 3 saati gösterir. İnsülini, öğünleri ve başka kayıtları açamaz.')}</p>
      {error && <div role="alert" className="banner">{error} <button onClick={load}>{tr('Yenile')}</button></div>}
      {!!list?.length && (
        <ul className="care-rows">
          {list.map((s) => (
            <li key={s.id} className="care-row">
              <span><strong>{s.name}</strong><span className="meta">{s.paired ? tr('{0} zamanına kadar açık', formatDateTime(s.until)) : tr('Kod bekliyor')}</span></span>
              {removing === s.id
                ? <button onClick={() => removeScreen(s.id).then(() => { setRemoving(undefined); load(); }, fail)}>{tr('Evet, kaldır')}</button>
                : <button aria-label={tr('Kaldır: {0}', s.name)} onClick={() => setRemoving(s.id)}>{tr('Kaldır')}</button>}
            </li>
          ))}
        </ul>
      )}
      <div className="buttons">
        <button onClick={() => setAdding('code')}>{tr('Televizyon bağla')}</button>
        <button onClick={() => setAdding('here')}>{tr('Bu cihazda aç')}</button>
      </div>
      {adding && <AddScreen here={adding === 'here'} onClose={() => { setAdding(undefined); load(); }} onOpened={onSignedOut} />}
    </section>
  );
}

function AddScreen({ here, onClose, onOpened }: { here: boolean; onClose: () => void; onOpened: () => void }) {
  const [name, setName] = useState(here ? tr('Gece ekranı') : tr('Televizyon'));
  const [code, setCode] = useState<ScreenCode>();
  const { busy, error, run } = useRun();
  let made: ScreenCode;
  // Gece boyu açık kalan cihazda günlüğün tamamına giriş açık kalmasın diye oturum kapanır.
  const open = async () => { await pairScreen((await addScreen(name)).code); await signOut(); };

  if (code) {
    return (
      <Sheet title={tr('{0} için ekran kodu', name.trim())} onClose={onClose}>
        <p className="big code">{code.code}</p>
        <ol className="steps">
          <li>{tr('Televizyonun tarayıcısında bu günlüğün adresini açın.')}</li>
          <li>{tr('Giriş ekranında "Ekran kodum var"ı seçin ve kodu yazın.')}</li>
        </ol>
        <p>{tr('Kod {0} zamanına kadar, bir kez kullanılır. Ekranı buradan istediğiniz an kaldırabilirsiniz.', formatDateTime(code.validUntil))}</p>
        <p className="meta">{tr('Sunucu evdeki bilgisayardaysa televizyon aynı ağda olmalı.')}</p>
      </Sheet>
    );
  }
  return (
    <Sheet title={here ? tr('Bu cihazda gece ekranı aç') : tr('Televizyon bağla')} onClose={onClose}>
      <form onSubmit={(e) => { e.preventDefault(); if (here) run(open(), onOpened); else run(addScreen(name).then((c) => { made = c; }), () => setCode(made)); }}>
        <label>{tr('Ekranın adı')}<input value={name} required maxLength={40} onChange={(e) => setName(e.target.value)} /></label>
        {here && <p>{tr('Bu tarayıcıdaki oturumunuz kapanır ve yalnız şeker görünür. Günlüğe dönmek için ekranı kapatıp yeniden giriş yaparsınız.')}</p>}
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{here ? tr('Aç') : tr('Kod al')}</button>
      </form>
    </Sheet>
  );
}
