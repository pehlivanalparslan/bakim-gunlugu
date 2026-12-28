import { useEffect, useRef, useState, type FormEvent } from 'react';
import { SignedOut, signOut } from './api';
import { Sheet, useRun } from './careParts';
import { newId } from './EntryForm';
import { formatDateTime, formatTime, turkeyDay } from './format';
import { Icon } from './Icon';
import type { Me, Permission } from './me';
import { Screens } from './Screens';
import { fetchLog, fetchMembers, inviteMember, nameOwner, previewMember, saveMember, withdrawMember, type Invite, type Line, type Member, type MemberInput, type MembersView, type PermissionInfo, type Preview } from './shareApi';
import { tr } from './i18n';
import { InviteCard } from './InviteCard';
import { useWhose } from './diary';

const STATUS = (): Record<Member['status'], string> => ({
  new: tr('Davet edilmedi'), invited: tr('Davet bekliyor'), active: tr('Erişimi var'), ending: tr('Yakında bitiyor, izinleri gözden geçirin'), ended: tr('Süresi doldu, erişim yok'), withdrawn: tr('Erişim bitirildi'),
});

/** Kişiler, izinler, davet ve erişim geçmişi. */
export function Sharing({ me, onSignedOut = () => {} }: { me?: Me; onSignedOut?: () => void }) {
  const [view, setView] = useState<MembersView>();
  const [error, setError] = useState<string>();
  const [form, setForm] = useState<{ member?: Member } | { name: true }>();
  const [invite, setInvite] = useState<{ name: string; invite: Invite }>();
  const [log, setLog] = useState<{ days: number; lines: Line[] }>();
  const whose = useWhose();
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;

  const fail = (e: Error) => { if (e instanceof SignedOut) signedOut.current(); else setError(e.message); };
  const load = () => { setError(undefined); fetchMembers().then(setView, fail); };
  useEffect(load, []);
  const showInvite = (member: { id: string; name: string }) => inviteMember(member.id).then((i) => { setInvite({ name: member.name, invite: i }); load(); }, (e) => { load(); fail(e); });

  return (
    <main className="care">
      <div className="top">
        <h1>{tr('Paylaşım')}</h1>
        <button onClick={() => signOut().then(onSignedOut, () => setError(tr('Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.')))}>{tr('Çıkış yap')}</button>
      </div>
      {error && <div role="alert" className="banner">{error} <button onClick={load}>{tr('Yenile')}</button></div>}
      {!view && !error && <p role="status">{tr('Yükleniyor…')}</p>}
      {view && (
        <>
          <section className="panel care-panel" aria-label={tr('Kişiler')}>
            <div className="panel-top"><h2>{tr('Kişiler')}</h2><button onClick={() => setForm({})}>{tr('Kişi ekle')}</button></div>
            <ul className="care-rows">
              <li>
                <div className="care-row"><span><strong>{view.ownerName}</strong><span className="meta">{tr('Günlük sahibi, her şeyi görür')}</span></span>
                  {me?.owner && <button onClick={() => setForm({ name: true })}>{tr('Adı değiştir')}</button>}</div>
              </li>
              {view.members.map((m) => (
                <li key={m.id}>
                  <button className="care-row" disabled={!m.editable} onClick={() => setForm({ member: m })}>
                    <span><strong>{m.name}</strong><span className="meta">{m.roleName} · {m.status === 'withdrawn' ? STATUS().withdrawn : tr('{0} zamanına kadar', formatDateTime(m.until))}</span></span>
                    <span className="end">{m.status !== 'withdrawn' && <span className={m.status === 'active' ? 'meta' : 'tag'}>{STATUS()[m.status]}</span>}</span>
                    {m.editable && <Icon name="next" size={18} />}
                  </button>
                </li>
              ))}
            </ul>
            <p className="meta">{tr('Her kişi kendi şifresini belirler. İzinler yaşa göre kendiliğinden genişlemez; süre dolunca yeniden değerlendirirsiniz.')}</p>
          </section>
          {me?.owner && <Screens onSignedOut={onSignedOut} />}
          <section className="panel care-panel" aria-label={tr('Erişim geçmişi')}>
            <div className="panel-top"><h2>{tr('Erişim geçmişi')}</h2><button onClick={() => fetchLog().then(setLog, fail)}>{log ? tr('Yenile') : tr('Göster')}</button></div>
            {log && (
              <>
                <ul className="log">{log.lines.map((l, i) => <li key={i}><span className="meta">{formatDateTime(l.at)}</span> <strong>{l.person}</strong> {l.text}</li>)}</ul>
                <p className="meta">{tr('Aynı saat içindeki tekrarlar tek satırdır. Satırlar {0} gün saklanır, şeker veya doz değeri içermez.', log.days)}</p>
              </>
            )}
          </section>
        </>
      )}
      {form && view && ('name' in form ? <OwnerName name={view.ownerName} onClose={() => setForm(undefined)} onDone={() => { setForm(undefined); load(); }} />
        : <MemberForm view={view} member={form.member} onClose={() => { setForm(undefined); load(); }}
          onDone={(member, ask) => { setForm(undefined); if (ask) showInvite(member); else load(); }} />)}
      {invite && (
        <Sheet title={tr('{0} için davet', invite.name)} onClose={() => setInvite(undefined)}>
          <InviteCard {...invite.invite}>
            <p>{whose === undefined ? tr('Bu davetle {0} günlüğünüze katılır ve yalnız seçtiğiniz bölümleri görür. Bağlantıyı açınca kod yazılı gelir; kişi yalnız kendi şifresini belirler.', invite.name)
              : tr('Bu davetle {0}, {1} için tutulan günlüğe katılır ve yalnız seçtiğiniz bölümleri görür. Bağlantıyı açınca kendi hesabını açar veya var olan hesabıyla katılır.', invite.name, whose)}</p>
            {whose === undefined && <p className="meta">{tr('Sonraki girişlerde adını ({0}) ve şifresini kullanır. Sunucu evdeki bilgisayardaysa yalnız aynı ağdayken bağlanabilir.', invite.name)}</p>}
          </InviteCard>
        </Sheet>
      )}
    </main>
  );
}

