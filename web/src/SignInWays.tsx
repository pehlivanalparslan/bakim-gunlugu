import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { useRun } from './careParts';
import { tr } from './i18n';
import { joinDiary, lookAtInvite } from './peopleApi';
import { NewPassword, passwordProblem } from './PeopleSignIn';
import type { ConsentInfo } from './Privacy';
import { askCode, enterCode, resetPassword, signUpWith, startWith, useProof, type ProofResult, type Provider, type Purpose, type SignInWays, type Ticket } from './signInApi';

const GoogleLogo = () => (
  <svg aria-hidden="true" width="20" height="20" viewBox="0 0 48 48">
    <path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z" />
    <path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z" />
    <path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z" />
    <path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z" />
  </svg>
);
const AppleLogo = () => (
  <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24">
    <path fill="currentColor" d="M17.05 20.28c-.98.95-2.05.8-3.08.35-1.09-.46-2.09-.48-3.24 0-1.44.62-2.2.44-3.06-.35C2.79 15.25 3.51 7.59 9.05 7.31c1.35.07 2.29.74 3.08.8 1.18-.24 2.31-.93 3.57-.84 1.51.12 2.65.72 3.4 1.8-3.12 1.87-2.38 5.98.48 7.13-.57 1.5-1.31 2.99-2.54 4.09zM12.03 7.25c-.15-2.23 1.66-4.07 3.74-4.25.29 2.58-2.34 4.5-3.74 4.25z" />
  </svg>
);

/** Yalnız sunucuda ayarı yapılmış olanlar görünür. */
export function ProviderButtons({ ways, only, purpose, invite, labels = { google: tr('Google ile devam et'), apple: tr('Apple ile devam et') } }: {
  ways: Pick<SignInWays, Provider>; only?: Provider[]; purpose: Purpose; invite?: string; labels?: Record<Provider, string>;
}) {
  const { busy, error, run } = useRun();
  const shown = (['google', 'apple'] as const).filter((p) => ways[p] && (!only || only.includes(p)));
  if (!shown.length) return null;
  return (
    <div className="ways">
      {shown.map((p) => (
        // Sayfa değişene kadar düğme kapalı kalır.
        <button key={p} type="button" className={`way ${p}`} disabled={busy} onClick={() => run(startWith(p, purpose, invite), () => {})}>
          {p === 'google' ? <GoogleLogo /> : <AppleLogo />}{labels[p]}
        </button>
      ))}
      {error && <p role="alert" className="banner">{error}</p>}
    </div>
  );
}

/** Adres yazılır, gelen kod girilir; sonuç adresin sahibi olduğunun kanıtıdır. */
export function EmailProof({ title, about, invite, onProven, onBack }: { title: string; about?: ReactNode; invite?: string; onProven: (proof: Ticket) => void; onBack: () => void }) {
  const [email, setEmail] = useState('');
  const [code, setCode] = useState('');
  const [proof, setProof] = useState<Ticket>();
  const { busy, error, setError, run } = useRun();
  const [sending, setSending] = useState(false);
  const ask = () => {
    setSending(true);
    setError(undefined);
    askCode(email, invite).then((p) => { setProof(p); setCode(''); }, (e: Error) => setError(e.message)).finally(() => setSending(false));
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!proof) return ask();
    run(enterCode(proof, code), () => onProven(proof));
  };
  return (
    <form className="panel" onSubmit={submit}>
      <h2>{title}</h2>
      {!proof && about}
      {!proof && <label>{tr('E-posta')}<input type="email" value={email} required autoComplete="email" onChange={(e) => setEmail(e.target.value)} /></label>}
      {proof && (
        <>
          <p role="status">{tr('{0} adresine kod gönderme isteği alındı. Adres uygunsa 8 rakamlı kod birkaç dakika içinde gelir; gereksiz klasörüne de bakın.', email.trim())}</p>
          <label>{tr('E-postadaki kod')}<input value={code} required autoFocus inputMode="numeric" autoComplete="one-time-code" maxLength={12} onChange={(e) => setCode(e.target.value)} /></label>
        </>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy || sending}>{proof ? tr('Devam') : sending ? tr('Gönderiliyor…') : tr('Kod gönder')}</button>
      {proof && <button type="button" disabled={sending} onClick={ask}>{sending ? tr('Gönderiliyor…') : tr('Yeni kod gönder')}</button>}
      {proof && <button type="button" onClick={() => { setProof(undefined); setError(undefined); }}>{tr('Adresi değiştir')}</button>}
      <button type="button" onClick={onBack}>{tr('Vazgeç')}</button>
    </form>
  );
}

interface Done { consent?: ConsentInfo; open: boolean; invite?: string; setInvite: (code: undefined) => void; onSignedIn: () => void; onRecoveryCode: (code: string) => void; onBack: () => void }

