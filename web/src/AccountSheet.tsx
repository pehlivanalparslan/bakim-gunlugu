import { useEffect, useState, type FormEvent } from 'react';
import { Sheet, useRun } from './careParts';
import { diaryUrl, WhoseContext } from './diary';
import { formatDateTime } from './format';
import { Icon } from './Icon';
import { tr } from './i18n';
import { InviteCard } from './InviteCard';
import { CreateDiary } from './CreateDiary';
import { cancelFamilyInvite, changePassword, deleteAccount, deleteDiary, fetchFamilyInvites, inviteFamily, leaveDiary, renameDiary, type Account, type DiaryChoice, type FamilyInvite, type InviteCode } from './peopleApi';
import type { SignInWays } from './signInApi';
import { Confirm, SignInSettings } from './SignInSettings';
import { ChangePassword, CodeForm, RecoveryCode } from './PeopleSignIn';

type Page = { is: 'home' | 'create' | 'code' | 'password' | 'families' | 'delete' | 'signIns' } | { is: 'diary'; diary: DiaryChoice } | { is: 'recovery'; code: string };

/** Kişinin hesabı ve günlükleri. Açık günlüğe kayıt yazmaz. */
export function AccountSheet({ account, ways, notice, confirmed, setConfirmed, onChanged, onOpen, onInvite, onClose, onSignedOut }: {
  account: Account; ways?: SignInWays; notice?: { text: string; wrong?: boolean }; confirmed: boolean; setConfirmed: (on: boolean) => void; onChanged: () => void; onOpen: (id?: string) => void; onInvite: (code: string) => void; onClose: () => void; onSignedOut: () => void;
}) {
  const [page, setPage] = useState<Page>({ is: 'home' });
  const home = () => setPage({ is: 'home' });
  const hasPassword = account.password !== false;
  const mayHavePassword = hasPassword || !!account.signIns?.some((w) => w.provider === 'email');
  // Sunucudaki onay 10 dakika geçer; ekranda da sonra yeniden istenir.
  useEffect(() => {
    if (!confirmed) return;
    const timer = setTimeout(() => setConfirmed(false), 9 * 60_000);
    return () => clearTimeout(timer);
  }, [confirmed]);
  const destroy = { account, confirmed, onConfirmed: () => setConfirmed(true) };
  const back = page.is !== 'home' && page.is !== 'recovery' && page.is !== 'code' && <div className="buttons"><button type="button" onClick={home}>{tr('Geri')}</button></div>;
  const title = { home: tr('Hesabım'), create: tr('Yeni günlük'), code: tr('Davetle katıl'), password: hasPassword ? tr('Şifreyi değiştir') : tr('Şifre belirle'), signIns: tr('Giriş yolları'), families: tr('Yeni aile davet et'), delete: tr('Hesabı sil'), recovery: tr('Kurtarma kodu') };
  return (
    <WhoseContext value={undefined}>
      <Sheet title={page.is === 'diary' ? page.diary.person : title[page.is]} onClose={onClose}>
        {page.is === 'home' && (
          <>
            {notice && <p role={notice.wrong ? 'alert' : 'status'} className="banner">{notice.text}</p>}
            <p>{account.name} {account.login !== account.name && <span className="meta">({account.login})</span>}</p>
            <section className="panel care-panel" aria-label={tr('Günlükler')}>
              <h3>{tr('Günlükler')}</h3>
              <ul className="care-rows">
                {account.diaries.map((d) => (
                  <li key={d.id}><button className="care-row" onClick={() => setPage({ is: 'diary', diary: d })}><span><strong>{d.person}</strong><span className="meta">{d.role}</span></span><Icon name="next" size={18} /></button></li>
                ))}
              </ul>
              <div className="buttons">
                {account.mayCreate && <button onClick={() => setPage({ is: 'create' })}>{tr('Yeni günlük kur')}</button>}
                <button onClick={() => setPage({ is: 'code' })}>{tr('Davet kodum var')}</button>
              </div>
            </section>
            <div className="buttons">
              {account.operator && <button onClick={() => setPage({ is: 'families' })}>{tr('Yeni aile davet et')}</button>}
              {(ways || !!account.signIns?.length) && <button onClick={() => setPage({ is: 'signIns' })}>{tr('Giriş yolları')}</button>}
              {mayHavePassword && <button onClick={() => setPage({ is: 'password' })}>{hasPassword ? tr('Şifreyi değiştir') : tr('Şifre belirle')}</button>}
              {!account.operator && <button onClick={() => setPage({ is: 'delete' })}>{tr('Hesabı sil')}</button>}
            </div>
          </>
        )}
        {page.is === 'create' && <CreateDiary onCreated={(d) => { onChanged(); onOpen(d.id); }} />}
        {page.is === 'code' && <CodeForm onCode={onInvite} onBack={home} />}
        {page.is === 'signIns' && <SignInSettings account={account} ways={ways} confirmed={confirmed} onConfirmed={() => setConfirmed(true)} onChanged={onChanged} />}
        {page.is === 'password' && !hasPassword && !confirmed && <Confirm account={account} onConfirmed={() => setConfirmed(true)} />}
        {page.is === 'password' && (hasPassword || confirmed) && <ChangePassword first={!hasPassword} change={changePassword} onDone={(code) => { onChanged(); setPage({ is: 'recovery', code }); }} />}
        {page.is === 'recovery' && <RecoveryCode code={page.code} onDone={home} />}
        {page.is === 'families' && <Families />}
        {page.is === 'diary' && <DiaryPage diary={page.diary} destroy={destroy} onOpen={() => onOpen(page.diary.id)} onRenamed={() => { onChanged(); home(); }} onGone={() => { onChanged(); onOpen(); }} />}
        {page.is === 'delete' && (
          <>
            <p>{tr('Hesabınız ve sahibi olduğunuz günlükler bütün kayıtlarıyla, herkes için silinir. Katıldığınız öteki günlüklerden ayrılırsınız; onlar durur.')}</p>
            {account.diaries.some((d) => d.owner) && <p><strong>{tr('Silinecek günlükler: {0}', account.diaries.filter((d) => d.owner).map((d) => d.person).join(', '))}</strong></p>}
            <Destroy action={tr('Hesabı kalıcı olarak sil')} run={deleteAccount} {...destroy} onDone={onSignedOut} />
          </>
        )}
        {back}
      </Sheet>
    </WhoseContext>
  );
}

