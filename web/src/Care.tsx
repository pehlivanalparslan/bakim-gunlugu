import { useEffect, useRef, useState, type ReactNode } from 'react';
import { signOut, SignedOut } from './api';
import { AppointmentsPanel } from './Appointments';
import { AdviceBox, CareForm, type FormRequest } from './CareForms';
import { fetchCare, ITEMS, PLACES, ROLES, SITES, TESTS, type CareRecord, type CareView, type Status, type Supply } from './careApi';
import { Panel, Row, Rows } from './careParts';
import { NotesPanel, TripsPanel } from './DailyPanels';
import { formatDateTime, formatDay, formatNumber, formatPercent } from './format';
import { HealthPanels } from './Health';
import { Icon } from './Icon';
import { LoopPanel } from './LoopSetup';
import { useMay, useOwner } from './me';
import { newest } from './newest';
import { useAutoRefresh } from './useAutoRefresh';
import { tr } from './i18n';

const HIDDEN = () => ({ care: tr('bakım kayıtları'), card: tr('okul ve acil durum kartı') });
const DEVICE_STATUS = (): Record<Status, string> => ({ ok: tr('Süresi var'), soon: tr('24 saat içinde değişmeli'), due: tr('Değişim zamanı geçti'), unrecorded: tr('Kayıt yok') });
const SUPPLY_STATUS = (): Record<Supply['status'], string> => ({ ok: '', low: tr('Azaldı'), out: tr('Bitti'), expiring: tr('Tarihi yaklaşıyor'), expired: tr('Tarihi geçti') });
const CHECKUP_STATUS = (): Record<Status, string> => ({ ok: '', soon: tr('30 gün içinde'), due: tr('Zamanı geldi'), unrecorded: tr('Kayıt yok') });
const shortDay = (day: string) => formatDay(day).split(',')[0];

/** Cihaz değişimi, malzeme, hastalık günü, egzersiz, kontroller ve acil durum kartı. */
export function Care({ personal = false, onSignedOut = () => {} }: { personal?: boolean; onSignedOut?: () => void }) {
  const [view, setView] = useState<CareView>();
  const [failed, setFailed] = useState(false);
  const [leaveFailed, setLeaveFailed] = useState(false);
  const [form, setForm] = useState<FormRequest>();
  const [notice, setNotice] = useState<string>();
  const [healthOpen, setHealthOpen] = useState(false);
  const [appointmentOpen, setAppointmentOpen] = useState(false);
  const [loads, setLoads] = useState(0);
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const load = useRef(() => {});

  useEffect(() => {
    const abort = new AbortController();
    const start = newest();
    load.current = () => {
      const fresh = start();
      return fetchCare(abort.signal).then(
        (next) => { if (!abort.signal.aborted && fresh()) { setView(next); setFailed(false); setLoads((n) => n + 1); } },
        (e) => {
          if (abort.signal.aborted || !fresh()) return;
          if (e instanceof SignedOut) signedOut.current();
          else setFailed(true);
        },
      );
    };
    load.current();
    return () => abort.abort();
  }, []);
  useAutoRefresh(personal, !!form || healthOpen || appointmentOpen, () => load.current(), onSignedOut);

  const ask = (request: FormRequest) => { setNotice(undefined); setForm(request); };

  return (
    <main className="care">
      <div className="top">
        <h1>{tr('Bakım')}</h1>
        {personal && <button onClick={() => signOut().then(onSignedOut, () => setLeaveFailed(true))}>{tr('Çıkış yap')}</button>}
      </div>
      {leaveFailed && <p role="alert" className="banner">{tr('Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.')}</p>}
      {failed && (
        <div role="alert" className="banner">
          {tr('Veri alınamadı.')}{view && tr(' Aşağıdakiler {0} durumudur.', formatDateTime(view.now))} <button onClick={() => load.current()}>{tr('Yeniden dene')}</button>
        </div>
      )}
      {!view && !failed && <p role="status">{tr('Yükleniyor…')}</p>}
      {notice && <p role="status" className="banner">{notice}</p>}
      {view && (
        <Sections view={view} personal={personal} ask={ask} reload={() => load.current()}
          loop={<LoopPanel loads={loads} onChanged={() => load.current()} onSignedOut={onSignedOut} />}
          appointments={<AppointmentsPanel loads={loads} onOpen={setAppointmentOpen} onSignedOut={onSignedOut} />}>
          <HealthPanels personal={personal} loads={loads} onOpen={(open) => { setHealthOpen(open); if (open) setNotice(undefined); }} onSignedOut={onSignedOut}
            onDone={(text) => { setNotice(text); load.current(); }} />
        </Sections>
      )}
      {form && view && (
        <CareForm request={form} view={view} personal={personal} onClose={() => setForm(undefined)}
          onDone={(text) => { setForm(undefined); setNotice(text); load.current(); }} />
      )}
    </main>
  );
}

