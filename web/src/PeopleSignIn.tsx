import { useEffect, useState, type ComponentProps, type FormEvent, type ReactNode } from 'react';
import { signIn } from './api';
import { useRun } from './careParts';
import { keepChoice } from './diary';
import { formatDateTime } from './format';
import { tr } from './i18n';
import { joinDiary, lookAtInvite, recover, signUp, type InviteInfo } from './peopleApi';
import type { ConsentInfo } from './Privacy';
import { ScreenSignIn } from './SignIn';
import type { Returned, SignInWays } from './signInApi';
import { ProviderButtons, UseProof, WithEmail } from './SignInWays';

type Step = 'signIn' | 'code' | 'recover' | 'screen' | 'forgot' | 'signUp' | 'email';

/** Birden çok günlüklü sunucunun giriş ekranı: herkesin kendi hesabı vardır; sunucuda açılmadıysa yeni hesap yalnız davetle açılır. */
export function PeopleSignIn({ accountExists, consent, invite, setInvite, ways, returned, setReturned, onSignedIn }: {
  accountExists: boolean; ways?: SignInWays; returned?: Returned; setReturned: (value: undefined) => void; consent?: ConsentInfo; invite?: string; setInvite: (code: string | undefined) => void; onSignedIn: () => void;
}) {
  const [step, setStep] = useState<Step>('signIn');
  const [recoveryCode, setRecoveryCode] = useState<string>();
  // Aynı sekmede sonra giren kişi, öncekinin seçimiyle başlamaz.
  useEffect(() => keepChoice(), []);
  const back = () => setStep('signIn');
  const entry = { consent, open: !!ways?.open, invite, setInvite, onSignedIn, onRecoveryCode: setRecoveryCode, onBack: () => { setReturned(undefined); back(); } };
  if (recoveryCode) return <RecoveryCode code={recoveryCode} onDone={onSignedIn} />;
  if (returned?.proof && returned.purpose === 'enter') return <UseProof proof={returned.proof} {...entry} onSignedIn={() => { setReturned(undefined); onSignedIn(); }} />;
  if (!accountExists) return <FirstAccount consent={consent} onCreated={setRecoveryCode} />;
  // Hesaba bir yol eklemek için gidilmişti, bu arada oturum kapandı.
  const text = returned?.error ?? (returned && tr('Oturum kapandı. Giriş yapıp yeniden deneyin.'));
  const problem = text && <p role="alert" className="banner">{text}</p>;
  if (invite) return <Invited key={invite} code={invite} ways={ways} problem={problem} entry={entry} consent={consent} setInvite={setInvite} onCreated={setRecoveryCode} onHasAccount={onSignedIn} />;
  if (step === 'screen') return <ScreenSignIn onSignedIn={onSignedIn} onBack={back} />;
  if (step === 'code') return <CodeForm onCode={(code) => { back(); setInvite(code); }} onBack={back} />;
  if (step === 'recover') return <Recover onDone={setRecoveryCode} onBack={back} />;
  if (step === 'forgot') return <WithEmail {...entry} title={tr('Şifremi unuttum')} about={<><p className="meta">{tr('Hesabınıza eklediğiniz e-postayı yazın; gelen kodla yeni şifre belirlersiniz. Google veya Apple ile giriyorsanız şifre gerekmez.')}</p>
    <button type="button" onClick={() => setStep('recover')}>{tr('Kurtarma kodum var')}</button></>} />;
  if (step === 'email') return <WithEmail {...entry} title={tr('E-postayla hesap aç')} />;
  if (step === 'signUp') {
    return (
      <section className="panel stack" aria-label={tr('Hesap aç')}>
        <h2>{tr('Hesap aç')}</h2>
        <ProviderButtons ways={ways!} purpose="enter" />
        {ways!.email && <button type="button" onClick={() => setStep('email')}>{tr('E-posta ile devam et')}</button>}
        <button type="button" onClick={back}>{tr('Zaten hesabım var')}</button>
      </section>
    );
  }
  return (
    <Credentials onSignedIn={onSignedIn} ways={ways} problem={problem}>
      {ways?.open && <button type="button" onClick={() => setStep('signUp')}>{tr('Hesap aç')}</button>}
      <button type="button" onClick={() => setStep('code')}>{tr('Davet kodum var')}</button>
      <button type="button" onClick={() => setStep(ways?.email ? 'forgot' : 'recover')}>{tr('Şifremi unuttum')}</button>
      <button type="button" onClick={() => setStep('screen')}>{tr('Ekran kodum var')}</button>
      {!ways?.open && <p className="meta">{tr('Yeni hesap şimdilik yalnız davetle açılır.')}</p>}
    </Credentials>
  );
}

