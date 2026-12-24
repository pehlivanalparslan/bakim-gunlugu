import { useEffect, useState } from 'react';
import { saveCare, type CareRecord, type CareView, type Trip } from './careApi';
import type { FormRequest } from './CareForms';
import { Panel, Row, Rows } from './careParts';
import { formatShortDay, turkeyDay } from './format';
import { tr } from './i18n';

type Ask = (request: FormRequest) => void;

export function TripsPanel({ view, ask, reload }: { view: CareView; ask: Ask; reload: () => void }) {
  return (
    <Panel title={tr('Seyahat hazırlığı')} action={tr('Seyahat ekle')} onAction={() => ask({ kind: 'trip' })}>
      {view.trips.length ? view.trips.map((trip) => <TripList key={trip.recordId} trip={trip} record={view.records.find((r) => r.id === trip.recordId)} ask={ask} reload={reload} />)
        : <p className="meta">{tr('Gidiş ve dönüş gününü yazın; gereken set ve sensör sayısı iki katıyla hesaplanır.')}</p>}
    </Panel>
  );
}

function TripList({ trip, record, ask, reload }: { trip: Trip; record?: CareRecord; ask: Ask; reload: () => void }) {
  const saved = trip.items.filter((i) => i.done).map((i) => i.code);
  const [done, setDone] = useState(saved);
  // Başka cihazda işaretlenen madde yenilenince görünür.
  useEffect(() => setDone(saved), [saved.join()]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const toggle = (code: string) => {
    const next = done.includes(code) ? done.filter((c) => c !== code) : [...done, code];
    setDone(next);
    // Örnek kayıt değiştirilemez; işaret yalnız ekranda kalır.
    if (!record?.editable) return;
    const before = done;
    setBusy(true);
    setError(undefined);
    saveCare(trip.recordId, { kind: 'trip', at: record.at, name: trip.name, startsOn: trip.startsOn, endsOn: trip.endsOn, done: next })
      .then(reload, (e: Error) => { setDone(before); setError(e.message); })
      .finally(() => setBusy(false));
  };
  return (
    <section aria-label={trip.name}>
      <div className="panel-top">
        <h3>{trip.name}</h3>
        {record?.editable && <button onClick={() => ask({ kind: 'trip', record })}>{tr('Düzenle')}</button>}
      </div>
      <p className="meta">{tr('{0} – {1}, {2} gün · {3}/{4} hazır', formatShortDay(trip.startsOn), formatShortDay(trip.endsOn), trip.days, done.length, trip.items.length)}</p>
      <ul>
        {trip.items.map((i) => (
          <li key={i.code}>
            <label className="tick">
              <input type="checkbox" checked={done.includes(i.code)} disabled={busy} onChange={() => toggle(i.code)} />
              <span>{i.text}{i.need !== undefined && `: ${tr('{0} adet', i.need)}`}{i.inBag !== undefined && <span className="meta">{' '}{tr('(çantada {0})', i.inBag)}</span>}</span>
            </label>
          </li>
        ))}
      </ul>
      {!record?.editable && <p className="meta">{tr('Örnek seyahat; işaretler kaydedilmez.')}</p>}
      {error && <p role="alert" className="banner">{error}</p>}
    </section>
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
