import { useEffect, useRef, useState, type ReactNode } from 'react';
import { signOut, SignedOut } from './api';
import { AdviceBox, CareForm, type FormRequest } from './CareForms';
import { fetchCare, ITEMS, PLACES, ROLES, SITES, TESTS, type CareRecord, type CareView, type Status, type Supply } from './careApi';
import { Panel, Row, Rows } from './careParts';
import { NotesPanel, TripsPanel } from './DailyPanels';
import { formatDateTime, formatDay, formatNumber } from './format';
import { HealthPanels } from './Health';
import { Icon } from './Icon';
import { useMay, useOwner } from './me';
import { useAutoRefresh } from './useAutoRefresh';

const HIDDEN = { care: 'bakım kayıtları', card: 'okul ve acil durum kartı' };
const DEVICE_STATUS: Record<Status, string> = { ok: 'Süresi var', soon: '24 saat içinde değişmeli', due: 'Değişim zamanı geçti', unrecorded: 'Kayıt yok' };
const SUPPLY_STATUS: Record<Supply['status'], string> = { ok: '', low: 'Azaldı', out: 'Bitti', expiring: 'Tarihi yaklaşıyor', expired: 'Tarihi geçti' };
const CHECKUP_STATUS: Record<Status, string> = { ok: '', soon: '30 gün içinde', due: 'Zamanı geldi', unrecorded: 'Kayıt yok' };
const shortDay = (day: string) => formatDay(day).split(',')[0];

