import { useEffect, useRef, useState, type FormEvent } from 'react';
import { SignedOut, signOut } from './api';
import { Sheet, useRun } from './CareForms';
import { newId } from './EntryForm';
import { formatDateTime, formatTime, turkeyDay } from './format';
import { Icon } from './Icon';
import type { Me, Permission } from './me';
import { fetchLog, fetchMembers, inviteMember, nameOwner, previewMember, saveMember, withdrawMember, type Invite, type Line, type Member, type MemberInput, type MembersView, type PermissionInfo, type Preview } from './shareApi';

const STATUS: Record<Member['status'], string> = {
  new: 'Davet edilmedi', invited: 'Davet bekliyor', active: 'Erişimi var', ending: 'Yakında bitiyor, izinleri gözden geçirin', ended: 'Süresi doldu, erişim yok', withdrawn: 'Erişim bitirildi',
};

/** Kişiler, izinler, davet ve erişim geçmişi. */
export function Sharing({ me, onSignedOut = () => {} }: { me?: Me; onSignedOut?: () => void }) {
  const [view, setView] = useState<MembersView>();
  const [error, setError] = useState<string>();
  const [form, setForm] = useState<{ member?: Member } | { name: true }>();
  const [invite, setInvite] = useState<{ name: string; invite: Invite }>();
  const [log, setLog] = useState<{ days: number; lines: Line[] }>();
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;

  const fail = (e: Error) => { if (e instanceof SignedOut) signedOut.current(); else setError(e.message); };
  const load = () => { setError(undefined); fetchMembers().then(setView, fail); };
  useEffect(load, []);
  const showInvite = (member: { id: string; name: string }) => inviteMember(member.id).then((i) => { setInvite({ name: member.name, invite: i }); load(); }, (e) => { load(); fail(e); });

  return (
    <main className="care">
      <div className="top">
        <h1>Paylaşım</h1>
        <button onClick={() => signOut().then(onSignedOut, () => setError('Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.'))}>Çıkış yap</button>
      </div>
      {error && <div role="alert" className="banner">{error} <button onClick={load}>Yenile</button></div>}
      {!view && !error && <p role="status">Yükleniyor…</p>}
      {view && (
        <>
          <section className="panel care-panel" aria-label="Kişiler">
            <div className="panel-top"><h2>Kişiler</h2><button onClick={() => setForm({})}>Kişi ekle</button></div>
            <ul className="care-rows">
              <li>
                <div className="care-row"><span><strong>{view.ownerName}</strong><span className="meta">Günlük sahibi, her şeyi görür</span></span>
                  {me?.owner && <button onClick={() => setForm({ name: true })}>Adı değiştir</button>}</div>
              </li>
              {view.members.map((m) => (
                <li key={m.id}>
                  <button className="care-row" disabled={!m.editable} onClick={() => setForm({ member: m })}>
                    <span><strong>{m.name}</strong><span className="meta">{m.roleName} · {m.status === 'withdrawn' ? STATUS.withdrawn : `${formatDateTime(m.until)} zamanına kadar`}</span></span>
                    <span className="end">{m.status !== 'withdrawn' && <span className={m.status === 'active' ? 'meta' : 'tag'}>{STATUS[m.status]}</span>}</span>
                    {m.editable && <Icon name="next" size={18} />}
                  </button>
                </li>
              ))}
            </ul>
            <p className="meta">Her kişi kendi şifresini belirler. İzinler yaşa göre kendiliğinden genişlemez; süre dolunca yeniden değerlendirirsiniz.</p>
          </section>
          <section className="panel care-panel" aria-label="Erişim geçmişi">
            <div className="panel-top"><h2>Erişim geçmişi</h2><button onClick={() => fetchLog().then(setLog, fail)}>{log ? 'Yenile' : 'Göster'}</button></div>
            {log && (
              <>
                <ul className="log">{log.lines.map((l, i) => <li key={i}><span className="meta">{formatDateTime(l.at)}</span> <strong>{l.person}</strong> {l.text}</li>)}</ul>
                <p className="meta">Aynı saat içindeki tekrarlar tek satırdır. Satırlar {log.days} gün saklanır, şeker veya doz değeri içermez.</p>
              </>
            )}
          </section>
        </>
      )}
      {form && view && ('name' in form ? <OwnerName name={view.ownerName} onClose={() => setForm(undefined)} onDone={() => { setForm(undefined); load(); }} />
        : <MemberForm view={view} member={form.member} onClose={() => { setForm(undefined); load(); }}
          onDone={(member, ask) => { setForm(undefined); if (ask) showInvite(member); else load(); }} />)}
      {invite && (
        <Sheet title={`${invite.name} için davet kodu`} onClose={() => setInvite(undefined)}>
          <p className="big code">{invite.invite.code}</p>
          <p>Bu kodu yalnız {invite.name} ile paylaşın. {formatDateTime(invite.invite.validUntil)} zamanına kadar, bir kez kullanılır ve bir daha gösterilmez.</p>
          <p>Giriş ekranında "Davet kodum var"ı seçip kodu ve kendi belirleyeceği şifreyi yazacak. Sonraki girişlerde adını ({invite.name}) ve şifresini kullanacak.</p>
          <p className="meta">Sunucu evdeki bilgisayardaysa kişi yalnız aynı ağdayken bağlanabilir.</p>
        </Sheet>
      )}
    </main>
  );
}

