import { useEffect, useRef, useState, type FormEvent } from 'react';
import { SignedOut } from './api';
import {
  book, cancelAppointment, fetchAppointments, fetchProfessionals, fetchShared, joinCall, previewSharing, share, stopSharing,
  type Appointment, type AppointmentsView, type Call, type OpenView, type Professional, type Shared, type SharingInput, type Visit,
} from './appointmentsApi';
import { Row, Rows, Sheet, useRun } from './careParts';
import { newId } from './EntryForm';
import { formatDateTime, formatDay, formatShortDay, formatTime, turkeyDay } from './format';
import { dial } from './help';
import { tr } from './i18n';
import { VideoCall } from './VideoCall';

const LANGUAGES = (): Record<string, string> => ({ tr: tr('Türkçe'), en: tr('İngilizce') });
const MAX_REASON = 500;
const MAX_PAST = 3;

type Open = { kind: 'book' } | { kind: 'details'; id: string } | { kind: 'call'; appointment: Appointment; call: Call };

interface Props { loads: number; onOpen: (open: boolean) => void; onSignedOut: () => void }

/** Bakım'daki "Uzman görüşmesi" kartı. Sunucuda kapalıysa hiç görünmez. */
export function AppointmentsPanel({ loads, onOpen, onSignedOut }: Props) {
  const [view, setView] = useState<AppointmentsView>();
  const [failed, setFailed] = useState(false);
  const [open, setOpen] = useState<Open>();
  const [notice, setNotice] = useState<string>();
  const [retries, setRetries] = useState(0);
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;

  useEffect(() => {
    const abort = new AbortController();
    fetchAppointments(abort.signal).then(
      (next) => { if (!abort.signal.aborted) { setView(next); setFailed(false); } },
      (e) => {
        if (abort.signal.aborted) return;
        if (e instanceof SignedOut) signedOut.current();
        else setFailed(true);
      },
    );
    return () => abort.abort();
  }, [loads, retries]);

  const show = (next?: Open) => { setOpen(next); onOpen(!!next); };
  const reload = () => setRetries((n) => n + 1);
  // Kapatınca da yenilenir: sonucu doğrulanamayan istek sunucuya ulaşmış olabilir.
  const close = (text?: string) => { show(); setNotice(text); reload(); };
  // Bölümün açık olup olmadığı bilinmeden hata da gösterilmez.
  if (!view?.enabled) return null;
  const { appointments } = view;
  const ahead = appointments.filter((a) => a.state === 'upcoming' || a.state === 'joinable');
  const past = appointments.filter((a) => !ahead.includes(a)).slice(0, MAX_PAST);
  const details = open?.kind === 'details' ? appointments.find((a) => a.id === open.id) : undefined;
  const row = (a: Appointment) => (
    <Row key={a.id} onClick={() => { setNotice(undefined); show({ kind: 'details', id: a.id }); }} title={a.professional.name} about={`${a.professional.kindName} · ${visitName(a.visit)}`} value={formatDateTime(a.startsAt)}
      status={a.state === 'joinable' ? tr('Katılabilirsiniz') : a.state === 'cancelled' ? tr('İptal edildi') : a.state === 'past' ? tr('Geçti') : undefined} urgent={a.state === 'joinable'} />
  );
  return (
    <section className="panel care-panel" aria-label={tr('Uzman görüşmesi')}>
      <div className="panel-top"><h2>{tr('Uzman görüşmesi')}</h2>{view.mayBook && <button onClick={() => { setNotice(undefined); show({ kind: 'book' }); }}>{tr('Randevu al')}</button>}</div>
      <Emergency view={view} />
      {view.sample && <SampleNote />}
      {failed && <p role="alert" className="banner">{tr('Randevular yenilenemedi.')}{' '}<button onClick={reload}>{tr('Yeniden dene')}</button></p>}
      {notice && <p role="status" className="banner">{notice}</p>}
      {!ahead.length && <p className="meta">{tr('Diyabetle ilgilenen doktor, hemşire ve diyetisyenle görüntülü veya yüz yüze görüşmek için saat seçin. Hangi kayıtları göreceğine siz karar verirsiniz.')}</p>}
      {view.needsPlan && <NeedsPlan />}
      <Rows>{ahead.map(row)}</Rows>
      {past.length > 0 && <><h3>{tr('Önceki randevular')}</h3><Rows>{past.map(row)}</Rows></>}

      {open?.kind === 'book' && <Sheet title={tr('Randevu al')} onClose={() => close()}><BookingSteps view={view} onDone={close} /></Sheet>}
      {details && <Sheet title={details.professional.name} onClose={() => close()}>
        <Details view={view} appointment={details} reload={reload} onDone={close} onCall={(call) => show({ kind: 'call', appointment: details, call })} />
      </Sheet>}
      {open?.kind === 'call' && <CallWindow><VideoCall call={open.call} who={open.appointment.professional.name} onLeft={close} /></CallWindow>}
    </section>
  );
}