function Credentials({ onSignedIn, ways, invite, problem, children }: { onSignedIn: () => void; ways?: SignInWays; invite?: string; problem?: ReactNode; children: ReactNode }) {
  const [login, setLogin] = useState('');
  const [password, setPassword] = useState('');
  const { busy, error, run } = useRun();
  return (
    <form className="panel" onSubmit={(e) => { e.preventDefault(); run(signIn(login, password), onSignedIn); }}>
      <h2>{tr('Giriş')}</h2>
      {problem}
      {ways && (ways.google || ways.apple) && <><ProviderButtons ways={ways} purpose="enter" invite={invite} /><p className="or">{tr('veya')}</p></>}
      <label>{ways?.email ? tr('E-posta veya kullanıcı adı') : tr('Kullanıcı adı')}<input value={login} required autoComplete="username" autoCapitalize="none" onChange={(e) => setLogin(e.target.value)} /></label>
      <label>{tr('Şifre')}<input type="password" value={password} required autoComplete="current-password" onChange={(e) => setPassword(e.target.value)} /></label>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Giriş yap')}</button>
      {children}
    </form>
  );
}

export function CodeForm({ onCode, onBack }: { onCode: (code: string) => void; onBack: () => void }) {
  const [code, setCode] = useState('');
  return (
    <form className="panel" onSubmit={(e) => { e.preventDefault(); if (code.trim()) onCode(code.trim()); }}>
      <h2>{tr('Davet kodu')}</h2>
      <p className="meta">{tr('Kodu sizi davet eden kişi verir. Bağlantı gönderdiyse onu açmanız yeterlidir, kod yazmanız gerekmez.')}</p>
      <label>{tr('Davet kodu')}<input value={code} required autoFocus autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
      <button type="submit" className="primary">{tr('Devam')}</button>
      <button type="button" onClick={onBack}>{tr('Vazgeç')}</button>
    </form>
  );
}

/** Davetin ne için olduğu; hesap açmadan önce ve katılmadan önce aynı cümle gösterilir. */
export const inviteText = (info: InviteInfo) => info.newFamily ? tr('Kendi hesabınızı açıp kendiniz veya bakım verdiğiniz kişi için günlük kurmaya davet edildiniz. Sizi davet eden kişi kuracağınız günlüğü uygulamada göremez.')
  : info.owner ? tr('{0} için tutulan günlüğün sahibi olarak davet edildiniz.', info.person!)
  : tr('{0} için tutulan günlüğe "{1}" adıyla davet edildiniz.', info.person!, info.name!);

/** Davet bilgisini alır; kod geçersizse nedenini gösterir. */
export function useInvite(code: string) {
  const [info, setInfo] = useState<InviteInfo>();
  const [error, setError] = useState<string>();
  useEffect(() => {
    let left = false;
    lookAtInvite(code).then((i) => { if (!left) setInfo(i); }, (e: Error) => { if (!left) setError(e.message); });
    return () => { left = true; };
  }, [code]);
  return { info, error };
}