function OwnerName({ name, onClose, onDone }: { name: string; onClose: () => void; onDone: () => void }) {
  const [value, setValue] = useState(name);
  const { busy, error, run } = useRun();
  return (
    <Sheet title={tr('Görünen adınız')} onClose={onClose}>
      <form onSubmit={(e) => { e.preventDefault(); run(nameOwner(value), onDone); }}>
        <label>{tr('Ad')}<input value={value} required maxLength={40} onChange={(e) => setValue(e.target.value)} /></label>
        <p className="meta">{tr('Bakım görevlerinde ve erişim geçmişinde bu ad görünür.')}</p>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
      </form>
    </Sheet>
  );
}

const addDays = (iso: string, days: number) => new Date(Date.parse(iso) + days * 86_400_000).toISOString();

/** Seçilen iznin gerektirdikleri birlikte açılır; kapatılana bağlı olanlar birlikte kapanır. */
export function toggle(all: PermissionInfo[], chosen: Permission[], code: Permission, on: boolean): Permission[] {
  if (on) return [...new Set([...chosen, code, ...(all.find((p) => p.code === code)?.needs ?? [])])];
  return chosen.filter((c) => c !== code && !all.find((p) => p.code === c)?.needs.includes(code));
}

function MemberForm({ view, member, onClose, onDone }: { view: MembersView; member?: Member; onClose: () => void; onDone: (member: { id: string; name: string }, invite: boolean) => void }) {
  const [id] = useState(() => member?.id ?? newId());
  const available = (codes: Permission[]) => codes.filter((c) => view.permissions.some((p) => p.code === c));
  const [role, setRole] = useState(member?.role ?? '');
  const [name, setName] = useState(member?.name ?? '');
  const [permissions, setPermissions] = useState<Permission[]>(available(member?.permissions ?? []));
  const [date, setDate] = useState(member ? turkeyDay(member.until) : '');
  const [time, setTime] = useState(member ? formatTime(member.until) : '');
  const [preview, setPreview] = useState<{ input: MemberInput; result: Preview }>();
  const [ending, setEnding] = useState(false);
  const { busy, error, setError, run } = useRun();
  const whose = useWhose();
  const info = view.roles.find((r) => r.code === role);

  const chooseRole = (code: string) => {
    const next = view.roles.find((r) => r.code === code)!;
    setRole(code);
    setPermissions(available(next.permissions));
    const until = addDays(view.now, next.days);
    setDate(turkeyDay(until));
    setTime(formatTime(until));
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!role) return setError(tr('Rol seçin.'));
    if (!permissions.length) return setError(tr('En az bir izin seçin.'));
    const input = { name, role, permissions, until: `${date}T${time}:00+03:00` };
    let result: Preview;
    run(previewMember(input).then((r) => { result = r; }), () => setPreview({ input, result }));
  };
  // Önizlemeden dönünce form yeniden kullanılabilsin.
  const back = () => setPreview(undefined);
  const group = (title: string, action: boolean) => (
    <fieldset>
      <legend>{title}</legend>
      {view.permissions.filter((p) => p.action === action).map((p) => (
        <label key={p.code} className="tick"><input type="checkbox" checked={permissions.includes(p.code)} onChange={(e) => setPermissions(toggle(view.permissions, permissions, p.code, e.target.checked))} />
          <span>{p.name}<span className="meta"> {p.description}</span></span></label>
      ))}
    </fieldset>
  );

  if (preview) return <PreviewSheet {...preview} fresh={!member || member.status === 'new'} onBack={back} onClose={onClose} save={() => saveMember(id, preview.input)}
    onDone={(ask) => onDone({ id, name: preview.input.name.trim() }, ask)} />;
  return (
    <Sheet title={member ? member.name : tr('Kişi ekle')} onClose={onClose}>
      <form onSubmit={submit}>
        <label>{tr('Rol')}<select value={role} required onChange={(e) => chooseRole(e.target.value)}>
          <option value="" disabled>{tr('Seçin')}</option>
          {view.roles.map((r) => <option key={r.code} value={r.code}>{r.name}</option>)}
        </select></label>
        <label>{whose === undefined ? tr('Ad (girişte kullanacak)') : tr('Günlükte görünecek adı')}<input value={name} required maxLength={40} autoComplete="off" onChange={(e) => setName(e.target.value)} /></label>
        {info && (
          <>
            {group(tr('Görebilecekleri'), false)}
            {group(tr('Yapabilecekleri'), true)}
            <div className="when">
              <label>{tr('Bitiş tarihi')}<input type="date" value={date} required onChange={(e) => setDate(e.target.value)} /></label>
              <label>{tr('Bitiş saati')}<input type="time" value={time} required onChange={(e) => setTime(e.target.value)} /></label>
            </div>
            <p className="meta">{tr('{0} erişimi en çok {1} gün olabilir. Süre dolunca erişim kendiliğinden kesilir.', info.name, info.maxDays)}</p>
          </>
        )}
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Önizle')}</button>
      </form>
      {member && (
        <div className="buttons">
          <button disabled={busy} onClick={() => onDone(member, true)}>{member.status === 'new' ? tr('Davet kodu al') : tr('Yeni davet kodu al')}</button>
          {member.status !== 'withdrawn' && !ending && <button disabled={busy} onClick={() => setEnding(true)}>{tr('Erişimi bitir')}</button>}
        </div>
      )}
      {member && member.status !== 'new' && <p className="meta">{tr('Yeni kod, kişinin eski şifresini ve açık oturumlarını geçersiz kılar.')}</p>}
      {member && ending && (
        <section className="banner" aria-label={tr('Erişimi bitirme onayı')}>
          <p>{tr('{0} ilk isteğinde günlükten çıkar. Daha önce gördükleri geri alınamaz.', member.name)}</p>
          <button disabled={busy} onClick={() => run(withdrawMember(member.id), () => onDone(member, false))}>{tr('Evet, bitir')}</button>
          <button disabled={busy} onClick={() => setEnding(false)}>{tr('Vazgeç')}</button>
        </section>
      )}
    </Sheet>
  );
}

function PreviewSheet({ input, result, fresh, onBack, onClose, save, onDone }: {
  input: MemberInput; result: Preview; fresh: boolean; onBack: () => void; onClose: () => void; save: () => Promise<unknown>; onDone: (invite: boolean) => void;
}) {
  const { busy, error, run } = useRun();
  return (
    <Sheet title={tr('{0} ne görecek?', input.name.trim())} onClose={onClose}>
      <p>{result.text}</p>
      <ul className="stages">
        {result.lines.map((l) => (
          <li key={l.title} className={l.shared ? 'done' : 'off'}><span aria-hidden="true" className="mark">{l.shared ? '✓' : '–'}</span>
            <span><strong>{l.title}: {l.answer}</strong> {l.shared && <span className="meta">{l.text}</span>}</span></li>
        ))}
      </ul>
      {error && <p role="alert" className="banner">{error}</p>}
      <button className="primary" disabled={busy} onClick={() => run(save(), () => onDone(fresh))}>{fresh ? tr('Kaydet ve davet kodu al') : tr('Kaydet')}</button>
      <button disabled={busy} onClick={onBack}>{tr('Geri dön, değiştir')}</button>
    </Sheet>
  );
}