const visitName = (visit: Visit) => (visit === 'online' ? tr('Görüntülü görüşme') : tr('Yüz yüze'));

const NeedsPlan = () => <p className="meta">{tr('Yeni görüntülü randevu bireysel ve aile paketindedir. Yüz yüze randevu ve alınmış randevular paketten bağımsızdır.')}</p>;

const SampleNote = () => <p className="banner">{tr('Örnek bölüm: uzmanlar ve saatler uydurmadır, randevu kimseye gitmez, karşınıza kimse çıkmaz.')}</p>;

const Emergency = ({ view }: { view: OpenView }) => <p className="emergency-note"><strong>{tr('Acil durumda önce 112.')}</strong> {view.emergency} <a href="tel:112">{tr('112\'yi ara')}</a></p>;

/** Görüşme sürerken yanlışlıkla Esc ile kapanmaz. */
function CallWindow({ children }: { children: React.ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current!;
    if (dialog.showModal) dialog.showModal();
    else dialog.setAttribute('open', '');
  }, []);
  return <dialog ref={ref} className="call-window" aria-label={tr('Görüntülü görüşme')} onCancel={(e) => e.preventDefault()}>{children}</dialog>;
}

function BookingSteps({ view, onDone }: { view: OpenView; onDone: (notice: string) => void }) {
  // Paket yalnız görüntülü görüşmeyi kapatır.
  const [visit, setVisit] = useState<Visit>(view.needsPlan ? 'inPerson' : 'online');
  const locked = visit === 'online' && view.needsPlan;
  const [list, setList] = useState<Professional[]>();
  const [failure, setFailure] = useState<string>();
  const [tries, setTries] = useState(0);
  const [kind, setKind] = useState<string>();
  const [person, setPerson] = useState<Professional>();
  const [slot, setSlot] = useState<string>();
  useEffect(() => {
    if (locked) return;
    let alive = true;
    setFailure(undefined);
    fetchProfessionals(visit).then((next) => {
      if (!alive) return;
      setList(next);
      setPerson((old) => next.find((p) => p.id === old?.id));
    }, (e: Error) => { if (alive) setFailure(e.message); });
    return () => { alive = false; };
  }, [tries, visit, locked]);
  const choose = (next: Visit) => { if (next !== visit) { setVisit(next); setList(undefined); setFailure(undefined); setKind(undefined); } };

  if (person && slot) return <Confirm view={view} visit={visit} person={person} slot={slot} onBack={() => { setSlot(undefined); setTries((n) => n + 1); }} onDone={onDone} />;
  if (person) return <Profile view={view} visit={visit} person={person} onBack={() => setPerson(undefined)} onSlot={setSlot} />;
  return (
    <>
      <Emergency view={view} />
      {view.sample && <SampleNote />}
      <div className="chips" role="group" aria-label={tr('Görüşme türü')}>
        {(['online', 'inPerson'] as const).map((v) => <button key={v} aria-pressed={visit === v} onClick={() => choose(v)}>{visitName(v)}</button>)}
      </div>
      {locked && <NeedsPlan />}
      {visit === 'inPerson' && <p className="meta">{tr("Özel hastane ve merkezler listelenir. Devlet hastanesi randevusu MHRS'den alınır.")} <a className="out" href="https://www.mhrs.gov.tr/" target="_blank" rel="noopener noreferrer">{tr("MHRS'yi aç")}</a></p>}
      {failure && <p role="alert" className="banner">{failure}{' '}<button onClick={() => setTries((n) => n + 1)}>{tr('Yeniden dene')}</button></p>}
      {!list && !failure && !locked && <p role="status">{tr('Yükleniyor…')}</p>}
      {list && (
        <>
          <div className="chips" role="group" aria-label={tr('Meslek')}>
            <button aria-pressed={!kind} onClick={() => setKind(undefined)}>{tr('Hepsi')}</button>
            {view.kinds.filter((k) => list.some((p) => p.kind === k.code)).map((k) => <button key={k.code} aria-pressed={kind === k.code} onClick={() => setKind(k.code)}>{k.name}</button>)}
          </div>
          <Rows>
            {list.filter((p) => !kind || p.kind === kind).map((p) => (
              <Row key={p.id} onClick={() => setPerson(p)} title={p.name} about={[p.kindName, p.specialty, visit === 'inPerson' && p.institution?.name].filter(Boolean).join(' · ')} value={p.slots?.length ? formatDateTime(p.slots[0]) : undefined}
                status={p.slots?.length ? tr('İlk boş saat') : tr('Boş saat yok')} />
            ))}
          </Rows>
        </>
      )}
    </>
  );
}

