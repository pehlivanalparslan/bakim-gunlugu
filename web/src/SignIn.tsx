import { useState, type FormEvent } from 'react';
import { createAccount, join, signIn } from './api';

/** Şifreyle giriş; hesap yoksa kurulum koduyla ilk şifrenin belirlenmesi. */
export function SignIn({ accountExists, onSignedIn }: { accountExists: boolean; onSignedIn: () => void }) {
  const [joining, setJoining] = useState(false);
  /** Yeni şifre belirleniyor: ilk kurulum veya davet. */
  const fresh = !accountExists || joining;
  const [name, setName] = useState('');
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (fresh && password.length < 12) return setError('Şifre en az 12 karakter olmalı.');
    if (fresh && password !== again) return setError('İki şifre aynı değil.');
    setBusy(true);
    setError(undefined);
    (joining ? join(code, password) : accountExists ? signIn(name, password) : createAccount(code, password))
      .then(onSignedIn, (e: Error) => { setBusy(false); setError(e.message); });
  };

  return (
    <form className="panel" onSubmit={submit}>
      <h2>{joining ? 'Davetle katıl' : accountExists ? 'Giriş' : 'Şifre belirleyin'}</h2>
      {joining && (
        <>
          <p className="meta">Günlük sahibinin size verdiği kodu yazın ve kendi şifrenizi belirleyin. Şifrenizi günlük sahibi göremez.</p>
          <label>Davet kodu<input value={code} required autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
        </>
      )}
      {!fresh && (
        <label>Adınız<input value={name} autoComplete="username" aria-describedby="name-hint" onChange={(e) => setName(e.target.value)} />
          <span id="name-hint" className="meta">Günlük sahibiyseniz boş bırakabilirsiniz.</span></label>
      )}
      {!accountExists && !joining && (
        <>
          <p className="meta">Kurulum kodu, sunucuyu başlattığınız pencerede "Kurulum kodu" satırında yazar.</p>
          <label>Kurulum kodu<input value={code} required autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
        </>
      )}
      <label>{!fresh ? 'Şifre' : 'Yeni şifre (en az 12 karakter)'}
        <input type="password" value={password} required autoComplete={!fresh ? 'current-password' : 'new-password'} onChange={(e) => setPassword(e.target.value)} />
      </label>
      {fresh && (
        <label>Yeni şifre, tekrar<input type="password" value={again} required autoComplete="new-password" onChange={(e) => setAgain(e.target.value)} /></label>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{joining ? 'Katıl' : accountExists ? 'Giriş yap' : 'Şifreyi kaydet'}</button>
      {accountExists && <button type="button" onClick={() => { setJoining(!joining); setError(undefined); setPassword(''); }}>{joining ? 'Hesabım var' : 'Davet kodum var'}</button>}
    </form>
  );
}