/** Cihaz değişimi, malzeme, hastalık günü, egzersiz, kontroller ve acil durum kartı. */
export function Care({ personal = false, onSignedOut = () => {} }: { personal?: boolean; onSignedOut?: () => void }) {
  const [view, setView] = useState<CareView>();
  const [failed, setFailed] = useState(false);
  const [leaveFailed, setLeaveFailed] = useState(false);
  const [form, setForm] = useState<FormRequest>();
  const [notice, setNotice] = useState<string>();
  const [healthOpen, setHealthOpen] = useState(false);
  const [loads, setLoads] = useState(0);
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const load = useRef(() => {});

  useEffect(() => {
    const abort = new AbortController();
    load.current = () => fetchCare(abort.signal).then(
      (next) => { if (!abort.signal.aborted) { setView(next); setFailed(false); setLoads((n) => n + 1); } },
      (e) => {
        if (abort.signal.aborted) return;
        if (e instanceof SignedOut) signedOut.current();
        else setFailed(true);
      },
    );
    load.current();
    return () => abort.abort();
  }, []);
  useAutoRefresh(personal, !!form || healthOpen, () => load.current(), onSignedOut);

  const ask = (request: FormRequest) => { setNotice(undefined); setForm(request); };

  return (
    <main className="care">
      <div className="top">
        <h1>Bakım</h1>
        {personal && <button onClick={() => signOut().then(onSignedOut, () => setLeaveFailed(true))}>Çıkış yap</button>}
      </div>
      {leaveFailed && <p role="alert" className="banner">Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.</p>}
      {failed && (
        <div role="alert" className="banner">
          Veri alınamadı.{view && ` Aşağıdakiler ${formatDateTime(view.now)} durumudur.`} <button onClick={() => load.current()}>Yeniden dene</button>
        </div>
      )}
      {!view && !failed && <p role="status">Yükleniyor…</p>}
      {notice && <p role="status" className="banner">{notice}</p>}
      {view && (
        <Sections view={view} personal={personal} ask={ask} reload={() => load.current()}>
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

function Sections({ view, personal, ask, reload, children }: { view: CareView; personal: boolean; ask: (request: FormRequest) => void; reload: () => void; children: ReactNode }) {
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
      {!personal && <p className="meta context">Sentetik örnek veri. Gerçek sağlık verisi girmeyin.</p>}
      {!view.hidden?.includes('care') && <section className="panel" aria-label="Yapılacaklar">
        <h2>Yapılacaklar</h2>
        {view.todos.length ? <ul className="todos">{view.todos.map((t) => <li key={t.text} className={t.level}>{t.text}</li>)}</ul>
          : <p className="meta">Kayıtlarınıza göre bekleyen iş yok.</p>}
      </section>}
      {view.hidden && <p className="meta">Sizinle paylaşılmayanlar: {view.hidden.map((h) => HIDDEN[h]).join(', ')}.</p>}
      <div className="care-grid">
        {!view.hidden?.includes('care') && <>
        <Panel title="Sensör ve pompa" action="Değişim kaydet" onAction={() => ask({ kind: 'change' })}>
          <Rows>
            {view.devices.map((d) => (
              <Row key={d.item} onClick={write ? () => edit(record(d.recordId), { kind: 'change', item: d.item }) : undefined} title={ITEMS[d.item]}
                about={d.changedAt ? `${formatDateTime(d.changedAt)} takıldı${d.site ? ` · ${SITES[d.site]}` : ''}` : 'Değişimi kaydedince süresi izlenir'}
                value={d.dueAt && formatDateTime(d.dueAt)} status={DEVICE_STATUS[d.status]} urgent={d.status === 'due' || d.status === 'soon'} />
            ))}
          </Rows>
          <h3>Vücut bölgeleri</h3>
          <p className="meta">{view.nextSite ? <>En uzun süredir dinlenen: <strong>{SITES[view.nextSite]}</strong></> : 'Takılan yeri yazınca en uzun süredir dinlenen bölge burada görünür.'}</p>
          <ul className="sites">
            {view.sites.map((s) => <li key={s.site} className={s.site === view.nextSite ? 'next' : undefined}><strong>{SITES[s.site]}</strong><span className="meta">{s.lastUsedAt ? shortDay(s.lastUsedAt.slice(0, 10)) : 'Kullanılmadı'}</span></li>)}
          </ul>
        </Panel>

        <Panel title="Malzeme" action="Malzeme ekle" onAction={() => ask({ kind: 'supply' })}>
          {view.supplies.length ? (
            <Rows>
              {view.supplies.map((s) => (
                <Row key={s.recordId} onClick={write && record(s.recordId)?.editable ? () => edit(record(s.recordId), { kind: 'supply' }) : undefined} title={s.name}
                  about={[PLACES[s.place ?? 'home'], s.daysLeft !== undefined && `Yaklaşık ${s.daysLeft} gün yeter`, s.expires && `Son kullanma ${shortDay(s.expires)}`].filter(Boolean).join(' · ')}
                  value={`${s.remaining} adet`} status={SUPPLY_STATUS[s.status]} urgent={s.status !== 'ok'} />
              ))}
            </Rows>
          ) : <p className="meta">Sensör, set, glukagon ve diğer malzemeleri ekleyin; azalınca burada uyarı çıkar.</p>}
          {view.stocks.length > 0 && <h3>Hepsi ne zaman biter?</h3>}
          <Rows>
            {view.stocks.map((s) => (
              <Row key={s.item} title={s.name} about={s.finishFrom ? `Son 90 gündeki değişimlerinize göre ${shortDay(s.finishFrom)} – ${shortDay(s.finishTo!)} arası` : s.note} value={`Toplam ${s.remaining}`} />
            ))}
          </Rows>
        </Panel>

        <Panel title="Hastalık ve keton" action="Keton ekle" onAction={() => ask({ kind: 'ketone' })}>
          {ketone ? (
            <>
              <p className="big">{formatNumber(ketone.ketoneMmolL)} <small>mmol/L</small></p>
              <p className="meta">{formatDateTime(ketone.at)}{ketone.remeasureDue && <strong> · Yeniden ölçme zamanı geldi</strong>}</p>
              <AdviceBox advice={ketone.advice} />
              {write && record(ketone.recordId)?.editable && <button onClick={() => edit(record(ketone.recordId), { kind: 'ketone' })}>Ölçümü düzelt veya sil</button>}
            </>
          ) : <p className="meta">Son 24 saatte ölçüm yok. Hastalıkta, kusmada veya şeker iki ölçümde 250 mg/dL'nin üstündeyse keton ölçün.</p>}
        </Panel>

        <Panel title="Egzersiz" action="Egzersiz kaydet" onAction={() => ask({ kind: 'exercise' })}>
          <button className="primary" onClick={() => ask({ kind: 'check' })}>Başlamadan önce kontrol et</button>
          {view.lowWatchUntil && <p className="banner">Şeker {formatDateTime(view.lowWatchUntil)} saatine kadar geç düşebilir. Yatmadan önce ve gece kontrol edin.</p>}
          <Rows>
            {exercises.map((r) => <Row key={r.id} onClick={write && r.editable ? () => edit(r, { kind: 'exercise' }) : undefined} title={r.name!} about={formatDateTime(r.at)} value={`${r.minutes} dakika`} />)}
          </Rows>
        </Panel>

        <Panel title="Düşük şeker belirtileri" action="Belirti ekle" onAction={() => ask({ kind: 'hypo' })}>
          {!hypos.length && <p className="meta">Titreme, terleme gibi belirtileri ve yapılanları kaydedin. Ağır olanlar randevu özetinde ayrıca sayılır.</p>}
          <Rows>
            {hypos.map((r) => <Row key={r.id} onClick={write && r.editable ? () => edit(r, { kind: 'hypo' }) : undefined} title={r.text ?? 'Belirti yazılmadı'} about={formatDateTime(r.at)} status={r.severe ? 'Ağır' : undefined} urgent />)}
          </Rows>
        </Panel>

        <Panel title="İlaçlar" action="İlaç kaydet" onAction={() => ask({ kind: 'medicine' })}>
          {!medicines.length && <p className="meta">Verilen ilaç ve vitaminleri saatiyle kaydedin. İnsülin günlüğe yazılır.</p>}
          <Rows>
            {medicines.map((r) => <Row key={r.id} onClick={write && r.editable ? () => edit(r, { kind: 'medicine' }) : undefined} title={r.name!} about={[formatDateTime(r.at), r.text].filter(Boolean).join(' · ')} />)}
          </Rows>
        </Panel>

        <Panel title="Düzenli kontroller" action="Kontrol kaydet" onAction={() => ask({ kind: 'checkup' })}>
          {results.length > 0 && <p className="meta">HbA1c: {results.map((r) => `%${formatNumber(r.valuePercent!)} (${shortDay(r.at.slice(0, 10))})`).join(', ')}</p>}
          <Rows>
            {view.checkups.map((c) => (
              <Row key={c.test} onClick={write ? () => edit(record(c.recordId), { kind: 'checkup', test: c.test }) : undefined} title={TESTS[c.test]}
                about={c.last ? `Son: ${shortDay(c.last)}` : `Genelde ${c.everyMonths} ayda bir`}
                value={c.next && shortDay(c.next)} status={CHECKUP_STATUS[c.status]} urgent={c.status === 'due' || c.status === 'soon'} />
            ))}
          </Rows>
          <p className="meta">Böbrek, göz, sinir ve kan yağı kontrollerinin ne zaman başlayacağı yaşa ve tanı süresine göre değişir. Aralığı kayıtta değiştirebilirsiniz.</p>
        </Panel>

        {owner && <TripsPanel view={view} ask={ask} reload={reload} />}
        {owner && <NotesPanel view={view} ask={ask} />}
        </>}

        {may('health') && children}

        {!view.hidden?.includes('card') && <EmergencyCard view={view} edit={write ? () => ask({ kind: 'card' }) : undefined} />}
      </div>
    </>
  );
}

const PLAN_STATUS = { ok: 'Geçerli', soon: 'Süresi yaklaşıyor', expired: 'Süresi geçti; yeni planı isteyin', undated: 'Geçerlilik tarihi yazılmadı' };

function EmergencyCard({ view, edit }: { view: CareView; edit?: () => void }) {
  const { card, sections, status } = view.card;
  const fields = [['Kilo', card?.weightKg && `${formatNumber(card.weightKg)} kg`], ['Cihazlar', card?.devices], ['Glukagon', card?.glucagon], ['Malzeme', card?.supplies], ['Not', card?.notes],
    ['Planı onaylayan', card?.approvedBy], ['Onay tarihi', card?.approvedOn && formatDay(card.approvedOn).split(',')[0]], ['Geçerlilik sonu', card?.validUntil && formatDay(card.validUntil).split(',')[0]]] as const;
  return (
    <section className="panel care-panel emergency-card" aria-label="Acil durum ve okul kartı">
      <div className="panel-top">
        <h2>Acil durum ve okul kartı</h2>
        <span className="no-print"><button onClick={() => window.print()}>Yazdır</button> {edit && <button onClick={edit}>Düzenle</button>}</span>
      </div>
      <p><strong>{card?.name ?? 'Adı yazılmadı'}</strong>, Tip 1 diyabetli.</p>
      <p className={status === 'ok' ? 'meta' : 'banner'}>Plan: {PLAN_STATUS[status]}</p>
      <dl className="fields">{fields.map(([label, value]) => value && <div key={label}><dt className="meta">{label}</dt><dd>{value}</dd></div>)}</dl>
      {sections.map((s) => <div key={s.title}><h3>{s.title}</h3><ol>{s.steps.map((step) => <li key={step}>{step}</li>)}</ol></div>)}
      <ul className="contacts">
        {card?.contacts?.map((c) => <li key={c.name + c.phone}><Icon name="phone" />{c.name}{c.role && ` (${ROLES[c.role]})`}: <a href={`tel:${c.phone.replace(/[^+\d]/g, '')}`}>{c.phone}</a></li>)}
        <li><Icon name="phone" />Acil çağrı: <a href="tel:112">112</a></li>
      </ul>
      <p className="meta">Okulun istediği bireysel tedavi planının ve onam belgesinin yerine geçmez; yanına eklenir.{card?.updatedAt && ` Son güncelleme ${formatDateTime(card.updatedAt)}.`} Yazdırılan kart kendiliğinden güncellenmez.</p>
    </section>
  );
}
