import { useState } from 'react';
import { useRun } from './careParts';
import { formatDateTime } from './format';
import { tr } from './i18n';
import type { Account } from './peopleApi';
import { addWay, confirmPassword, removeWay, signOutOthers, wayName, type Provider, type SignInWays } from './signInApi';
import { EmailProof, ProviderButtons } from './SignInWays';

const linked = (account: Account): Provider[] => (account.signIns ?? []).map((w) => w.provider).filter((p) => p !== 'email');

/** Açık bırakılmış cihazda hesap ele geçirilmesin veya silinmesin diye kişi yeniden tanınır. */
export function Confirm({ account, onConfirmed }: { account: Account; onConfirmed: () => void }) {
  const [password, setPassword] = useState('');
  const { busy, error, run } = useRun();
  return (
    <section className="panel stack" aria-label={tr('Kimliğinizi doğrulayın')}>
      <h3>{tr('Kimliğinizi doğrulayın')}</h3>
      <p className="meta">{tr('Değişiklik yapmadan önce sizi yeniden tanımamız gerekir. Doğrulama 10 dakika geçer.')}</p>
      {account.password !== false && (
        <form onSubmit={(e) => { e.preventDefault(); run(confirmPassword(password), onConfirmed); }}>
          <label>{tr('Şifreniz')}<input type="password" value={password} required autoComplete="current-password" onChange={(e) => setPassword(e.target.value)} /></label>
          {error && <p role="alert" className="banner">{error}</p>}
          <button type="submit" disabled={busy}>{tr('Doğrula')}</button>
        </form>
      )}
      <ProviderButtons ways={{ google: true, apple: true }} only={linked(account)} purpose="confirm" labels={{ google: tr('Google ile doğrula'), apple: tr('Apple ile doğrula') }} />
    </section>
  );
}

/** Hesaba bağlı giriş yolları; ekleme ve kaldırma. */
export function SignInSettings({ account, ways, confirmed, onConfirmed, onChanged }: {
  account: Account; ways?: SignInWays; confirmed: boolean; onConfirmed: () => void; onChanged: () => void;
}) {
  const [adding, setAdding] = useState(false);
  const [done, setDone] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const mine = account.signIns ?? [];
  const missing = (['google', 'apple'] as const).filter((p) => !mine.some((w) => w.provider === p));
  const act = (action: Promise<unknown>, text: string) => {
    setDone(undefined);
    setError(undefined);
    setBusy(true);
    action.then(() => { setDone(text); onChanged(); }, (e: Error) => setError(e.message)).finally(() => setBusy(false));
  };
  if (adding) {
    return <EmailProof title={tr('E-posta ekle')} about={<p className="meta">{tr('Şifrenizi unutursanız bu adrese gelen kodla yenilersiniz.')}</p>} onBack={() => setAdding(false)}
      onProven={(proof) => { setAdding(false); act(addWay(proof), tr('E-posta eklendi.')); }} />;
  }
  return (
    <>
      <p className="meta">{tr('Hesabınıza bunlardan herhangi biriyle girersiniz. Giriş yolu eklemek kimseye günlüğünüzü açmaz.')}</p>
      <ul className="care-rows">
        {mine.map((w) => (
          <li key={w.provider} className="care-row"><span><strong>{wayName(w.provider)}</strong><span className="meta">{w.email ?? tr('Adres paylaşılmadı')}</span><span className="meta">{tr('{0} tarihinde eklendi', formatDateTime(w.addedAt))}</span></span>
            {confirmed && <button disabled={busy} aria-label={tr('Kaldır: {0}', wayName(w.provider))} onClick={() => act(removeWay(w.provider), tr('{0} kaldırıldı.', wayName(w.provider)))}>{tr('Kaldır')}</button>}</li>
        ))}
        {account.password !== false && <li className="care-row"><span><strong>{tr('Şifre')}</strong><span className="meta">{account.login}</span></span></li>}
      </ul>
      {error && <p role="alert" className="banner">{error}</p>}
      {done && <p role="status">{done}</p>}
      {!confirmed ? <Confirm account={account} onConfirmed={onConfirmed} /> : (
        <>
          {ways && <ProviderButtons ways={ways} only={missing} purpose="link" labels={{ google: tr('Google ekle'), apple: tr('Apple ekle') }} />}
          {ways?.email && !mine.some((w) => w.provider === 'email') && <button onClick={() => { setError(undefined); setDone(undefined); setAdding(true); }}>{tr('E-posta ekle')}</button>}
        </>
      )}
      <section className="panel stack" aria-label={tr('Öteki cihazlar')}>
        <h3>{tr('Öteki cihazlar')}</h3>
        <p className="meta">{tr('Kaybolan veya artık kullanmadığınız bir cihaz varsa öteki tarayıcı ve telefonlardaki oturumları kapatın. Şifresini bilen biri yeniden girebilir; o durumda şifreyi de değiştirin.')}</p>
        <button disabled={busy} onClick={() => act(signOutOthers(), tr('Öteki cihazlardaki oturumlar kapatıldı.'))}>{tr('Öteki cihazlardan çık')}</button>
      </section>
    </>
  );
}
