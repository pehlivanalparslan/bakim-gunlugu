import { useEffect, useRef, useState } from 'react';
import { applyEstimate, fetchEstimate, restoreRatios, type DoseEstimate, type DoseSettings, type EstimateRow } from './api';
import { formatDateTime, formatNumber } from './format';
import { Icon } from './Icon';
import { useMay } from './me';

/** K/İ ve İDF'nin kayıtlardan tahmini. Kişi seçip uygulamadıkça hiçbir ayar değişmez. */
export function Estimate({ onBack, onChanged, onDraft }: {
  onBack: () => void; onChanged: (s: DoseSettings) => void; onDraft: (d: NonNullable<DoseEstimate['draft']>) => void;
}) {
  const may = useMay();
  const [estimate, setEstimate] = useState<DoseEstimate>();
  const [chosen, setChosen] = useState<string[]>([]);
  const [error, setError] = useState<string>();
  const [done, setDone] = useState<string>();
  const [busy, setBusy] = useState(false);
  const alive = useRef(true);

  const run = async (work: () => Promise<void>) => {
    setBusy(true);
    setError(undefined);
    try { await work(); } catch (e) { if (alive.current) setError((e as Error).message); }
    if (alive.current) setBusy(false);
  };
  const load = async () => {
    const next = await fetchEstimate();
    if (!alive.current) return;
    setEstimate(next);
    setChosen([]);
  };
  useEffect(() => {
    alive.current = true;
    void run(load);
    return () => { alive.current = false; };
  }, []);

  const change = (work: () => Promise<DoseSettings>, message: string) => run(async () => {
    setDone(undefined);
    try {
      onChanged(await work());
      if (alive.current) setDone(message);
    } finally {
      // Reddedildiyse de ekrandaki değerler eskimiştir. Yenilenemezse asıl hata gizlenmez.
      await load().catch(() => { if (alive.current) setEstimate(undefined); });
    }
  });
  const offers = estimate?.rows.filter((r) => r.offer !== undefined) ?? [];
  const empty = estimate?.rows.filter(isEmpty) ?? [];
  const selected = offers.filter((r) => chosen.includes(r.id));
  const toggle = (id: string) => setChosen(chosen.includes(id) ? chosen.filter((c) => c !== id) : [...chosen, id]);

  return (
    <div className="estimate">
      <button type="button" onClick={onBack}>Geri</button>
      {!estimate && busy && <p role="status">Hesaplanıyor…</p>}
      {done && <p role="status" className="banner">{done}</p>}
      {error && <p role="alert" className="banner">{error} {!estimate && <button onClick={() => void run(load)}>Yeniden dene</button>}</p>}
      {estimate?.blocked && <p className="banner">{estimate.blocked}</p>}
      {estimate && !estimate.blocked && (
        <>
          <p>Son {estimate.days} günde yazdığınız öğün, doz ve sensör değerlerinden hesaplandı. Uygulayıp uygulamamak size kalmış.</p>
          {estimate.rows.filter((r) => !isEmpty(r)).map((r) => (
            <Row key={r.id} row={r} selected={chosen.includes(r.id)} onToggle={may('settings') && !busy ? () => toggle(r.id) : undefined} />
          ))}
          {empty.length > 0 && (
            <section className="panel" aria-label="Henüz hesaplanamayanlar">
              <h3>Henüz hesaplanamayanlar</h3>
              <ul className="notes">{empty.map((r) => <li key={r.id}><strong>{r.title}:</strong> {r.text}</li>)}</ul>
            </section>
          )}
          {offers.length > 0 && (may('settings') ? (
            <button type="button" className="primary" disabled={busy || selected.length === 0}
              onClick={() => void change(() => applyEstimate(selected), 'Seçtiğiniz değerler doz ayarlarınıza yazıldı.')}>
              {selected.length === 0 ? 'Uygulamak istediklerinizi seçin' : `Seçilenleri uygula (${selected.length})`}
            </button>
          ) : <p className="meta">Bu ayarları değiştirme izniniz yok.</p>)}
          {estimate.draft && may('settings') && <button type="button" className="primary" onClick={() => onDraft(estimate.draft!)}>Bu değerlerle doz ayarlarımı doldur</button>}
          {estimate.skipped.length > 0 && (
            <details className="panel">
              <summary><Icon name="next" /> Kullanılmayan kayıtlar ({estimate.skipped.reduce((n, s) => n + s.count, 0)})</summary>
              <ul className="notes">{estimate.skipped.map((s) => <li key={s.text}>{s.text}: {s.count}</li>)}</ul>
            </details>
          )}
          <ul className="notes">{estimate.notes.map((n) => <li key={n}>{n}</li>)}</ul>
        </>
      )}
      {estimate?.previous && may('settings') && (
        <section className="panel" aria-label="Önceki değerler">
          <h3>Önceki değerler</h3>
          <p className="meta">{formatDateTime(estimate.previous.at)} tarihine kadar</p>
          <ul className="notes">{estimate.previous.periods.map((p) => <li key={p.from}>{p.from}: K/İ {formatNumber(p.gramsPerUnit)} g, İDF {formatNumber(p.mgDlPerUnit)} mg/dL</li>)}</ul>
          <button type="button" disabled={busy} onClick={() => void change(restoreRatios, 'Önceki değerlere dönüldü.')}>Önceki değerlere dön</button>
        </section>
      )}
    </div>
  );
}

/** Hiç uygun kaydı olmayan saatler ayrı kart yerine tek listede durur. */
const isEmpty = (r: EstimateRow) => r.value === undefined && r.records.length === 0;

function Row({ row, selected, onToggle }: { row: EstimateRow; selected: boolean; onToggle?: () => void }) {
  const amount = (n: number) => `${formatNumber(n)} ${row.unit}`;
  return (
    <section className="panel" aria-label={row.title}>
      <h3>{row.title}</h3>
      {(row.current !== undefined || row.value !== undefined) && (
        <p>{row.current !== undefined && <>Ayarınız: <strong>{amount(row.current)}</strong></>}{row.current !== undefined && row.value !== undefined && ' · '}
          {row.value !== undefined && <>Kayıtlardan çıkan: <strong>{amount(row.value)}</strong></>}</p>
      )}
      <p>{row.text}</p>
      {row.offer !== undefined && onToggle && (
        <label className="check"><input type="checkbox" checked={selected} onChange={onToggle} /><span>{formatNumber(row.current!)} yerine {amount(row.offer)} kullan</span></label>
      )}
      {row.offer !== undefined && !onToggle && <p>Önerilen: <strong>{amount(row.offer)}</strong></p>}
      {row.records.length > 0 && (
        <details>
          <summary><Icon name="next" /> Dayandığı kayıtlar ({row.records.length})</summary>
          <ul className="notes">
            {row.records.map((r) => (
              <li key={r.id}>{formatDateTime(r.at)}{r.name && `, ${r.name}`}{r.carbsG !== undefined && `, ${formatNumber(r.carbsG)} g`}, {formatNumber(r.units)} ünite, şeker {r.startMgDl} → {r.endMgDl}
                {r.value !== undefined && `; tek başına ${amount(r.value)}`}</li>
            ))}
          </ul>
        </details>
      )}
    </section>
  );
}