interface Known { account: Account; confirmed: boolean; onConfirmed: () => void }

function DiaryPage({ diary, destroy, onOpen, onRenamed, onGone }: { diary: DiaryChoice; destroy: Known; onOpen: () => void; onRenamed: () => void; onGone: () => void }) {
  const [name, setName] = useState(diary.person);
  const [asking, setAsking] = useState(false);
  const { busy, error, run } = useRun();
  const failed = error && <p role="alert" className="banner">{error}</p>;
  return (
    <>
      <p className="meta">{diary.role}</p>
      <button className="primary" onClick={onOpen}>{tr('Bu günlüğü aç')}</button>
      {diary.owner && (
        <>
          <form onSubmit={(e) => { e.preventDefault(); run(renameDiary(diary.id, name), onRenamed); }}>
            <label>{tr('Günlük kimin için?')}<input value={name} required maxLength={40} onChange={(e) => setName(e.target.value)} /></label>
            {failed}
            <button type="submit" disabled={busy}>{tr('Adı kaydet')}</button>
          </form>
          <section className="panel stack" aria-label={tr('Kayıtları indir')}>
            <h3>{tr('Kayıtları indir')}</h3>
            <p className="meta">{tr('Bütün kayıtlar ve belgeler tek ZIP dosyasında iner. Dosya şifreli değildir; güvendiğiniz yerde saklayın.')}</p>
            <a className="out button" href={diaryUrl('export', diary.id)} download>{tr('İndir')}</a>
          </section>
        </>
      )}
      {!asking && <div className="buttons"><button onClick={() => setAsking(true)}>{diary.owner ? tr('Günlüğü sil') : tr('Günlükten ayrıl')}</button></div>}
      {asking && diary.owner && (
        <section className="banner stack" aria-label={tr('Silme onayı')}>
          <p>{tr('{0} için tutulan günlük bütün kayıtlarıyla, herkes için silinir ve geri alınamaz. Yedekteki şifreli kopya en çok 35 gün sonra silinir. Önce kayıtları indirebilirsiniz.', diary.person)}</p>
          <Destroy action={tr('Günlüğü kalıcı olarak sil')} run={(password) => deleteDiary(diary.id, password)} {...destroy} onDone={onGone} />
        </section>
      )}
      {asking && !diary.owner && (
        <section className="banner stack" aria-label={tr('Ayrılma onayı')}>
          <p>{tr('{0} için tutulan günlüğü artık göremezsiniz. Yazdığınız kayıtlar günlükte kalır. Dönmek için yeni bir davet gerekir.', diary.person)}</p>
          {failed}
          <button disabled={busy} onClick={() => run(leaveDiary(diary.id), onGone)}>{tr('Evet, ayrıl')}</button>
        </section>
      )}
    </>
  );
}