function Invited({ code, ways, problem, entry, consent, setInvite, onCreated, onHasAccount }: {
  code: string; ways?: SignInWays; problem?: ReactNode; entry: Omit<ComponentProps<typeof WithEmail>, 'title'>; consent?: ConsentInfo; setInvite: (code: undefined) => void; onCreated: (recoveryCode: string) => void; onHasAccount: () => void;
}) {
  const { info, error } = useInvite(code);
  const [mine, setMine] = useState(false);
  const [email, setEmail] = useState(false);
  const [named, setNamed] = useState(false);
  if (error) return <div className="panel"><p role="alert" className="banner">{error}</p><button onClick={() => setInvite(undefined)}>{tr('Giriş ekranına dön')}</button></div>;
  if (!info) return <p role="status">{tr('Davet açılıyor…')}</p>;
  // Girişten sonra davet hâlâ durur; katılma orada onaylanır.
  if (mine) return <><p>{tr('Giriş yapın, sonra daveti kabul edin.')}</p><Credentials onSignedIn={onHasAccount} ways={ways} invite={code}><button type="button" onClick={() => setMine(false)}>{tr('Vazgeç')}</button></Credentials></>;
  if (email) return <WithEmail {...entry} title={tr('E-postayla hesap aç')} onBack={() => setEmail(false)} />;
  const about = (
    <>
      <p>{inviteText(info)}</p>
      <p className="meta">{tr('Davet {0} zamanına kadar geçerli.', formatDateTime(info.validUntil))}</p>
    </>
  );
  const known = !info.newFamily && <button type="button" onClick={() => setMine(true)}>{tr('Zaten hesabım var')}</button>;
  if (ways && !named) {
    return (
      <section className="panel stack" aria-label={tr('Davetlisiniz')}>
        <h2>{tr('Davetlisiniz')}</h2>
        {problem}
        {about}
        <ProviderButtons ways={ways} purpose="enter" invite={code} />
        {ways.email && <button type="button" onClick={() => setEmail(true)}>{tr('E-posta ile devam et')}</button>}
        <button type="button" onClick={() => setNamed(true)}>{tr('Kullanıcı adıyla hesap aç')}</button>
        {known}
      </section>
    );
  }
  const created = async (recoveryCode: string) => {
    // Katılma başarısız olursa davet durur ve girişten sonra yeniden sorulur.
    const joined = info.newFamily || await joinDiary(code).then(() => true, () => false);
    onCreated(recoveryCode);
    if (joined) setInvite(undefined);
  };
  return (
    <NewAccount title={tr('Davetlisiniz')} code={code} name={info.name} consent={consent} onCreated={created}>
      {about}
      {known}
    </NewAccount>
  );
}

function FirstAccount({ consent, onCreated }: { consent?: ConsentInfo; onCreated: (recoveryCode: string) => void }) {
  const [code, setCode] = useState('');
  return (
    <NewAccount title={tr('İlk hesap')} code={code} consent={consent} onCreated={onCreated}>
      <p className="meta">{tr('Sunucuyu yöneten hesabı açıyorsunuz. Kurulum kodu sunucunun başlangıç kayıtlarında "Kurulum kodu" satırında yazar.')}</p>
      <label>{tr('Kurulum kodu')}<input value={code} required autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
    </NewAccount>
  );
}

function NewAccount({ title, code, name: suggested = '', consent, onCreated, children }: {
  title: string; code: string; name?: string; consent?: ConsentInfo; onCreated: (recoveryCode: string) => void; children: ReactNode;
}) {
  const [name, setName] = useState(suggested);
  const [login, setLogin] = useState('');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const [read, setRead] = useState(false);
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const wrong = passwordProblem(password, again);
    if (wrong) return setError(wrong);
    let recoveryCode: string;
    run(signUp({ code, login, name, password, notice: consent?.version }).then((c) => { recoveryCode = c; }), () => onCreated(recoveryCode));
  };
  return (
    <form className="panel" onSubmit={submit}>
      <h2>{title}</h2>
      {children}
      <label>{tr('Adınız')}<input value={name} required maxLength={40} autoComplete="name" onChange={(e) => setName(e.target.value)} /></label>
      <label>{tr('Kullanıcı adı')}<input value={login} required minLength={3} maxLength={60} autoComplete="username" autoCapitalize="none" aria-describedby="login-hint" onChange={(e) => setLogin(e.target.value)} />
        <span id="login-hint" className="meta">{tr('Girişte yazarsınız. Örneğin ayse.kaya; harf, rakam, nokta ve tire olabilir.')}</span></label>
      <NewPassword password={password} setPassword={setPassword} again={again} setAgain={setAgain} />
      {consent && <label className="tick"><input type="checkbox" checked={read} required onChange={(e) => setRead(e.target.checked)} />{tr('Aşağıdaki aydınlatma metnini okudum.')}</label>}
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Hesap aç')}</button>
    </form>
  );
}

