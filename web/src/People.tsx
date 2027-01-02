import { useEffect, useRef, useState, type ReactNode } from 'react';
import { AccountSheet } from './AccountSheet';
import { CreateDiary } from './CreateDiary';
import { fetchSession, SignedOut, signOut, type Session } from './api';
import { useRun } from './careParts';
import { chosenDiary, keepChoice, openDiary, WhoseContext } from './diary';
import { tr } from './i18n';
import { fetchAccount, joinDiary, type Account, type DiaryChoice } from './peopleApi';
import { SettingsButton } from './Settings';
import { addWay, confirmWith, wayName, type Returned, type SignInWays } from './signInApi';
import { CodeForm, inviteText, useInvite } from './PeopleSignIn';

/**
 * Birden çok günlüklü sunucuda giriş yapmış kişi: önce günlüğü seçer, sonra o günlüğün ekranları açılır.
 * Açık olan günlüğün kime ait olduğu ekranın üstünde sürekli yazar.
 */
export function People({ invite, setInvite, ways, returned, setReturned, onSignedOut, children }: {
  invite?: string; setInvite: (code: string | undefined) => void; ways?: SignInWays; returned?: Returned; setReturned: (value: undefined) => void; onSignedOut: () => void; children: (session: Session, reload: () => void) => ReactNode;
}) {
  const [account, setAccount] = useState<Account>();
  const [error, setError] = useState<string>();
  const [chosen, setChosen] = useState(chosenDiary);
  const [opened, setOpened] = useState<{ id: string; session: Session }>();
  const [attempt, setAttempt] = useState(0);
  const [managing, setManaging] = useState(false);
  const [confirmed, setConfirmed] = useState(false);
  const [notice, setNotice] = useState<{ text: string; wrong?: boolean }>();
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const reload = () => setAttempt((n) => n + 1);

  // Kişi hesabına giriş yolu eklemek veya kendini yeniden tanıtmak için Google'a ya da Apple'a gitmişti; hesap ekranı açılıp sonucu yazar.
  useEffect(() => {
    if (!returned) return;
    setReturned(undefined);
    const { purpose, proof, provider } = returned;
    if (purpose === 'enter' && proof) return;
    const show = (text: string, wrong?: boolean) => { setNotice({ text, wrong }); setManaging(true); };
    if (!proof) return show(returned.error!, true);
    (purpose === 'link' ? addWay(proof) : confirmWith(proof)).then(() => {
      setConfirmed(true);
      show(purpose === 'link' ? tr('{0} hesabınıza eklendi.', wayName(provider!)) : tr('Doğrulandı. Yapmak istediğiniz işe devam edebilirsiniz.'));
      reload();
    }, (e: Error) => (e instanceof SignedOut ? signedOut.current() : show(e.message, true)));
  }, []);

  // Bir günlüğün verisi gelmeden ötekinin ekranı kapanır; seçim değişince bekleyen yanıt atılır.
  const diary = account?.diaries.find((d) => d.id === chosen) ?? (account?.diaries.length === 1 ? account.diaries[0] : undefined);
  useEffect(() => {
    let left = false;
    setError(undefined);
    const fail = (e: Error) => { if (left) return; if (e instanceof SignedOut) signedOut.current(); else setError(e.message); };
    fetchAccount().then((a) => { if (!left) setAccount(a); }, fail);
    return () => { left = true; };
  }, [attempt]);
  useEffect(() => {
    if (!diary) return;
    const abort = new AbortController();
    fetchSession(abort.signal, diary.id).then((session) => {
      if (abort.signal.aborted) return;
      if (!session.signedIn) return signedOut.current();
      openDiary(diary.id);
      setOpened({ id: diary.id, session });
    }, () => { if (!abort.signal.aborted) { setOpened(undefined); setError(tr('Günlük açılamadı. Yeniden deneyin.')); } });
    return () => abort.abort();
  }, [diary?.id, attempt]);
  useEffect(() => () => openDiary(undefined), []);

  const choose = (id?: string) => { keepChoice(id); setChosen(id); setOpened(undefined); setError(undefined); setManaging(false); };
  const leave = () => signOut().then(onSignedOut, (e: Error) => { if (e instanceof SignedOut) onSignedOut(); else setError(e.message); });
  const problem = error && <div role="alert" className="banner">{error} <button onClick={reload}>{tr('Yeniden dene')}</button></div>;

  if (!account) return <Plain>{problem ?? <p role="status">{tr('Yükleniyor…')}</p>}</Plain>;
  const sheet = managing && <AccountSheet account={account} ways={ways} notice={notice} confirmed={confirmed} setConfirmed={setConfirmed} onChanged={reload} onOpen={choose} onInvite={(code) => { setManaging(false); setInvite(code); }} onClose={() => { setManaging(false); setNotice(undefined); }} onSignedOut={onSignedOut} />;
  if (invite) {
    return <Plain><Accept key={invite} code={invite} account={account} onJoined={(d) => { setInvite(undefined); choose(d.id); reload(); }} onLater={() => setInvite(undefined)} onSignOut={leave} /></Plain>;
  }
  if (!diary) {
    return (
      <Plain>
        {problem}
        {account.diaries.length ? <Choose diaries={account.diaries} onChoose={choose} /> : <First account={account} onCreated={(d) => { choose(d.id); reload(); }} onInvite={setInvite} />}
        <div className="buttons">
          <button onClick={() => setManaging(true)}>{tr('Hesabım')}</button>
          <button onClick={leave}>{tr('Çıkış yap')}</button>
        </div>
        {sheet}
      </Plain>
    );
  }
  return (
    <>
      <div className="whose-bar" role="region" aria-label={tr('Açık günlük')}>
        <p>{tr('Günlük:')} <strong>{diary.person}</strong></p>
        {account.diaries.length > 1 && <button aria-label={tr('Günlük değiştir')} onClick={() => choose()}>{tr('Değiştir')}</button>}
        <button onClick={() => setManaging(true)}>{tr('Hesabım')}</button>
      </div>
      {opened?.id === diary.id ? <WhoseContext value={diary.person} key={diary.id}>{children(opened.session, () => { reload(); onSignedOut(); })}</WhoseContext>
        : <main>{problem ?? <p role="status">{tr('Yükleniyor…')}</p>}</main>}
      {sheet}
    </>
  );
}

