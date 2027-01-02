import { useEffect, useState, type ReactNode } from 'react';
import { saveCare, type CareRecord, type CareView, type Trip } from './careApi';
import type { FormRequest } from './CareForms';
import { Panel, Row, Rows } from './careParts';
import { formatShortDay, turkeyDay } from './format';
import { Help } from './Help';
import { countryName } from './help';
import { Icon } from './Icon';
import { tr } from './i18n';

type Ask = (request: FormRequest) => void;

export function TripsPanel({ view, ask, reload }: { view: CareView; ask: Ask; reload: () => void }) {
  return (
    <Panel title={tr('Seyahat hazırlığı')} action={tr('Seyahat ekle')} onAction={() => ask({ kind: 'trip' })}>
      {view.trips.length ? view.trips.map((trip) => <TripList key={trip.recordId} trip={trip} record={view.records.find((r) => r.id === trip.recordId)} ask={ask} reload={reload} />)
        : <p className="meta">{tr('Nereye ve ne zaman gideceğinizi yazın; yapılacaklar günlere bölünür, gereken malzeme iki katıyla hesaplanır.')}</p>}
    </Panel>
  );
}

function TripList({ trip, record, ask, reload }: { trip: Trip; record?: CareRecord; ask: Ask; reload: () => void }) {
  const all = [...trip.steps, ...trip.items];
  const saved = all.filter((i) => i.done).map((i) => i.code);
  const [done, setDone] = useState(saved);
  // Başka cihazda işaretlenen madde yenilenince görünür.
  useEffect(() => setDone(saved), [saved.join()]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [help, setHelp] = useState(false);
  // Ülke sorulmadan önce yazılmış seyahatte nereye gidildiği bilinmez; numara tahmin edilmez.
  const country = trip.country ?? (record?.plan && 'TR');
  const toggle = (code: string) => {
    const next = done.includes(code) ? done.filter((c) => c !== code) : [...done, code];
    setDone(next);
    // Örnek kayıt değiştirilemez; işaret yalnız ekranda kalır.
    if (!record?.editable) return;
    const before = done;
    setBusy(true);
    setError(undefined);
    saveCare(trip.recordId, { kind: 'trip', at: record.at, name: trip.name, startsOn: trip.startsOn, endsOn: trip.endsOn, done: next, plan: record.plan })
      .then(reload, (e: Error) => { setDone(before); setError(e.message); })
      .finally(() => setBusy(false));
  };
  const tick = (code: string, content: ReactNode) => (
    <li key={code}>
      <label className="tick">
        <input type="checkbox" checked={done.includes(code)} disabled={busy} onChange={() => toggle(code)} />
        <span>{content}</span>
      </label>
    </li>
  );
  return (
    <>
      <section className="trip" aria-label={trip.name}>
        <div className="panel-top">
          <h3>{trip.name}{trip.countryName && `, ${trip.countryName}`}</h3>
          {record?.editable && <button onClick={() => ask({ kind: 'trip', record })}>{tr('Düzenle')}</button>}
        </div>
        <p className="meta">{tr('{0} – {1}, {2} gün · {3}/{4} hazır', formatShortDay(trip.startsOn), formatShortDay(trip.endsOn), trip.days, done.length, all.length)}</p>
        <h4>{tr('Yola çıkmadan ve yolda')}</h4>
        <ul>
          {trip.steps.map((s) => tick(s.code, <>
            <span className={s.due && !done.includes(s.code) ? 'tag' : 'meta'}>{s.due && !done.includes(s.code) ? tr('Günü geldi, {0}', formatShortDay(s.on)) : formatShortDay(s.on)}</span>{' '}
            {s.text}
          </>))}
        </ul>
        <h4>{tr('Çanta')}</h4>
        <ul>
          {trip.items.map((i) => tick(i.code, <>
            {i.text}{i.need !== undefined && `: ${tr('{0} adet', i.need)}`}{i.inBag !== undefined && <>{' '}<span className="meta">{tr('(çantada {0})', i.inBag)}</span></>}
          </>))}
        </ul>
        <h4>{tr('Bilmeniz gerekenler')}</h4>
        {trip.guides.map((g) => (
          <details key={g.title}>
            <summary><span>{g.title}</span><Icon name="next" size={18} /></summary>
            <ul className="bullets">{g.lines.map((l) => <li key={l}>{l}</li>)}</ul>
            <p className="meta">{tr('Kaynaklar:')}{' '}
              {g.sources.map((s, i) => <span key={s.url}>{i > 0 && ' · '}<a href={s.url} target="_blank" rel="noopener noreferrer">{s.name}</a></span>)}
            </p>
          </details>
        ))}
        <button className="with-icon" onClick={() => setHelp(true)}><Icon name="phone" />{country ? tr('Acil yardım: {0}', countryName(country)) : tr('Acil yardım')}</button>
        <p className="meta">{trip.note}</p>
        {!record?.editable && <p className="meta">{tr('Örnek seyahat; işaretler kaydedilmez.')}</p>}
        {error && <p role="alert" className="banner">{error}</p>}
      </section>
      {help && <Help canSearch country={country} onClose={() => setHelp(false)} />}
    </>
  );
}

/** Yük notu ve doktora sorular. Paylaşım kişinin seçimidir; puan veya yorum yoktur. */
export function NotesPanel({ view, ask }: { view: CareView; ask: Ask }) {
  const rows = (kind: 'note' | 'question') => view.records.filter((r) => r.kind === kind).slice(0, 5).map((r) => (
    <Row key={r.id} title={r.text!} about={formatShortDay(turkeyDay(r.at))} status={r.share ? tr('Özete girecek') : tr('Yalnız burada')} onClick={r.editable ? () => ask({ kind, record: r }) : undefined} />
  ));
  return (
    <Panel title={tr('Notlar ve sorular')} action={tr('Soru ekle')} onAction={() => ask({ kind: 'question' })}>
      <h3>{tr('Doktora sorularım')}</h3>
      <Rows>{rows('question')}</Rows>
      <div className="panel-top"><h3>{tr('Bugün beni zorlayan neydi?')}</h3><button onClick={() => ask({ kind: 'note' })}>{tr('Not ekle')}</button></div>
      <Rows>{rows('note')}</Rows>
      <p className="meta">{tr('İsteğe bağlıdır. Randevu özetine yalnız seçtikleriniz girer; özet Rapor bölümünün Randevu sekmesindedir.')}</p>
    </Panel>
  );
}