function Sections({ view, personal, ask, reload, loop, appointments, children }: { view: CareView; personal: boolean; ask: (request: FormRequest) => void; reload: () => void; loop: ReactNode; appointments: ReactNode; children: ReactNode }) {
  const may = useMay();
  const write = may('write');
  const owner = useOwner();
  const record = (id?: string) => view.records.find((r) => r.id === id);
  // Örnek kayıtlar düzeltilemez; onların yerine yeni kayıt açılır.
  const edit = (r: CareRecord | undefined, otherwise: FormRequest) => write && ask(r?.editable ? { kind: r.kind, record: r } : otherwise);
  const { ketone } = view;
  const exercises = view.records.filter((r) => r.kind === 'exercise').slice(0, 3);
  const hypos = view.records.filter((r) => r.kind === 'hypo').slice(0, 3);
  const medicines = view.records.filter((r) => r.kind === 'medicine').slice(0, 3);
  const results = view.records.filter((r) => r.valuePercent !== undefined).slice(0, 4).reverse();
  return (
    <>
      {!personal && <p className="meta context">{tr('Sentetik örnek veri. Gerçek sağlık verisi girmeyin.')}</p>}
      {!view.hidden?.includes('care') && <section className="panel" aria-label={tr('Yapılacaklar')}>
        <h2>{tr('Yapılacaklar')}</h2>
        {view.todos.length ? <ul className="todos">{view.todos.map((t) => <li key={t.text} className={t.level}>{t.text}</li>)}</ul>
          : <p className="meta">{tr('Kayıtlarınıza göre bekleyen iş yok.')}</p>}
      </section>}
      {view.hidden && <p className="meta">{tr('Sizinle paylaşılmayanlar:')}{' '}{view.hidden.map((h) => HIDDEN()[h]).join(', ')}.</p>}
      <div className="care-grid">
        {!view.hidden?.includes('care') && <>
        <Panel title={tr('Sensör ve pompa')} action={tr('Değişim kaydet')} onAction={() => ask({ kind: 'change' })}>
          <Rows>
            {view.devices.map((d) => (
              <Row key={d.item} onClick={write ? () => edit(record(d.recordId), { kind: 'change', item: d.item }) : undefined} title={ITEMS()[d.item]}
                about={d.changedAt ? tr('{0} takıldı{1}', formatDateTime(d.changedAt), d.site ? ` · ${SITES()[d.site]}` : '') : tr('Değişimi kaydedince süresi izlenir')}
                value={d.dueAt && formatDateTime(d.dueAt)} status={DEVICE_STATUS()[d.status]} urgent={d.status === 'due' || d.status === 'soon'} />
            ))}
          </Rows>
          <h3>{tr('Vücut bölgeleri')}</h3>
          <p className="meta">{view.nextSite ? <>{tr('En uzun süredir dinlenen:')}{' '}<strong>{SITES()[view.nextSite]}</strong></> : tr('Takılan yeri yazınca en uzun süredir dinlenen bölge burada görünür.')}</p>
          <ul className="sites">
            {view.sites.map((s) => <li key={s.site} className={s.site === view.nextSite ? 'next' : undefined}><strong>{SITES()[s.site]}</strong><span className="meta">{s.lastUsedAt ? shortDay(s.lastUsedAt.slice(0, 10)) : tr('Kullanılmadı')}</span></li>)}
          </ul>
        </Panel>

        <Panel title={tr('Malzeme')} action={tr('Malzeme ekle')} onAction={() => ask({ kind: 'supply' })}>
          {view.supplies.length ? (
            <Rows>
              {view.supplies.map((s) => (
                <Row key={s.recordId} onClick={write && record(s.recordId)?.editable ? () => edit(record(s.recordId), { kind: 'supply' }) : undefined} title={s.name}
                  about={[PLACES()[s.place ?? 'home'], s.daysLeft !== undefined && tr('Yaklaşık {0} gün yeter', s.daysLeft), s.expires && tr('Son kullanma {0}', shortDay(s.expires))].filter(Boolean).join(' · ')}
                  value={tr('{0} adet', s.remaining)} status={SUPPLY_STATUS()[s.status]} urgent={s.status !== 'ok'} />
              ))}
            </Rows>
          ) : <p className="meta">{tr('Sensör, set, glukagon ve diğer malzemeleri ekleyin; azalınca burada uyarı çıkar.')}</p>}
          {view.stocks.length > 0 && <h3>{tr('Hepsi ne zaman biter?')}</h3>}
          <Rows>
            {view.stocks.map((s) => (
              <Row key={s.item} title={s.name} about={s.finishFrom ? tr('Son 90 gündeki değişimlerinize göre {0} – {1} arası', shortDay(s.finishFrom), shortDay(s.finishTo!)) : s.note} value={tr('Toplam {0}', s.remaining)} />
            ))}
          </Rows>
        </Panel>

        <Panel title={tr('Hastalık ve keton')} action={tr('Keton ekle')} onAction={() => ask({ kind: 'ketone' })}>
          {ketone ? (
            <>
              <p className="big">{formatNumber(ketone.ketoneMmolL)} <small>mmol/L</small></p>
              <p className="meta">{formatDateTime(ketone.at)}{ketone.remeasureDue && <strong>{' '}{tr('· Yeniden ölçme zamanı geldi')}</strong>}</p>
              <AdviceBox advice={ketone.advice} />
              {write && record(ketone.recordId)?.editable && <button onClick={() => edit(record(ketone.recordId), { kind: 'ketone' })}>{tr('Ölçümü düzelt veya sil')}</button>}
            </>
          ) : <p className="meta">{tr('Son 24 saatte ölçüm yok. Hastalıkta, kusmada veya şeker iki ölçümde 250 mg/dL\'nin üstündeyse keton ölçün.')}</p>}
        </Panel>

        <Panel title={tr('Egzersiz')} action={tr('Egzersiz kaydet')} onAction={() => ask({ kind: 'exercise' })}>
          <button className="primary" onClick={() => ask({ kind: 'check' })}>{tr('Başlamadan önce kontrol et')}</button>
          {view.lowWatchUntil && <p className="banner">{tr('Şeker {0} saatine kadar geç düşebilir. Yatmadan önce ve gece kontrol edin.', formatDateTime(view.lowWatchUntil))}</p>}
          <Rows>
            {exercises.map((r) => <Row key={r.id} onClick={write && r.editable ? () => edit(r, { kind: 'exercise' }) : undefined} title={r.name!} about={formatDateTime(r.at)} value={tr('{0} dakika', r.minutes!)} />)}
          </Rows>
        </Panel>

        <Panel title={tr('Düşük şeker belirtileri')} action={tr('Belirti ekle')} onAction={() => ask({ kind: 'hypo' })}>
          {!hypos.length && <p className="meta">{tr('Titreme, terleme gibi belirtileri ve yapılanları kaydedin. Ağır olanlar randevu özetinde ayrıca sayılır.')}</p>}
          <Rows>
            {hypos.map((r) => <Row key={r.id} onClick={write && r.editable ? () => edit(r, { kind: 'hypo' }) : undefined} title={r.text ?? tr('Belirti yazılmadı')} about={formatDateTime(r.at)} status={r.severe ? tr('Ağır') : undefined} urgent />)}
          </Rows>
        </Panel>

        <Panel title={tr('İlaçlar')} action={tr('İlaç kaydet')} onAction={() => ask({ kind: 'medicine' })}>
          {!medicines.length && <p className="meta">{tr('Verilen ilaç ve vitaminleri saatiyle kaydedin. İnsülin günlüğe yazılır.')}</p>}
          <Rows>
            {medicines.map((r) => <Row key={r.id} onClick={write && r.editable ? () => edit(r, { kind: 'medicine' }) : undefined} title={r.name!} about={[formatDateTime(r.at), r.text].filter(Boolean).join(' · ')} />)}
          </Rows>
        </Panel>

        <Panel title={tr('Düzenli kontroller')} action={tr('Kontrol kaydet')} onAction={() => ask({ kind: 'checkup' })}>
          {results.length > 0 && <p className="meta">{tr('HbA1c:')}{' '}{results.map((r) => `${formatPercent(r.valuePercent!)} (${shortDay(r.at.slice(0, 10))})`).join(', ')}</p>}
          <Rows>
            {view.checkups.map((c) => (
              <Row key={c.test} onClick={write ? () => edit(record(c.recordId), { kind: 'checkup', test: c.test }) : undefined} title={TESTS()[c.test]}
                about={c.last ? tr('Son: {0}', shortDay(c.last)) : tr('Genelde {0} ayda bir', c.everyMonths)}
                value={c.next && shortDay(c.next)} status={CHECKUP_STATUS()[c.status]} urgent={c.status === 'due' || c.status === 'soon'} />
            ))}
          </Rows>
          <p className="meta">{tr('Böbrek, göz, sinir ve kan yağı kontrollerinin ne zaman başlayacağı yaşa ve tanı süresine göre değişir. Aralığı kayıtta değiştirebilirsiniz.')}</p>
        </Panel>

        {owner && <TripsPanel view={view} ask={ask} reload={reload} />}
        {owner && loop}
        {owner && <NotesPanel view={view} ask={ask} />}
        </>}

        {(may('health') || may('sharing')) && appointments}

        {may('health') && children}

        {!view.hidden?.includes('card') && <EmergencyCard view={view} edit={write ? () => ask({ kind: 'card' }) : undefined} />}
      </div>
    </>
  );
}