/** Geri alınamayan iş; açık bırakılmış cihazda yapılamasın diye şifre yeniden sorulur. */
function Destroy({ action, run: destroy, account, confirmed, onConfirmed, onDone }: Known & { action: string; run: (password?: string) => Promise<unknown>; onDone: () => void }) {
  const [password, setPassword] = useState('');
  const { busy, error, run } = useRun();
  if (account.password === false) {
    return !confirmed ? <Confirm account={account} onConfirmed={onConfirmed} />
      : <>{error && <p role="alert">{error}</p>}<button type="button" disabled={busy} onClick={() => run(destroy(), onDone)}>{action}</button></>;
  }
  return (
    <form onSubmit={(e) => { e.preventDefault(); run(destroy(password), onDone); }}>
      <label>{tr('Şifreniz')}<input type="password" value={password} required autoComplete="current-password" onChange={(e) => setPassword(e.target.value)} /></label>
      {error && <p role="alert">{error}</p>}
      <button type="submit" disabled={busy}>{action}</button>
    </form>
  );
}

/** Sunucuyu yöneten kişi, başka bir ailenin kendi günlüğünü kurması için davet verir. */
function Families() {
  const [list, setList] = useState<FamilyInvite[]>([]);
  const [note, setNote] = useState('');
  const [invite, setInvite] = useState<InviteCode>();
  const { busy, error, setError, run } = useRun();
  const load = () => { fetchFamilyInvites().then(setList, (e: Error) => setError(e.message)); };
  useEffect(load, []);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    let made: InviteCode;
    run(inviteFamily(note).then((c) => { made = c; }), () => { setInvite(made); load(); });
  };
  const about = <p>{tr('Bu davetle başka bir aile kendi hesabını açar ve kendi günlüğünü kurar. Uygulamada siz onların günlüğünü, onlar sizinkini göremez.')}</p>;
  if (invite) return <InviteCard {...invite}>{about}</InviteCard>;
  return (
    <>
      {about}
      <p className="meta">{tr('Birini kendi günlüğünüze bakım veren olarak eklemek için bunu değil, Paylaşım bölümündeki "Kişi ekle"yi kullanın.')}</p>
      <form onSubmit={submit}>
        <label>{tr('Kimin için? (yalnız siz görürsünüz)')}<input value={note} required maxLength={40} autoComplete="off" onChange={(e) => setNote(e.target.value)} /></label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Davet oluştur')}</button>
      </form>
      {!!list.length && (
        <section className="panel care-panel" aria-label={tr('Bekleyen davetler')}>
          <h3>{tr('Bekleyen davetler')}</h3>
          <ul className="care-rows">
            {list.map((i) => (
              <li key={i.id} className="care-row"><span><strong>{i.note}</strong><span className="meta">{tr('{0} zamanına kadar', formatDateTime(i.validUntil))}</span></span>
                <button aria-label={tr('İptal et: {0}', i.note)} onClick={() => cancelFamilyInvite(i.id).then(load, (e: Error) => setError(e.message))}>{tr('İptal et')}</button></li>
            ))}
          </ul>
        </section>
      )}
    </>
  );
}