function Profile({ view, visit, person, onBack, onSlot }: { view: OpenView; visit: Visit; person: Professional; onBack: () => void; onSlot: (slot: string) => void }) {
  const slots = person.slots ?? [];
  const days = [...new Set(slots.map(turkeyDay))];
  const [day, setDay] = useState(days[0]);
  return (
    <>
      <div><h3>{person.name}</h3><p className="meta">{person.kindName} · {person.specialty}</p></div>
      {view.sample && <SampleNote />}
      {person.about && <p>{person.about}</p>}
      <dl className="fields">
        <div><dt className="meta">{tr('Diller')}</dt><dd>{person.languages.map((l) => LANGUAGES()[l] ?? l).join(', ')}</dd></div>
        <div><dt className="meta">{tr('Görüşme')}</dt><dd>{visit === 'online' ? tr('Görüntülü, {0} dakika', person.minutes) : tr('Yüz yüze, {0} dakika', person.minutes)}</dd></div>
        <Institution person={person} sample={view.sample} full={visit === 'inPerson'} />
      </dl>
      {!days.length ? <p className="meta">{tr('Önümüzdeki 14 günde boş saat yok.')}</p> : (
        <>
          <div className="chips" role="group" aria-label={tr('Gün')}>
            {days.map((d) => <button key={d} aria-pressed={d === day} onClick={() => setDay(d)}>{formatShortDay(d)}, {formatDay(d).split(', ')[1]}</button>)}
          </div>
          <div className="chips" role="group" aria-label={tr('Boş saatler')}>
            {slots.filter((s) => turkeyDay(s) === day).map((s) => <button key={s} onClick={() => onSlot(s)}>{formatTime(s)}</button>)}
          </div>
          <p className="meta">{tr('Saatler Türkiye saatidir.')}</p>
        </>
      )}
      <button onClick={onBack}>{tr('Başka uzman seç')}</button>
    </>
  );
}

/** Görüntülü görüşmede yalnız uzmanın çalıştığı yerin adı; adres orada muayene olacakmış gibi durmasın. */
function Institution({ person: { institution: at }, sample, full }: { person: Professional; sample: boolean; full: boolean }) {
  if (!at) return null;
  return (
    <>
      <div><dt className="meta">{tr('Kurum')}</dt><dd>{at.name}</dd></div>
      {full && <div><dt className="meta">{tr('Adres')}</dt><dd>{at.address}</dd></div>}
      {full && <div><dt className="meta">{tr('Telefon')}</dt><dd>{sample ? at.phone : <a href={dial(at.phone)}>{at.phone}</a>}</dd></div>}
    </>
  );
}