/** Bilet tanınan bir hesabınsa giriş olur; değilse hesap açma veya (e-postada) yeni şifre formu gelir. */
export function UseProof({ proof, email = false, ...rest }: Done & { proof: Ticket; email?: boolean }) {
  const [result, setResult] = useState<ProofResult>();
  const [error, setError] = useState<string>();
  const { onSignedIn } = rest;
  // Bilet bir kez geçer; ekran iki kez çizilse de bir kez kullanılır.
  const asked = useRef(false);
  useEffect(() => {
    if (asked.current) return;
    asked.current = true;
    useProof(proof).then((r) => (r.signedIn ? onSignedIn() : setResult(r)), (e: Error) => setError(e.message));
  }, []);
  if (error) return <div className="panel"><p role="alert" className="banner">{error}</p><button onClick={rest.onBack}>{tr('Giriş ekranına dön')}</button></div>;
  if (!result) return <p role="status">{tr('Giriş yapılıyor…')}</p>;
  if (result.account) return <Reset proof={proof} email={result.email!} {...rest} />;
  return <ProvenAccount proof={proof} result={result} email={email} {...rest} />;
}

function Reset({ proof, email, onRecoveryCode, onBack }: Done & { proof: Ticket; email: string }) {
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const wrong = passwordProblem(password, again);
    if (wrong) return setError(wrong);
    let code: string;
    run(resetPassword(proof, password).then((c) => { code = c; }), () => onRecoveryCode(code));
  };
  return (
    <form className="panel" onSubmit={submit}>
      <h2>{tr('Yeni şifre belirleyin')}</h2>
      <p>{tr('{0} adresiyle bir hesabınız var. Yeni şifreyi kaydedince öteki cihazlardaki oturumlar kapanır.', email)}</p>
      <input type="hidden" autoComplete="username" value={email} readOnly />
      <NewPassword password={password} setPassword={setPassword} again={again} setAgain={setAgain} />
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Şifreyi yenile')}</button>
      <button type="button" onClick={onBack}>{tr('Vazgeç')}</button>
    </form>
  );
}

function ProvenAccount({ proof, result, email, consent, open, invite, setInvite, onSignedIn, onBack }: Done & { proof: Ticket; result: ProofResult; email: boolean }) {
  const [name, setName] = useState((result.name ?? '').slice(0, 40));
  const [code, setCode] = useState(invite ?? '');
  const [password, setPassword] = useState('');
  const [again, setAgain] = useState('');
  const [read, setRead] = useState(false);
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const wrong = email && passwordProblem(password, again);
    if (wrong) return setError(wrong);
    const given = code.trim();
    run(signUpWith(proof, { code: given || undefined, name, password: email ? password : undefined, notice: consent?.version }).then(async () => {
      if (!given) return;
      // Aile daveti hesapla birlikte tükenir, günlük davetiyle ayrıca katılınır. Katılma olmazsa davet durur ve girişten sonra yeniden sorulur.
      const family = await lookAtInvite(given).then((i) => i.newFamily, () => true);
      if (family || await joinDiary(given).then(() => true, () => false)) setInvite(undefined);
    }), onSignedIn);
  };
  return (
    <form className="panel" onSubmit={submit}>
      <h2>{tr('Hesabınızı açın')}</h2>
      {result.email && <p>{tr('Doğrulanan adres: {0}', result.email)}</p>}
      {result.emailInUse && <p className="banner">{tr('Bu e-postayla zaten bir hesabınız var. Yeni hesap açmak yerine o hesaba girin; sonra Hesabım bölümündeki "Giriş yolları"ndan bu girişi ekleyin.')}</p>}
      <label>{tr('Adınız')}<input value={name} required maxLength={40} autoComplete="name" onChange={(e) => setName(e.target.value)} /></label>
      {!invite && (
        <label>{open ? tr('Davet kodu (varsa)') : tr('Davet kodu')}<input value={code} required={!open} autoComplete="off" autoCapitalize="characters" onChange={(e) => setCode(e.target.value)} />
          {!open && <span className="meta">{tr('Yeni hesap şimdilik yalnız davetle açılır. Kodu sizi davet eden kişi verir.')}</span>}</label>
      )}
      {email && <input type="hidden" autoComplete="username" value={result.email} readOnly />}
      {email && <NewPassword password={password} setPassword={setPassword} again={again} setAgain={setAgain} />}
      {consent && <label className="tick"><input type="checkbox" checked={read} required onChange={(e) => setRead(e.target.checked)} />{tr('Aşağıdaki aydınlatma metnini okudum.')}</label>}
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Hesap aç')}</button>
      <button type="button" onClick={onBack}>{tr('Vazgeç')}</button>
    </form>
  );
}

/** E-postayla kayıt ve unutulan şifre aynı adımlardır; hangisi olduğu kod yazılınca anlaşılır. */
export function WithEmail({ title, about, ...rest }: Done & { title: string; about?: ReactNode }) {
  const [proof, setProof] = useState<Ticket>();
  return proof ? <UseProof proof={proof} email {...rest} /> : <EmailProof title={title} about={about} invite={rest.invite} onProven={setProof} onBack={rest.onBack} />;
}