export const passwordProblem = (password: string, again: string) => password.length < 12 ? tr('Şifre en az 12 karakter olmalı.') : password !== again ? tr('İki şifre aynı değil.') : undefined;

export function NewPassword({ password, setPassword, again, setAgain }: { password: string; setPassword: (p: string) => void; again: string; setAgain: (p: string) => void }) {
  return (
    <>
      <label>{tr('Yeni şifre (en az 12 karakter)')}<input type="password" value={password} required autoComplete="new-password" onChange={(e) => setPassword(e.target.value)} /></label>
      <label>{tr('Yeni şifre, tekrar')}<input type="password" value={again} required autoComplete="new-password" onChange={(e) => setAgain(e.target.value)} /></label>
    </>
  );
}

function Recover({ onDone, onBack }: { onDone: (recoveryCode: string) => void; onBack: () => void }) {
  const [login, setLogin] = useState('');
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const wrong = passwordProblem(password, again);
    if (wrong) return setError(wrong);
    let next: string;
    run(recover(login, code, password).then((c) => { next = c; }), () => onDone(next));
  };
  return (
    <form className="panel" onSubmit={submit}>
      <h2>{tr('Şifremi unuttum')}</h2>
      <p className="meta">{tr('Hesabı açarken verilen kurtarma koduyla yeni şifre belirlersiniz. Kod da kaybolduysa hesap açılamaz; günlüğün sahibi sizi yeniden davet edebilir.')}</p>
      <label>{tr('Kullanıcı adı')}<input value={login} required autoComplete="username" autoCapitalize="none" onChange={(e) => setLogin(e.target.value)} /></label>
      <label>{tr('Kurtarma kodu')}<input value={code} required autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} /></label>
      <NewPassword password={password} setPassword={setPassword} again={again} setAgain={setAgain} />
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Şifreyi yenile')}</button>
      <button type="button" onClick={onBack}>{tr('Vazgeç')}</button>
    </form>
  );
}

/** first: Google veya Apple ile açılan hesabın ilk şifresi; eskisi sorulmaz. */
export function ChangePassword({ first = false, change, onDone }: { first?: boolean; change: (old: string | undefined, password: string) => Promise<string>; onDone: (recoveryCode: string) => void }) {
  const [old, setOld] = useState('');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const wrong = passwordProblem(password, again);
    if (wrong) return setError(wrong);
    let next: string;
    run(change(first ? undefined : old, password).then((c) => { next = c; }), () => onDone(next));
  };
  return (
    <form onSubmit={submit}>
      {!first && <label>{tr('Şimdiki şifre')}<input type="password" value={old} required autoComplete="current-password" onChange={(e) => setOld(e.target.value)} /></label>}
      <NewPassword password={password} setPassword={setPassword} again={again} setAgain={setAgain} />
      <p className="meta">{tr('Öteki cihazlardaki oturumlar kapanır ve yeni bir kurtarma kodu verilir.')}</p>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{first ? tr('Şifre belirle') : tr('Şifreyi değiştir')}</button>
    </form>
  );
}

/** Kod yalnız bir kez gösterildiği için kişi kaydettiğini söylemeden geçilmez. */
export function RecoveryCode({ code, onDone }: { code: string; onDone: () => void }) {
  const [copied, setCopied] = useState(false);
  return (
    <section className="panel stack" aria-label={tr('Kurtarma kodu')}>
      <h2>{tr('Kurtarma kodunuzu saklayın')}</h2>
      <p>{tr('Şifrenizi unutursanız hesabınıza bu kodla dönersiniz. Bir daha gösterilmez. Şifre yöneticinize kaydedin veya kağıda yazın; kimseye vermeyin.')}</p>
      <p className="big code">{code}</p>
      {navigator.clipboard && <button type="button" onClick={() => navigator.clipboard.writeText(code).then(() => setCopied(true), () => {})}>{copied ? tr('Kopyalandı') : tr('Kodu kopyala')}</button>}
      <button type="button" className="primary" onClick={onDone}>{tr('Kaydettim, devam et')}</button>
    </section>
  );
}