function Confirm({ view, visit, person, slot, onBack, onDone }: { view: OpenView; visit: Visit; person: Professional; slot: string; onBack: () => void; onDone: (notice: string) => void }) {
  // Yanıtı kaybolan istek aynı kimlikle yinelenir.
  const [id] = useState(newId);
  const online = visit === 'online';
  const [reason, setReason] = useState('');
  const [sharing, setSharing] = useState<SharingInput>(() => nothing(view));
  const [informed, setInformed] = useState(false);
  const [notEmergency, setNotEmergency] = useState(false);
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (sharing.parts.length && !sharing.consent) return setError(MISSING_CONSENT());
    run(book(id, { professional: person.id, visit, startsAt: slot, reason: reason.trim() || undefined, informed, notEmergency, version: view.notice.version, sharing: sharing.parts.length ? sharing : undefined }),
      () => onDone(tr('Randevu alındı: {0}, {1}.', person.name, formatDateTime(slot))));
  };
  return (
    <form onSubmit={submit}>
      <div><h3>{person.name}</h3><p>{online ? tr('{0}, {1} dakika, görüntülü görüşme', formatDateTime(slot), person.minutes) : tr('{0}, {1} dakika, yüz yüze', formatDateTime(slot), person.minutes)}</p>
        {!online && person.institution && <p>{person.institution.name}, {person.institution.address}</p>}</div>
      <Emergency view={view} />
      <label>{tr('Ne konuşmak istiyorsunuz? (isteğe bağlı)')}<textarea rows={3} maxLength={MAX_REASON} value={reason} onChange={(e) => setReason(e.target.value)} /></label>
      <SharingFields view={view} person={person.name} value={sharing} onChange={(next) => { setSharing(next); setError(undefined); }} />
      <section aria-label={tr('Görüşmeden önce bilin')}><h3>{tr('Görüşmeden önce bilin')}</h3><ul className="notes">{(online ? view.notice.lines : view.notice.inPerson).map((l) => <li key={l}>{l}</li>)}</ul></section>
      <label className="tick"><input type="checkbox" required checked={notEmergency} onChange={(e) => setNotEmergency(e.target.checked)} />{tr('Durum acil değil')}</label>
      <label className="tick"><input type="checkbox" required checked={informed} onChange={(e) => setInformed(e.target.checked)} />{online ? tr('Bilgilendirmeyi okudum, uzaktan görüşmeyi kabul ediyorum') : tr('Bilgilendirmeyi okudum')}</label>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Randevuyu al')}</button>
      <button type="button" disabled={busy} onClick={onBack}>{tr('Başka saat seç')}</button>
    </form>
  );
}

const MISSING_CONSENT = () => tr('Seçtiğiniz kayıtların gösterilmesini onaylayın veya hiçbirini seçmeyin.');
/** Hiçbir kayıt kendiliğinden seçili gelmez; en kısa dönem ve süre önerilir. */
const nothing = (view: OpenView): SharingInput => ({ parts: [], days: view.days[0], keep: view.keeps[0].code, consent: false });

function SharingFields({ view, person, value, onChange }: { view: OpenView; person: string; value: SharingInput; onChange: (next: SharingInput) => void }) {
  const [preview, setPreview] = useState<Shared>();
  const { busy, error, run } = useRun();
  const [asked, setAsked] = useState(false);
  // Seçim değişince eski onay da eski önizleme de geçmez.
  const change = (next: Partial<SharingInput>) => { setPreview(undefined); onChange({ ...value, ...next, consent: false }); };
  const look = () => {
    setAsked(true);
    const chosen = value;
    run(previewSharing(chosen).then((next) => { setPreview(next); }), () => setAsked(false));
  };
  return (
    <fieldset className="share-fields">
      <legend>{tr('Hangi kayıtları görsün?')}</legend>
      <p className="meta">{tr('Seçmezseniz hiçbir kayıt gösterilmez. Randevudan sonra da değiştirebilir, istediğiniz an durdurabilirsiniz.')}</p>
      {view.parts.map((p) => (
        <label key={p.code} className="tick"><input type="checkbox" disabled={!p.allowed} checked={value.parts.includes(p.code)}
          onChange={(e) => change({ parts: e.target.checked ? [...value.parts, p.code] : value.parts.filter((c) => c !== p.code) })} />
          <span>{p.name}<span className="meta"> {p.allowed ? p.description : tr('Bu kayıtlar sizinle paylaşılmadığı için seçilemez.')}</span></span></label>
      ))}
      {value.parts.length > 0 && (
        <>
          <label>{tr('Kayıtların dönemi')}<select value={value.days} onChange={(e) => change({ days: Number(e.target.value) })}>{view.days.map((d) => <option key={d} value={d}>{tr('Son {0} gün', d)}</option>)}</select></label>
          <label>{tr('Ne zaman kapansın?')}<select value={value.keep} onChange={(e) => change({ keep: e.target.value })}>{view.keeps.map((k) => <option key={k.code} value={k.code}>{k.name}</option>)}</select></label>
          <p className="meta">{tr('Kayıtlar randevudan 1 gün önce görünür olur ve o andaki hâliyle gösterilir.')}</p>
          <button type="button" disabled={busy && asked} onClick={look}>{tr('Uzmanın göreceğine bak')}</button>
          {error && <p role="alert" className="banner">{error}</p>}
          {preview && <Sections shared={preview} />}
          <label className="tick"><input type="checkbox" checked={value.consent} onChange={(e) => onChange({ ...value, consent: e.target.checked })} />
            {tr('Seçtiğim sağlık kayıtlarının {0} tarafından, seçtiğim süre boyunca görülmesine açık rıza veriyorum', person)}</label>
        </>
      )}
    </fieldset>
  );
}

