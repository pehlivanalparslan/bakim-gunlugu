import { useState, type FormEvent } from 'react';
import { tr } from '../i18n';
import { Contact } from './Account';
import { join, recover, signIn, signInAs, type Problem, type State } from './api';
import { Consents, Privacy } from './Privacy';
import { Rules } from './Rules';

/** Deneme kişileri, giriş ve hesap açma. */
export function Join({ state, onSignedIn }: { state: State; onSignedIn: () => void }) {
  const [mode, setMode] = useState<'in' | 'create' | 'recover'>('in');
  const creating = mode === 'create';
  const [code, setCode] = useState('');
  const [newCode, setNewCode] = useState<string>();
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [born, setBorn] = useState('');
  const [rules, setRules] = useState(false);
  const [health, setHealth] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const failed = (e: Problem) => { setBusy(false); setError(e.message); };
  const run = (action: Promise<unknown>) => { setBusy(true); setError(undefined); action.then(onSignedIn, failed); };
  const runWithCode = (action: Promise<{ recoveryCode: string }>) => { setBusy(true); setError(undefined); action.then((r) => setNewCode(r.recoveryCode), failed); };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (mode === 'create') runWithCode(join({ name, password, born, rules, healthConsent: health }));
    else if (mode === 'recover') runWithCode(recover(name, code, password));
    else run(signIn(name, password));
  };
  const go = (next: typeof mode) => { setMode(next); setError(undefined); setPassword(''); };
  const titles = { in: tr('Giriş'), create: tr('Hesap aç'), recover: tr('Şifremi unuttum') };
  if (newCode) return (
    <section className="panel" aria-label={tr('Kurtarma kodu')}>
      <h2>{tr('Kurtarma kodunuz')}</h2>
      <p className="recovery-code">{newCode}</p>
      <p>{tr('Bu kodu bir yere yazın; bir daha gösterilmez. E-posta sormadığımız için şifrenizi unutursanız hesabınıza yalnız bu kodla girebilirsiniz.')}</p>
      <button className="primary" onClick={onSignedIn}>{tr('Kodu yazdım, devam et')}</button>
    </section>
  );
  return (
    <>
      {!!state.samples.length && <section className="panel meeting" aria-label={tr('Deneme kişileri')}>
        <h2>{tr('Uydurma bir kişi olarak dene')}</h2>
        <p className="meta">{tr('Sohbeti iki kişiyle denemek için ikinci kişiyi gizli pencerede açın.')}</p>
        <div className="buttons">{state.samples.map((s) => (
          <button key={s.id} disabled={busy} onClick={() => run(signInAs(s.id))}>{s.name} <span className="meta">{s.moderator ? tr('denetçi') : s.space === 'youth' ? tr('15–17 yaş') : tr('yetişkin')}</span></button>
        ))}</div>
      </section>}
      <form className="panel" onSubmit={submit}>
        <h2>{titles[mode]}</h2>
        {creating && <p className="meta">{tr('Topluluk hesabı günlüğünüzden ayrıdır. Şeker, insülin veya başka bir kaydınız buraya gelmez.')}</p>}
        <label>{tr('Takma ad')}<input value={name} required maxLength={24} autoComplete="username" aria-describedby="join-name" onChange={(e) => setName(e.target.value)} />
          {creating && <span id="join-name" className="meta">{tr('Gerçek adınızı yazmayın; herkes görür.')}</span>}</label>
        {mode === 'recover' && <label>{tr('Kurtarma kodu')}<input value={code} required autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>}
        <label>{mode === 'in' ? tr('Şifre') : creating ? tr('Şifre (en az 12 karakter)') : tr('Yeni şifre (en az 12 karakter)')}<input type="password" value={password} required minLength={mode === 'in' ? undefined : 12} autoComplete={mode === 'in' ? 'current-password' : 'new-password'} onChange={(e) => setPassword(e.target.value)} /></label>
        {creating && (
          <>
            <label>{tr('Doğum tarihiniz')}<input type="date" value={born} required aria-describedby="join-born" onChange={(e) => setBorn(e.target.value)} />
              <span id="join-born" className="meta">{tr('Doğru yaş alanı için sorulur. Tarih saklanmaz; 18 yaşından küçükseniz yalnız 18 olacağınız gün saklanır.')}</span></label>
            <section aria-label={tr('Kurallar')}><h3>{tr('Kurallar')}</h3><Rules /></section>
            <section aria-label={tr('Aydınlatma metni')}><h3>{tr('Aydınlatma metni')}</h3><Privacy contact={state.contact} /></section>
            <Consents rules={rules} health={health} onRules={setRules} onHealth={setHealth} />
          </>
        )}
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{creating ? tr('Hesap aç') : mode === 'recover' ? tr('Şifreyi yenile') : tr('Giriş yap')}</button>
        <button type="button" onClick={() => go(mode === 'in' ? 'create' : 'in')}>{mode === 'in' ? tr('Hesap aç') : tr('Hesabım var')}</button>
        {mode === 'in' && <button type="button" onClick={() => go('recover')}>{tr('Şifremi unuttum')}</button>}
        {!creating && <details><summary>{tr('Kurallar ve aydınlatma metni')}</summary><Rules /><Privacy contact={state.contact} /></details>}
        <Contact contact={state.contact} />
      </form>
    </>
  );
}
