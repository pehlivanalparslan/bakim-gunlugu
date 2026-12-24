import { useState, type FormEvent } from 'react';
import { tr } from '../i18n';
import { Contact } from './Account';
import { join, signIn, signInAs, type Problem, type State } from './api';
import { Rules } from './Rules';

/** Deneme kişileri, giriş ve hesap açma. */
export function Join({ state, onSignedIn }: { state: State; onSignedIn: () => void }) {
  const [creating, setCreating] = useState(false);
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [born, setBorn] = useState('');
  const [rules, setRules] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const run = (action: Promise<unknown>) => { setBusy(true); setError(undefined); action.then(onSignedIn, (e: Problem) => { setBusy(false); setError(e.message); }); };
  const submit = (e: FormEvent) => { e.preventDefault(); run(creating ? join({ name, password, born, rules }) : signIn(name, password)); };
  return (
    <>
      <section className="panel meeting" aria-label={tr('Deneme kişileri')}>
        <h2>{tr('Uydurma bir kişi olarak dene')}</h2>
        <p className="meta">{tr('Sohbeti iki kişiyle denemek için ikinci kişiyi gizli pencerede açın.')}</p>
        <div className="buttons">{state.samples.map((s) => (
          <button key={s.id} disabled={busy} onClick={() => run(signInAs(s.id))}>{s.name} <span className="meta">{s.moderator ? tr('denetçi') : s.space === 'youth' ? tr('15–17 yaş') : tr('yetişkin')}</span></button>
        ))}</div>
      </section>
      <form className="panel" onSubmit={submit}>
        <h2>{creating ? tr('Hesap aç') : tr('Giriş')}</h2>
        {creating && <p className="meta">{tr('Topluluk hesabı günlüğünüzden ayrıdır. Şeker, insülin veya başka bir kaydınız buraya gelmez.')}</p>}
        <label>{tr('Takma ad')}<input value={name} required maxLength={24} autoComplete="username" aria-describedby="join-name" onChange={(e) => setName(e.target.value)} />
          {creating && <span id="join-name" className="meta">{tr('Gerçek adınızı yazmayın; herkes görür.')}</span>}</label>
        <label>{creating ? tr('Şifre (en az 12 karakter)') : tr('Şifre')}<input type="password" value={password} required minLength={creating ? 12 : undefined} autoComplete={creating ? 'new-password' : 'current-password'} onChange={(e) => setPassword(e.target.value)} /></label>
        {creating && (
          <>
            <label>{tr('Doğum tarihiniz')}<input type="date" value={born} required aria-describedby="join-born" onChange={(e) => setBorn(e.target.value)} />
              <span id="join-born" className="meta">{tr('Doğru yaş alanı için sorulur. Tarih saklanmaz; 18 yaşından küçükseniz yalnız 18 olacağınız gün saklanır.')}</span></label>
            <section aria-label={tr('Kurallar')}><h3>{tr('Kurallar')}</h3><Rules /></section>
            <label className="tick"><input type="checkbox" checked={rules} required onChange={(e) => setRules(e.target.checked)} />{tr('Kuralları okudum ve kabul ediyorum. Yazdığım sağlık bilgisini topluluktaki üyelerin göreceğini biliyorum.')}</label>
          </>
        )}
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{creating ? tr('Hesap aç') : tr('Giriş yap')}</button>
        <button type="button" onClick={() => { setCreating(!creating); setError(undefined); }}>{creating ? tr('Hesabım var') : tr('Hesap aç')}</button>
        <Contact contact={state.contact} />
      </form>
    </>
  );
}