function Sections({ shared }: { shared: Shared }) {
  return (
    <section className="shared-records" aria-label={tr('Uzmanın göreceği kayıtlar')}>
      {shared.sections.map((s) => <div key={s.title}><h4>{s.title}</h4><ul>{s.lines.map((l, i) => <li key={i}>{l}</li>)}</ul></div>)}
      {!shared.sections.length && <p className="meta">{tr('Seçilen dönemde gösterilecek kayıt yok.')}</p>}
    </section>
  );
}

function Details({ view, appointment: a, reload, onDone, onCall }: { view: OpenView; appointment: Appointment; reload: () => void; onDone: (notice: string) => void; onCall: (call: Call) => void }) {
  const [asking, setAsking] = useState<'cancel' | 'join'>();
  const [changing, setChanging] = useState<SharingInput>();
  const [shared, setShared] = useState<Shared>();
  const [notice, setNotice] = useState<string>();
  const { busy, error, setError, run: start } = useRun();
  const [working, setWorking] = useState(false);
  const run = (action: Promise<unknown>, done: () => void) => { setNotice(undefined); setWorking(true); start(action.finally(() => setWorking(false)), done); };
  const waiting = busy && working;
  const { sharing } = a;
  const ahead = a.state === 'upcoming' || a.state === 'joinable';
  const live = sharing && !sharing.ended;
  const changed = (text: string) => { setChanging(undefined); setShared(undefined); setNotice(text); reload(); };
  return (
    <>
      <dl className="fields">
        <div><dt className="meta">{tr('Zaman')}</dt><dd>{formatDateTime(a.startsAt)} – {formatTime(a.endsAt)}</dd></div>
        <div><dt className="meta">{tr('Uzman')}</dt><dd>{a.professional.kindName}, {a.professional.specialty}</dd></div>
        <div><dt className="meta">{tr('Görüşme')}</dt><dd>{visitName(a.visit)}</dd></div>
        <Institution person={a.professional} sample={view.sample} full={a.visit === 'inPerson'} />
        <div><dt className="meta">{tr('Randevuyu alan')}</dt><dd>{a.bookedBy}</dd></div>
        {a.reason && <div><dt className="meta">{tr('Konu')}</dt><dd>{a.reason}</dd></div>}
      </dl>
      {a.state === 'cancelled' && <p className="banner">{tr('Bu randevu iptal edildi.')}</p>}
      {view.sample && <SampleNote />}
      {notice && <p role="status" className="banner">{notice}</p>}
      {error && <p role="alert" className="banner">{error}</p>}

      {a.state === 'upcoming' && a.joinFrom && <p>{tr('Katılma düğmesi {0} saatinde açılır.', formatDateTime(a.joinFrom))}</p>}
      {a.state === 'joinable' && asking !== 'join' && <button className="primary" onClick={() => { setError(undefined); setAsking('join'); }}>{tr('Görüşmeye katıl')}</button>}
      {a.state === 'joinable' && asking === 'join' && (
        <section className="panel share-state" aria-label={tr('Katılmadan önce')}>
          <h3>{tr('Katılmadan önce')}</h3>
          <Emergency view={view} />
          <ul className="notes">
            <li>{tr('Kamera ve mikrofonunuz açılır; görüşme sırasında kapatabilirsiniz.')}</li>
            <li>{tr('Görüşme kaydedilmez. Yanınızda başka biri varsa uzmana söyleyin.')}</li>
          </ul>
          <div className="buttons">
            <button className="primary" disabled={waiting} onClick={() => { let call: Call; run(joinCall(a.id).then((next) => { call = next; }), () => onCall(call)); }}>{tr('Acil değil, katıl')}</button>
            <button disabled={waiting} onClick={() => setAsking(undefined)}>{tr('Vazgeç')}</button>
          </div>
        </section>
      )}

      <section className="share-state" aria-label={tr('Kayıt paylaşımı')}>
        <h3>{tr('Kayıt paylaşımı')}</h3>
        {!sharing && <p>{tr('Hiçbir kayıt paylaşılmıyor.')}</p>}
        {sharing?.ended && <p>{tr('Paylaşım bitti. Uzman artık hiçbir kaydı göremez.')}</p>}
        {live && <p>{tr('{0} (son {1} gün).', sharing.names.join(', '), sharing.days)}{' '}{sharing.open ? tr('Uzman şu anda görebilir, {0} zamanında kapanır.', formatDateTime(sharing.until)) : tr('{0} ile {1} arasında görünür.', formatDateTime(sharing.opensAt), formatDateTime(sharing.until))}</p>}
        {live && <p className="meta">{tr('Rızayı veren: {0}', sharing.givenBy)}</p>}
        {shared && <Sections shared={shared} />}
        {!changing && (
          <div className="buttons">
            {live && sharing.open && !shared && <button disabled={waiting} onClick={() => run(fetchShared(a.id).then(setShared), () => {})}>{tr('Şu anda gördüklerine bak')}</button>}
            {view.mayBook && ahead && <button disabled={waiting} onClick={() => setChanging(live ? { parts: sharing.parts, days: sharing.days, keep: sharing.keep, consent: false } : nothing(view))}>{live ? tr('Paylaşımı değiştir') : tr('Kayıt paylaş')}</button>}
            {view.mayBook && live && <button disabled={waiting} onClick={() => run(stopSharing(a.id), () => changed(tr('Paylaşım durdu.')))}>{tr('Paylaşımı durdur')}</button>}
          </div>
        )}
        {changing && (
          <form onSubmit={(e) => {
            e.preventDefault();
            if (!changing.parts.length) return setError(tr('En az bir kayıt seçin. Paylaşmak istemiyorsanız vazgeçin veya paylaşımı durdurun.'));
            if (!changing.consent) return setError(MISSING_CONSENT());
            run(share(a.id, changing), () => changed(tr('Paylaşım kaydedildi.')));
          }}>
            <SharingFields view={view} person={a.professional.name} value={changing} onChange={(next) => { setChanging(next); setError(undefined); }} />
            <button type="submit" className="primary" disabled={waiting}>{tr('Paylaşımı kaydet')}</button>
            <button type="button" disabled={waiting} onClick={() => setChanging(undefined)}>{tr('Vazgeç')}</button>
          </form>
        )}
      </section>

      {view.mayBook && ahead && Date.parse(view.now) < Date.parse(a.startsAt) && (asking === 'cancel' ? (
        <section className="banner" aria-label={tr('İptal onayı')}>
          <p>{tr('Saat başkasına açılır ve kayıt paylaşımı biter.')}</p>
          <button disabled={waiting} onClick={() => run(cancelAppointment(a.id), () => onDone(tr('Randevu iptal edildi.')))}>{tr('Evet, iptal et')}</button>
          <button disabled={waiting} onClick={() => setAsking(undefined)}>{tr('Hayır, kalsın')}</button>
        </section>
      ) : <button onClick={() => setAsking('cancel')}>{tr('Randevuyu iptal et')}</button>)}
    </>
  );
}
