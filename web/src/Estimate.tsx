import { useEffect, useRef, useState } from 'react';
import { AiPanel, useAi } from './Ai';
import { applyEstimate, askAiEstimate, fetchEstimate, restoreRatios, type AiAnswer, type DoseEstimate, type DoseSettings, type EstimateChange, type EstimateRow } from './api';
import { formatDateTime, formatNumber } from './format';
import { Icon } from './Icon';
import { useMay } from './me';
import { tr } from './i18n';

/** Seçilen değeri kimin önerdiği. */
type Source = 'app' | 'ai';
type Proposal = AiAnswer['proposals'][number];

/** K/İ ve İDF'nin kayıtlardan tahmini. Kişi seçip uygulamadıkça hiçbir ayar değişmez. */
export function Estimate({ onBack, onChanged, onDraft }: {
  onBack: () => void; onChanged: (s: DoseSettings) => void; onDraft: (d: NonNullable<DoseEstimate['draft']>) => void;
}) {
  const may = useMay();
  const [estimate, setEstimate] = useState<DoseEstimate>();
  const [chosen, setChosen] = useState<Record<string, Source>>({});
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
    setChosen({});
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
  const ai = useAi((again) => {
    // Yeni yorumun değeri, önceki seçimle kendiliğinden uygulanmasın.
    setChosen((c) => Object.fromEntries(Object.entries(c).filter(([, s]) => s === 'app')));
    return askAiEstimate(again);
  }, estimate);
  const proposalFor = (r: EstimateRow) => ai.answer?.proposals.find((p) => p.id === r.id && p.from === r.current);
  const selected = offers.flatMap((r): EstimateChange[] => {
    const proposal = proposalFor(r);
    if (chosen[r.id] === 'app') return [{ id: r.id, from: r.current!, to: r.offer! }];
    return chosen[r.id] === 'ai' && proposal ? [{ id: r.id, from: proposal.from, to: proposal.to, ai: true }] : [];
  });
  const toggle = (id: string, source: Source) => setChosen(({ [id]: before, ...others }) => (before === source ? others : { ...others, [id]: source }));

  return (
    <div className="estimate">
      <button type="button" onClick={onBack}>{tr('Geri')}</button>
      {!estimate && busy && <p role="status">{tr('Hesaplanıyor…')}</p>}
      {done && <p role="status" className="banner">{done}</p>}
      {error && <p role="alert" className="banner">{error} {!estimate && <button onClick={() => void run(load)}>{tr('Yeniden dene')}</button>}</p>}
      {estimate?.blocked && <p className="banner">{estimate.blocked}</p>}
      {estimate && !estimate.blocked && (
        <>
          <p>{tr('Son {0} günde yazdığınız öğün, doz ve sensör değerlerinden hesaplandı. Uygulayıp uygulamamak size kalmış.', estimate.days)}</p>
          {estimate.rows.filter((r) => !isEmpty(r)).map((r) => (
            <Row key={r.id} row={r} proposal={proposalFor(r)} selected={chosen[r.id]} onToggle={may('settings') && !busy ? (source) => toggle(r.id, source) : undefined} />
          ))}
          {empty.length > 0 && (
            <section className="panel" aria-label={tr('Henüz hesaplanamayanlar')}>
              <h3>{tr('Henüz hesaplanamayanlar')}</h3>
              <ul className="notes">{empty.map((r) => <li key={r.id}><strong>{r.title}:</strong> {r.text}</li>)}</ul>
            </section>
          )}
          <AiPanel ai={ai} />
          {offers.length > 0 && (may('settings') ? (
            <button type="button" className="primary" disabled={busy || selected.length === 0}
              onClick={() => void change(() => applyEstimate(selected), tr('Seçtiğiniz değerler doz ayarlarınıza yazıldı.'))}>
              {selected.length === 0 ? tr('Uygulamak istediklerinizi seçin') : tr('Seçilenleri uygula ({0})', selected.length)}
            </button>
          ) : <p className="meta">{tr('Bu ayarları değiştirme izniniz yok.')}</p>)}
          {estimate.draft && may('settings') && <button type="button" className="primary" onClick={() => onDraft(estimate.draft!)}>{tr('Bu değerlerle doz ayarlarımı doldur')}</button>}
          {estimate.skipped.length > 0 && (
            <details className="panel">
              <summary><Icon name="next" />{' '}{tr('Kullanılmayan kayıtlar ({0})', estimate.skipped.reduce((n, s) => n + s.count, 0))}</summary>
              <ul className="notes">{estimate.skipped.map((s) => <li key={s.text}>{s.text}: {s.count}</li>)}</ul>
            </details>
          )}
          <ul className="notes">{estimate.notes.map((n) => <li key={n}>{n}</li>)}</ul>
        </>
      )}
      {estimate?.previous && may('settings') && (
        <section className="panel" aria-label={tr('Önceki değerler')}>
          <h3>{tr('Önceki değerler')}</h3>
          <p className="meta">{tr('{0} tarihine kadar', formatDateTime(estimate.previous.at))}</p>
          <ul className="notes">{estimate.previous.periods.map((p) => <li key={p.from}>{tr('{0}: K/İ {1} g, İDF {2} mg/dL', p.from, formatNumber(p.gramsPerUnit), formatNumber(p.mgDlPerUnit))}</li>)}</ul>
          <button type="button" disabled={busy} onClick={() => void change(restoreRatios, tr('Önceki değerlere dönüldü.'))}>{tr('Önceki değerlere dön')}</button>
        </section>
      )}
    </div>
  );
}

