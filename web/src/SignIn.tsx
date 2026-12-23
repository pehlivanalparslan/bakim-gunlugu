import { useState, type FormEvent } from 'react';
import { createAccount, signIn } from './api';

/** Şifreyle giriş; hesap yoksa kurulum koduyla ilk şifrenin belirlenmesi. */
export function SignIn({ accountExists, onSignedIn }: { accountExists: boolean; onSignedIn: () => void }) {
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!accountExists && password.length < 12) return setError('Şifre en az 12 karakter olmalı.');
    if (!accountExists && password !== again) return setError('İki şifre aynı değil.');
    setBusy(true);
    setError(undefined);
    (accountExists ? signIn(password) : createAccount(code, password))
      .then(onSignedIn, (e: Error) => { setBusy(false); setError(e.message); });
  };

  return (
    <form className="panel" onSubmit={submit}>
      <h2>{accountExists ? 'Giriş' : 'Şifre belirleyin'}</h2>
      {!accountExists && (
        <>
          <p className="meta">Kurulum kodu, sunucuyu başlattığınız pencerede "Kurulum kodu" satırında yazar.</p>
          <label>Kurulum kodu<input value={code} required autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
        </>
      )}
      <label>{accountExists ? 'Şifre' : 'Yeni şifre (en az 12 karakter)'}
        <input type="password" value={password} required autoComplete={accountExists ? 'current-password' : 'new-password'} onChange={(e) => setPassword(e.target.value)} />
      </label>
      {!accountExists && (
        <label>Yeni şifre, tekrar<input type="password" value={again} required autoComplete="new-password" onChange={(e) => setAgain(e.target.value)} /></label>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{accountExists ? 'Giriş yap' : 'Şifreyi kaydet'}</button>
    </form>
  );
}