function OwnerName({ name, onClose, onDone }: { name: string; onClose: () => void; onDone: () => void }) {
  const [value, setValue] = useState(name);
  const { busy, error, run } = useRun();
  return (
    <Sheet title="Görünen adınız" onClose={onClose}>
      <form onSubmit={(e) => { e.preventDefault(); run(nameOwner(value), onDone); }}>
        <label>Ad<input value={value} required maxLength={40} onChange={(e) => setValue(e.target.value)} /></label>
        <p className="meta">Bakım görevlerinde ve erişim geçmişinde bu ad görünür.</p>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>Kaydet</button>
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
    if (!role) return setError('Rol seçin.');
    if (!permissions.length) return setError('En az bir izin seçin.');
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
    <Sheet title={member ? member.name : 'Kişi ekle'} onClose={onClose}>
      <form onSubmit={submit}>
        <label>Rol<select value={role} required onChange={(e) => chooseRole(e.target.value)}>
          <option value="" disabled>Seçin</option>
          {view.roles.map((r) => <option key={r.code} value={r.code}>{r.name}</option>)}
        </select></label>
        <label>Ad (girişte kullanacak)<input value={name} required maxLength={40} autoComplete="off" onChange={(e) => setName(e.target.value)} /></label>
        {info && (
          <>
            {group('Görebilecekleri', false)}
            {group('Yapabilecekleri', true)}
            <div className="when">
              <label>Bitiş tarihi<input type="date" value={date} required onChange={(e) => setDate(e.target.value)} /></label>
              <label>Bitiş saati<input type="time" value={time} required onChange={(e) => setTime(e.target.value)} /></label>
            </div>
            <p className="meta">{info.name} erişimi en çok {info.maxDays} gün olabilir. Süre dolunca erişim kendiliğinden kesilir.</p>
          </>
        )}
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>Önizle</button>
      </form>
      {member && (
        <div className="buttons">
          <button disabled={busy} onClick={() => onDone(member, true)}>{member.status === 'new' ? 'Davet kodu al' : 'Yeni davet kodu al'}</button>
          {member.status !== 'withdrawn' && !ending && <button disabled={busy} onClick={() => setEnding(true)}>Erişimi bitir</button>}
        </div>
      )}
      {member && member.status !== 'new' && <p className="meta">Yeni kod, kişinin eski şifresini ve açık oturumlarını geçersiz kılar.</p>}
      {member && ending && (
        <section className="banner" aria-label="Erişimi bitirme onayı">
          <p>{member.name} ilk isteğinde günlükten çıkar. Daha önce gördükleri geri alınamaz.</p>
          <button disabled={busy} onClick={() => run(withdrawMember(member.id), () => onDone(member, false))}>Evet, bitir</button>
          <button disabled={busy} onClick={() => setEnding(false)}>Vazgeç</button>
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
    <Sheet title={`${input.name.trim()} ne görecek?`} onClose={onClose}>
      <p>{result.text}</p>
      <ul className="stages">
        {result.lines.map((l) => (
          <li key={l.title} className={l.shared ? 'done' : 'off'}><span aria-hidden="true" className="mark">{l.shared ? '✓' : '–'}</span>
            <span><strong>{l.title}: {l.answer}</strong> {l.shared && <span className="meta">{l.text}</span>}</span></li>
        ))}
      </ul>
      {error && <p role="alert" className="banner">{error}</p>}
      <button className="primary" disabled={busy} onClick={() => run(save(), () => onDone(fresh))}>{fresh ? 'Kaydet ve davet kodu al' : 'Kaydet'}</button>
      <button disabled={busy} onClick={onBack}>Geri dön, değiştir</button>
    </Sheet>
  );
}