/** Hiç uygun kaydı olmayan saatler ayrı kart yerine tek listede durur. */
const isEmpty = (r: EstimateRow) => r.value === undefined && r.records.length === 0;

function Row({ row, proposal, selected, onToggle }: { row: EstimateRow; proposal?: Proposal; selected?: Source; onToggle?: (source: Source) => void }) {
  const amount = (n: number) => `${formatNumber(n)} ${row.unit}`;
  return (
    <section className="panel" aria-label={row.title}>
      <h3>{row.title}</h3>
      {(row.current !== undefined || row.value !== undefined) && (
        <p>{row.current !== undefined && <>{tr('Ayarınız:')}{' '}<strong>{amount(row.current)}</strong></>}{row.current !== undefined && row.value !== undefined && ' · '}
          {row.value !== undefined && <>{tr('Kayıtlardan çıkan:')}{' '}<strong>{amount(row.value)}</strong></>}</p>
      )}
      <p>{row.text}</p>
      {row.offer !== undefined && onToggle && (
        <label className="check"><input type="checkbox" checked={selected === 'app'} onChange={() => onToggle('app')} /><span>{tr('{0} yerine {1} kullan', formatNumber(row.current!), amount(row.offer))}</span></label>
      )}
      {row.offer !== undefined && !onToggle && <p>{tr('Önerilen:')}{' '}<strong>{amount(row.offer)}</strong></p>}
      {proposal && (
        <>
          {proposal.to === row.offer
            ? <p>{tr('Yapay zeka da bu değeri öneriyor:')}{' '}{proposal.reason}</p>
            : <p>{tr('Yapay zekanın önerisi {0}:', amount(proposal.to))}{' '}{proposal.reason}</p>}
          {proposal.to !== row.offer && onToggle && (
            <label className="check"><input type="checkbox" checked={selected === 'ai'} onChange={() => onToggle('ai')} /><span>{tr('{0} yerine {1} kullan (yapay zeka)', formatNumber(row.current!), amount(proposal.to))}</span></label>
          )}
        </>
      )}
      {row.records.length > 0 && (
        <details>
          <summary><Icon name="next" />{' '}{tr('Dayandığı kayıtlar ({0})', row.records.length)}</summary>
          <ul className="notes">
            {row.records.map((r) => (
              <li key={r.id}>{formatDateTime(r.at)}{r.name && `, ${r.name}`}{r.carbsG !== undefined && `, ${formatNumber(r.carbsG)} g`}{tr(', {0} ünite, şeker {1} → {2}', formatNumber(r.units), r.startMgDl, r.endMgDl)}
                {r.value !== undefined && tr('; tek başına {0}', amount(r.value))}</li>
            ))}
          </ul>
        </details>
      )}
    </section>
  );
}
