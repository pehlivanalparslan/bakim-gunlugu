import { useState, type FormEvent } from 'react';
import { createAccount, join, signIn } from './api';
import { useRun } from './careParts';
import { tr } from './i18n';
import { pairScreen } from './screenApi';

/** Şifreyle giriş; hesap yoksa kurulum koduyla ilk şifrenin belirlenmesi. invite: davet bağlantısıyla gelen kod. */
export function SignIn({ accountExists, invite = '', onSignedIn }: { accountExists: boolean; invite?: string; onSignedIn: () => void }) {
  const [joining, setJoining] = useState(accountExists && !!invite);
  /** Yeni şifre belirleniyor: ilk kurulum veya davet. */
  const fresh = !accountExists || joining;
  const [screen, setScreen] = useState(false);
  const [name, setName] = useState('');
  const [code, setCode] = useState(accountExists ? invite : '');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (fresh && password.length < 12) return setError(tr('Şifre en az 12 karakter olmalı.'));
    if (fresh && password !== again) return setError(tr('İki şifre aynı değil.'));
    setBusy(true);
    setError(undefined);
    (joining ? join(code, password) : accountExists ? signIn(name, password) : createAccount(code, password))
      .then(onSignedIn, (e: Error) => { setBusy(false); setError(e.message); });
  };

  if (screen) return <ScreenSignIn onSignedIn={onSignedIn} onBack={() => { setScreen(false); setError(undefined); setCode(''); }} />;

  return (
    <form className="panel" onSubmit={submit}>
      <h2>{joining ? tr('Davetle katıl') : accountExists ? tr('Giriş') : tr('Şifre belirleyin')}</h2>
      {joining && (
        <>
          <p className="meta">{tr('Günlük sahibinin size verdiği kodu yazın ve kendi şifrenizi belirleyin. Şifrenizi günlük sahibi göremez.')}</p>
          <label>{tr('Davet kodu')}<input value={code} required autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
        </>
      )}
      {!fresh && (
        <label>{tr('Adınız')}<input value={name} autoComplete="username" aria-describedby="name-hint" onChange={(e) => setName(e.target.value)} />
          <span id="name-hint" className="meta">{tr('Günlük sahibiyseniz boş bırakabilirsiniz.')}</span></label>
      )}
      {!accountExists && !joining && (
        <>
          <p className="meta">{tr('Kurulum kodu, sunucuyu başlattığınız pencerede "Kurulum kodu" satırında yazar.')}</p>
          <label>{tr('Kurulum kodu')}<input value={code} required autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
        </>
      )}
      <label>{!fresh ? tr('Şifre') : tr('Yeni şifre (en az 12 karakter)')}
        <input type="password" value={password} required autoComplete={!fresh ? 'current-password' : 'new-password'} onChange={(e) => setPassword(e.target.value)} />
      </label>
      {fresh && (
        <label>{tr('Yeni şifre, tekrar')}<input type="password" value={again} required autoComplete="new-password" onChange={(e) => setAgain(e.target.value)} /></label>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{joining ? tr('Katıl') : accountExists ? tr('Giriş yap') : tr('Şifreyi kaydet')}</button>
      {accountExists && <button type="button" onClick={() => { setJoining(!joining); setError(undefined); setPassword(''); }}>{joining ? tr('Hesabım var') : tr('Davet kodum var')}</button>}
      {accountExists && !joining && <button type="button" onClick={() => { setScreen(true); setError(undefined); setCode(''); }}>{tr('Ekran kodum var')}</button>}
    </form>
  );
}

/** Televizyon veya gece ekranını koda bağlar; hesap girişi istemez. */
export function ScreenSignIn({ onSignedIn, onBack }: { onSignedIn: () => void; onBack: () => void }) {
  const [code, setCode] = useState('');
  const { busy, error, run } = useRun();
  return (
    <form className="panel" onSubmit={(e) => { e.preventDefault(); run(pairScreen(code), onSignedIn); }}>
      <h2>{tr('Gece ve televizyon ekranı')}</h2>
      <p className="meta">{tr('Günlük sahibi kodu Paylaşım sekmesinden alır. Bu cihaz yalnız şekeri gösterir.')}</p>
      <label>{tr('Ekran kodu')}<input value={code} required autoFocus autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Bağla')}</button>
      <button type="button" onClick={onBack}>{tr('Hesabım var')}</button>
    </form>
  );
}