const PLAN_STATUS = () => ({ ok: tr('Geçerli'), soon: tr('Süresi yaklaşıyor'), expired: tr('Süresi geçti; yeni planı isteyin'), undated: tr('Geçerlilik tarihi yazılmadı') });

function EmergencyCard({ view, edit }: { view: CareView; edit?: () => void }) {
  const { card, sections, status } = view.card;
  const fields = [[tr('Kilo'), card?.weightKg && `${formatNumber(card.weightKg)} kg`], [tr('Cihazlar'), card?.devices], [tr('Glukagon'), card?.glucagon], [tr('Malzeme'), card?.supplies], [tr('Not'), card?.notes],
    [tr('Planı onaylayan'), card?.approvedBy], [tr('Onay tarihi'), card?.approvedOn && formatDay(card.approvedOn).split(',')[0]], [tr('Geçerlilik sonu'), card?.validUntil && formatDay(card.validUntil).split(',')[0]]] as const;
  return (
    <section className="panel care-panel emergency-card" aria-label={tr('Acil durum ve okul kartı')}>
      <div className="panel-top">
        <h2>{tr('Acil durum ve okul kartı')}</h2>
        <span className="no-print"><button onClick={() => window.print()}>{tr('Yazdır')}</button> {edit && <button onClick={edit}>{tr('Düzenle')}</button>}</span>
      </div>
      <p><strong>{card?.name ?? tr('Adı yazılmadı')}</strong>{tr(', Tip 1 diyabetli.')}</p>
      <p className={status === 'ok' ? 'meta' : 'banner'}>{tr('Plan: {0}', PLAN_STATUS()[status])}</p>
      <dl className="fields">{fields.map(([label, value]) => value && <div key={label}><dt className="meta">{label}</dt><dd>{value}</dd></div>)}</dl>
      {sections.map((s) => <div key={s.title}><h3>{s.title}</h3><ol>{s.steps.map((step) => <li key={step}>{step}</li>)}</ol></div>)}
      <ul className="contacts">
        {card?.contacts?.map((c) => <li key={c.name + c.phone}><Icon name="phone" />{c.name}{c.role && ` (${ROLES()[c.role]})`}: <a href={`tel:${c.phone.replace(/[^+\d]/g, '')}`}>{c.phone}</a></li>)}
        <li><Icon name="phone" />{tr('Acil çağrı:')}{' '}<a href="tel:112">112</a></li>
      </ul>
      <p className="meta">{tr('Okulun istediği bireysel tedavi planının ve onam belgesinin yerine geçmez; yanına eklenir.')}{card?.updatedAt && tr(' Son güncelleme {0}.', formatDateTime(card.updatedAt))}{' '}{tr('Yazdırılan kart kendiliğinden güncellenmez.')}</p>
    </section>
  );
}