const Plain = ({ children }: { children: ReactNode }) => <main className="signin"><div className="tools"><SettingsButton /></div><h1>{tr('Bakım Günlüğü')}</h1>{children}</main>;

function Choose({ diaries, onChoose }: { diaries: DiaryChoice[]; onChoose: (id: string) => void }) {
  return (
    <section className="panel care-panel" aria-label={tr('Günlükler')}>
      <h2>{tr('Kimin günlüğünü açacaksınız?')}</h2>
      <ul className="care-rows">
        {diaries.map((d) => <li key={d.id}><button className="care-row" onClick={() => onChoose(d.id)}><span><strong>{d.person}</strong><span className="meta">{d.role}</span></span></button></li>)}
      </ul>
    </section>
  );
}

/** Henüz günlüğü olmayan kişi. */
function First({ account, onCreated, onInvite }: { account: Account; onCreated: (diary: DiaryChoice) => void; onInvite: (code: string) => void }) {
  const [coding, setCoding] = useState(false);
  if (coding) return <CodeForm onCode={onInvite} onBack={() => setCoding(false)} />;
  return (
    <section className="panel stack" aria-label={tr('İlk günlük')}>
      <h2>{tr('Merhaba {0}', account.name)}</h2>
      {account.mayCreate ? <><p>{tr('Günlük, diyabeti olan bir kişinindir. Kendiniz için veya bakım verdiğiniz kişi için kurun; sonra bakım verenleri davet edersiniz.')}</p><CreateDiary onCreated={onCreated} /></>
        : <p>{tr('Şu anda erişebildiğiniz bir günlük yok. Günlüğün sahibinden yeni bir davet isteyin.')}</p>}
      <button onClick={() => setCoding(true)}>{tr('Davet kodum var')}</button>
    </section>
  );
}

/** Girişi olan kişinin açtığı davet; hangi hesapla katılacağını görür. */
function Accept({ code, account, onJoined, onLater, onSignOut }: { code: string; account: Account; onJoined: (diary: DiaryChoice) => void; onLater: () => void; onSignOut: () => void }) {
  const { info, error } = useInvite(code);
  const { busy, error: failed, run } = useRun();
  let joined: DiaryChoice;
  return (
    <section className="panel stack" aria-label={tr('Davet')}>
      <h2>{tr('Davetlisiniz')}</h2>
      {!info && !error && <p role="status">{tr('Davet açılıyor…')}</p>}
      {info && <p>{inviteText(info)}</p>}
      {info && !info.newFamily && <p>{tr('{0} hesabıyla katılacaksınız. Bu hesap sizin değilse önce çıkış yapın.', account.login)}</p>}
      {info?.newFamily && <p>{tr('Bu davet yeni hesap içindir ve siz {0} hesabıyla giriş yaptınız. Kullanmak için önce çıkış yapın.', account.login)}</p>}
      {(error ?? failed) && <p role="alert" className="banner">{error ?? failed}</p>}
      {info && !info.newFamily && <button className="primary" disabled={busy} onClick={() => run(joinDiary(code).then((d) => { joined = d; }), () => onJoined(joined))}>{tr('Katıl')}</button>}
      <button disabled={busy} onClick={onLater}>{tr('Vazgeç')}</button>
      {info && <button disabled={busy} onClick={onSignOut}>{tr('Çıkış yap')}</button>}
    </section>
  );
}
