import { useMay, useOwner } from './me';
import { useEffect, useRef, useState, type FormEvent, type PointerEvent } from 'react';
import { deleteGlucoseSource, fetchMeals, fetchReport, fetchSensitivity, fetchSleep, fetchVisit, saveTarget, SignedOut, type Advice, type Band, type HourBand, type MealOutcomes, type Report, type ReportDay, type Sensitivity, type SleepReport, type Target, type VisitSummary } from './api';
import { FileImport } from './FileImport';
import { formatDuration, formatNumber, formatPercent, formatShortDay } from './format';
import { MealList } from './Meals';
import { SensitivityView } from './SensitivityView';
import { SleepView, VisitView } from './SleepAndVisit';
import { useWidth } from './useWidth';
import { language, tr } from './i18n';

const PERIODS = (): [number, string][] => [[7, tr('7 gün')], [14, tr('14 gün')], [30, tr('30 gün')], [90, tr('3 ay')]];
/** Bundan az ölçülen dönemin özeti yanıltabilir. */
const ENOUGH_COVERAGE = 70;
const BANDS = (): Record<Band['code'], [string, string]> => ({
  VERY_HIGH: ['very-high', tr('Çok yüksek')], HIGH: ['high', tr('Yüksek')], IN_RANGE: ['in-range', tr('Hedef aralıkta')], LOW: ['low', tr('Düşük')], VERY_LOW: ['very-low', tr('Çok düşük')],
});
const ADVICE_COLOR: Record<Advice['kind'], string> = { LOW: 'low', HIGH: 'high', VARIATION: 'high', GOAL: 'in-range', DATA: '' };

const limits = ({ fromMgDl: from, toMgDl: to }: Band) =>
  from === undefined ? tr('{0} mg/dL altı', to! + 1) : to === undefined ? tr('{0} mg/dL üstü', from - 1) : `${from}–${to} mg/dL`;
const perDay = (percent: number) => formatDuration((percent / 100) * 1440);

interface Loaded { report?: Report; meals?: MealOutcomes; insulin?: Sensitivity; sleep?: SleepReport; visit?: VisitSummary }
const SECTIONS = () => ({
  glucose: [tr('Şeker'), (days, signal) => fetchReport(days, signal).then((report) => ({ report }))],
  meals: [tr('Öğünler'), (days, signal) => fetchMeals(days, signal).then((meals) => ({ meals }))],
  insulin: [tr('İnsülin'), (_, signal) => fetchSensitivity(signal).then((insulin) => ({ insulin }))],
  sleep: [tr('Uyku'), (days, signal) => fetchSleep(days, signal).then((sleep) => ({ sleep }))],
  visit: [tr('Randevu'), (days, signal) => fetchVisit(days, signal).then((visit) => ({ visit }))],
} satisfies Record<string, [string, (days: number, signal: AbortSignal) => Promise<Loaded>]>);
type Section = keyof ReturnType<typeof SECTIONS>;
interface Result extends Loaded { section: Section; days: number; failed?: boolean }

export function ReportView({ personal, onSignedOut }: { personal: boolean; onSignedOut: () => void }) {
  const [section, setSection] = useState<Section>('glucose');
  const [days, setDays] = useState(14);
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<Result>();
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;

  const owner = useOwner();
  const may = useMay();
  const visible = (key: Section) => key === 'insulin' ? may('dose', 'history') : owner || key === 'glucose' || key === 'meals';
  useEffect(() => {
    const abort = new AbortController();
    SECTIONS()[section][1](days, abort.signal).then(
      (loaded) => { if (!abort.signal.aborted) setResult({ section, days, ...loaded }); },
      (e) => {
        if (abort.signal.aborted) return;
        if (e instanceof SignedOut) signedOut.current();
        else setResult({ section, days, failed: true });
      },
    );
    return () => abort.abort();
  }, [section, days, attempt]);

  // Başka dönemin sonucu yeni başlık altında görünmez.
  const current = result?.days === days && result.section === section ? result : undefined;
  const reload = () => setAttempt((n) => n + 1);
  return (
    <div className="report">
      <div className="segments full" role="group" aria-label={tr('Rapor türü')}>
        {(Object.keys(SECTIONS()) as Section[]).filter(visible).map((key) => <button key={key} aria-pressed={section === key} onClick={() => setSection(key)}>{SECTIONS()[key][0]}</button>)}
      </div>
      {/* Duyarlılık hep son 12 haftadan hesaplanır; kısa dönemde yeterli düzeltme birikmez. */}
      {section !== 'insulin' && (
        <div className="segments full" role="group" aria-label={tr('Dönem')}>
          {PERIODS().map(([n, label]) => <button key={n} aria-pressed={days === n} onClick={() => setDays(n)}>{label}</button>)}
        </div>
      )}
      {!current && <p role="status">{tr('Yükleniyor…')}</p>}
      {current?.failed && (
        <div role="alert" className="banner full">{tr('Rapor alınamadı. Arka ucun çalıştığını kontrol edin.')}{' '}<button onClick={() => { setResult(undefined); reload(); }}>{tr('Yeniden dene')}</button></div>
      )}
      {current?.report && <Content report={current.report} personal={personal} reload={reload} />}
      {current?.meals && <MealList key={days} outcomes={current.meals} personal={personal} />}
      {current?.insulin && <SensitivityView sensitivity={current.insulin} personal={personal} />}
      {current?.sleep && <SleepView key={`${days} ${result?.sleep?.usual?.sleepAt}`} report={current.sleep} personal={personal} reload={reload} />}
      {current?.visit && <VisitView summary={current.visit} personal={personal} />}
    </div>
  );
}

function Content({ report, personal, reload }: { report: Report; personal: boolean; reload: () => void }) {
  const { bands, target, previous } = report;
  const inRange = bands.find((b) => b.code === 'IN_RANGE');
  const write = useMay()('write');
  const change = previous && inRange && Math.round((inRange.percent - previous.inRangePercent) * 10) / 10;
  return (
    <>
      <div className="report-top full">
        <p className="meta">
          {tr('{0} – {1}. Ölçülen süre {2}, {3} günde veri var.', formatShortDay(report.from), formatShortDay(report.to), formatPercent(report.coveragePercent), report.daysWithData)}
          {!personal && tr(' Sentetik örnek veri.')}
        </p>
        <button className="no-print" onClick={() => window.print()}>{tr('Yazdır veya PDF kaydet')}</button>
      </div>
      {report.coveragePercent < ENOUGH_COVERAGE && !!bands.length && (
        <p className="banner full">
          {tr('Bu dönemin yalnız bir kısmı ölçüldü. Yüzdeler ölçülen süreye göredir; ölçülmeyen {0} hiçbir aralığa yazılmadı.', formatDuration(report.measuredMinutes / (report.coveragePercent / 100) - report.measuredMinutes))}
        </p>
      )}
      <section className="panel" aria-label={tr('Aralıkta geçen süre')}>
        <h2>{tr('Hedef aralıkta geçen süre')}</h2>
        {!inRange ? <p className="meta">{tr('Veri yok')}</p> : (
          <>
            <p className="big" data-testid="in-range">{formatPercent(inRange.percent)}</p>
            <p className="meta">
              {tr('Günde ortalama {0} · {1}–{2} mg/dL · Hedef en az {3}', perDay(inRange.percent), target.lowMgDl, target.highMgDl, formatPercent(target.goalPercent))}
              {change !== undefined && <><br />{change === 0 ? tr('Önceki {0} güne göre değişmedi', report.days)
                : change > 0 ? tr('Önceki {0} güne göre {1} puan arttı', report.days, formatNumber(change))
                : tr('Önceki {0} güne göre {1} puan azaldı', report.days, formatNumber(-change))}</>}
            </p>
            <div className="ranges" aria-hidden="true">
              {bands.map((b) => b.percent > 0 && <span key={b.code} className={BANDS()[b.code][0]} style={{ flexGrow: b.percent, flexBasis: 0 }} title={`${BANDS()[b.code][1]}: ${formatPercent(b.percent)}`} />)}
            </div>
            <table>
              <thead><tr className="meta"><th scope="col">{tr('Değer aralığı')}</th><th scope="col">{tr('Günde ortalama')}</th><th scope="col">{tr('Pay')}</th></tr></thead>
              <tbody>
                {[...bands].reverse().map((b) => (
                  <tr key={b.code} className={BANDS()[b.code][0]}>
                    <th scope="row"><span><strong>{BANDS()[b.code][1]}</strong>{' '}<span className="meta">{limits(b)}</span></span></th>
                    <td>{perDay(b.percent)}{' '}<span className="meta">{tr('toplam {0}', formatDuration(b.minutes < 60 ? b.minutes : Math.round(b.minutes / 60) * 60))}</span></td>
                    <td><strong>{formatPercent(b.percent)}</strong></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </>
        )}
        <TargetForm target={target} onSaved={reload} />
      </section>

      <section className="panel" aria-label={tr('Öneriler')}>
        <h2>{tr('Ne yapabilirsiniz?')}</h2>
        <p className="meta">{tr('Son {0} güne göre, önem sırasıyla.', report.adviceDays)}</p>
        <ul className="advice">
          {report.advice.map((a) => (
            <li key={a.title} className={ADVICE_COLOR[a.kind]}><h3>{a.title}</h3><p className="meta">{a.finding}</p><p>{a.action}</p></li>
          ))}
        </ul>
        {report.advice.some((a) => a.kind === 'LOW' || a.kind === 'HIGH') && (
          <p className="meta last">{tr('Bir seferde tek ayarı, küçük bir adımla değiştirin ve sonucu en az 3 gün izleyin. Öneriler ölçümlerdeki örüntüden çıkar; hastalık, egzersiz veya set sorunu gibi nedenleri siz ayırın.')}</p>
        )}
      </section>

      {!!report.hours.length && (
        <section className="panel full" aria-label={tr('Günün saatlerine göre')}>
          <h2>{tr('Günün saatlerine göre')}</h2>
          <HoursPlot hours={report.hours} target={target} />
          <DataTable head={[tr('Saat'), tr('Tipik'), tr('Yarısı'), tr("%80'i"), tr('Gün')]} rows={report.hours.map((h) => [`${String(h.hour).padStart(2, '0')}:00`, `${h.median}`, `${h.p25}–${h.p75}`, `${h.p10}–${h.p90}`, `${h.days}`])} />
        </section>
      )}
      {!!bands.length && (
        <section className="panel full" aria-label={tr('Gün gün')}>
          <h2>{tr('Gün gün hedef aralıkta geçen süre')}</h2>
          <DaysPlot daily={report.daily} goal={target.goalPercent} />
          <DataTable head={[tr('Gün'), tr('Altında'), tr('Hedefte'), tr('Üstünde'), tr('Ölçülen')]} rows={report.daily.map((d) => [formatShortDay(d.day),
            ...[d.belowPercent, d.inRangePercent, d.abovePercent].map((p) => (p === undefined ? tr('veri yok') : formatPercent(p))), formatDuration(d.measuredMinutes)])} />
        </section>
      )}

      {report.averageMgDl !== undefined && (
        <section className="panel" aria-label={tr('Özet değerler')}>
          <dl className="tiles">
            <div><dt className="meta">{tr('Ortalama şeker')}</dt><dd>{formatNumber(Math.round(report.averageMgDl))} <small>mg/dL</small></dd></div>
            {report.deviationMgDl !== undefined && <div><dt className="meta">{tr('Standart sapma')}</dt><dd>{formatNumber(Math.round(report.deviationMgDl))} <small>mg/dL</small></dd></div>}
            <div><dt className="meta">{tr('Değişkenlik (hedef en çok %36)')}</dt><dd>{formatPercent(report.variationPercent!)}</dd></div>
            <div><dt className="meta">{tr('Sensöre göre tahmini A1c')}</dt><dd>{report.estimatedA1cPercent === undefined ? <small>{tr('En az 14 günün %70\'i ölçülünce hesaplanır')}</small> : formatPercent(report.estimatedA1cPercent)}</dd></div>
            {report.lowEpisodes !== undefined && <div><dt className="meta">{tr('Düşük dönem')}</dt><dd>{tr('{0} kez', report.lowEpisodes)}</dd></div>}
            {report.highEpisodes !== undefined && <div><dt className="meta">{tr('Yüksek dönem')}</dt><dd>{tr('{0} kez', report.highEpisodes)}</dd></div>}
          </dl>
          {report.lowEpisodes !== undefined && <p className="meta last">{tr('En az 15 dakika hedefin altında veya üstünde kalınan her dönem bir kez sayılır.')}</p>}
          <p className="meta last">{tr('Tahmini A1c laboratuvar sonucunun yerini tutmaz.')}</p>
        </section>
      )}
      <Sources report={report} personal={personal} reload={reload} />
      {personal && write && <FileImport onChanged={reload} />}
    </>
  );
}

/** Grafiği göremeyen veya ekran okuyucu kullanan için aynı değerler. */
const DataTable = ({ head, rows }: { head: string[]; rows: string[][] }) => (
  <details className="data">
    <summary>{tr('Tablo olarak göster')}</summary>
    <table className="plain">
      <thead><tr className="meta">{head.map((h) => <th key={h} scope="col">{h}</th>)}</tr></thead>
      <tbody>{rows.map(([first, ...rest]) => <tr key={first}><th scope="row">{first}</th>{rest.map((v, i) => <td key={i}>{v}</td>)}</tr>)}</tbody>
    </table>
  </details>
);

function TargetForm({ target, onSaved }: { target: Target; onSaved: () => void }) {
  const may = useMay();
  const [open, setOpen] = useState(false);
  const [low, setLow] = useState(String(target.lowMgDl));
  const [high, setHigh] = useState(String(target.highMgDl));
  const [goal, setGoal] = useState(String(target.goalPercent));
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(undefined);
    saveTarget({ lowMgDl: Number(low), highMgDl: Number(high), goalPercent: Number(goal) })
      .then(() => { setOpen(false); onSaved(); }, (e: Error) => setError(e.message)).finally(() => setBusy(false));
  };
  if (!may('settings')) return null;
  if (!open) return <p className="last no-print"><button onClick={() => setOpen(true)}>{tr('Hedefi değiştir')}</button></p>;
  const field = (label: string, value: string, set: (v: string) => void, min: number, max: number) => (
    <label>{label}<input type="number" inputMode="numeric" step={1} min={min} max={max} required value={value} onChange={(e) => set(e.target.value)} /></label>
  );
  return (
    <form className="target" onSubmit={submit}>
      <div className="when">
        {field(tr('Alt sınır (mg/dL)'), low, setLow, 60, 110)}
        {field(tr('Üst sınır (mg/dL)'), high, setHigh, 120, 240)}
        {field(tr('En az süre (%)'), goal, setGoal, 10, 100)}
      </div>
      <p className="meta">{tr('Çoğu yetişkin için yaygın hedef 70–180 mg/dL aralığında en az %70\'tir. Gebelikte ve ileri yaşta farklıdır.')}</p>
      {error && <p role="alert" className="banner">{error}</p>}
      <p><button type="submit" disabled={busy}>{tr('Hedefi kaydet')}</button> <button type="button" onClick={() => setOpen(false)}>{tr('Vazgeç')}</button></p>
    </form>
  );
}

function Sources({ report, personal, reload }: { report: Report; personal: boolean; reload: () => void }) {
  const [asking, setAsking] = useState<string>();
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const remove = (name: string) => {
    setBusy(true);
    setError(undefined);
    deleteGlucoseSource(name).then(() => { setAsking(undefined); reload(); }, (e: Error) => setError(e.message)).finally(() => setBusy(false));
  };
  return (
    <section className="panel sources" aria-label={tr('Veri kaynakları')}>
      <h2>{tr('Veri kaynakları')}</h2>
      {!report.sources.length && <p className="meta">{tr('Bu dönemde sensör ölçümü yok.')}</p>}
      <ul>
        {report.sources.map((s) => (
          <li key={s.name}>
            <span>{s.name}<span className="meta">{' '}{tr('· {0} ölçüm', s.readings.toLocaleString(language()))}</span></span>
            {personal && <button className="no-print" onClick={() => setAsking(s.name)}>{tr('Sil')}</button>}
          </li>
        ))}
      </ul>
      {asking && (
        <div className="banner" role="group" aria-label={tr('Silme onayı')}>
          <p>{tr('{0} kaynağından kaydedilmiş bütün ölçümler, yalnız bu dönem değil, kalıcı olarak silinir ve geri alınamaz.', asking)}</p>
          <button disabled={busy} onClick={() => remove(asking)}>{tr('Evet, sil')}</button><button disabled={busy} onClick={() => setAsking(undefined)}>{tr('Hayır, kalsın')}</button>
        </div>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
      <p className="meta last">{tr('Rapor yalnız sensör ölçümlerini kullanır; parmak ucu ölçümleri katılmaz. İki ölçüm arası 16 dakikayı geçerse aradaki süre ölçülmemiş sayılır.')}</p>
    </section>
  );
}

const pointerX = (e: PointerEvent<SVGSVGElement>) => e.clientX - e.currentTarget.getBoundingClientRect().left;

/** Saat saat tipik değer ve yayılım. Ölçümü olmayan saatte çizgi kesilir. */
function HoursPlot({ hours, target }: { hours: HourBand[]; target: Target }) {
  const [ref, width] = useWidth();
  const [selected, setSelected] = useState<HourBand>();
  const left = 40, right = 12, top = 10, base = 210, height = 236;
  const max = Math.max(250, ...hours.map((h) => h.p90)), min = Math.min(50, ...hours.map((h) => h.p10));
  const x = (hour: number) => left + ((hour + 0.5) / 24) * (width - left - right);
  const y = (v: number) => top + (1 - (v - min) / (max - min)) * (base - top);
  const runs: HourBand[][] = [];
  for (const h of hours) {
    const run = runs.at(-1);
    if (run && run.at(-1)!.hour === h.hour - 1) run.push(h);
    else runs.push([h]);
  }
  const line = (run: HourBand[], key: 'median' | 'p10' | 'p25' | 'p75' | 'p90') => run.map((h) => `${x(h.hour)} ${y(h[key])}`).join('L');
  const area = (run: HourBand[], low: 'p10' | 'p25', high: 'p75' | 'p90') => `M${line(run, high)}L${line([...run].reverse(), low)}Z`;
  const pick = (e: PointerEvent<SVGSVGElement>) => {
    const px = pointerX(e);
    setSelected(hours.reduce((a, b) => (Math.abs(x(b.hour) - px) < Math.abs(x(a.hour) - px) ? b : a)));
  };
  const two = (h: number) => `${String(h).padStart(2, '0')}:00`;
  const highest = hours.reduce((a, b) => (b.median > a.median ? b : a)), lowest = hours.reduce((a, b) => (b.median < a.median ? b : a));
  return (
    <>
      <svg ref={ref} className="plot" height={height} role="img" onPointerMove={pick} onPointerDown={pick}
        aria-label={tr('Saatlere göre tipik şeker. En yüksek {0}, {1} mg/dL. En düşük {2}, {3} mg/dL.', two(highest.hour), highest.median, two(lowest.hour), lowest.median)}>
        <rect x={left} y={y(target.highMgDl)} width={width - left - right} height={y(target.lowMgDl) - y(target.highMgDl)} className="band" />
        {[target.lowMgDl, target.highMgDl, 250].map((v) => (
          <g key={v}><line x1={left} x2={width - right} y1={y(v)} y2={y(v)} className="grid" /><text x={left - 6} y={y(v) + 4} textAnchor="end">{v}</text></g>
        ))}
        {runs.map((run) => (
          <g key={run[0].hour}>
            <path d={area(run, 'p10', 'p90')} className="wide-band" />
            <path d={area(run, 'p25', 'p75')} className="mid-band" />
            <path d={`M${line(run, 'median')}`} className="median" />
            {run.length === 1 && <circle cx={x(run[0].hour)} cy={y(run[0].median)} r={4} className="dot" />}
          </g>
        ))}
        {[0, 6, 12, 18, 24].map((h) => (
          <text key={h} x={left + (h / 24) * (width - left - right)} y={base + 20} textAnchor={h === 0 ? 'start' : h === 24 ? 'end' : 'middle'}>{two(h)}</text>
        ))}
        {selected && <line x1={x(selected.hour)} x2={x(selected.hour)} y1={top} y2={base} className="cursor" />}
      </svg>
      <p className="meta" aria-live="polite">
        {selected ? tr('{0}–{1}: tipik {2} mg/dL, sürenin yarısı {3}–{4}, yüzde 80\'i {5}–{6} arasında ({7} gün)', two(selected.hour), two(selected.hour + 1), selected.median, selected.p25, selected.p75, selected.p10, selected.p90, selected.days)
          : tr('Çizgi tipik (ortanca) değer; koyu alan sürenin yarısı, açık alan yüzde 80\'i. Saatin değerlerini görmek için dokunun.')}
      </p>
    </>
  );
}

/** Her gün bir sütun; ölçülmeyen gün boş kalır, yarıdan az ölçülen gün soluk çizilir. */
function DaysPlot({ daily, goal }: { daily: ReportDay[]; goal: number }) {
  const [ref, width] = useWidth();
  const [selected, setSelected] = useState<ReportDay>();
  const left = 40, right = 12, top = 12, base = 142, height = 168;
  const slot = (width - left - right) / daily.length;
  const bar = Math.min(24, Math.max(1, slot - 2));
  const y = (p: number) => base - (p / 100) * (base - top);
  const pick = (e: PointerEvent<SVGSVGElement>) =>
    setSelected(daily[Math.max(0, Math.min(daily.length - 1, Math.floor((pointerX(e) - left) / slot)))]);
  const measured = daily.filter((d) => d.inRangePercent !== undefined);
  return (
    <>
      <svg ref={ref} className="plot" height={height} role="img" onPointerMove={pick} onPointerDown={pick}
        aria-label={tr('Gün gün hedef aralıkta geçen süre. Ölçülen {0} günden {1} tanesinde hedefe ulaşıldı.', measured.length, measured.filter((d) => d.inRangePercent! >= goal).length)}>
        {[0, 50, 100].map((p) => <g key={p}><line x1={left} x2={width - right} y1={y(p)} y2={y(p)} className="grid" /><text x={left - 6} y={y(p) + 4} textAnchor="end">{formatPercent(p)}</text></g>)}
        {daily.map((d, i) => d.inRangePercent !== undefined && (
          <path key={d.day} className={d.measuredMinutes < 720 ? 'bar weak' : 'bar'} d={column(left + i * slot + (slot - bar) / 2, y(d.inRangePercent), bar, base)} />
        ))}
        <line x1={left} x2={width - right} y1={y(goal)} y2={y(goal)} className="limit" />
        {selected && <line x1={left + (daily.indexOf(selected) + 0.5) * slot} x2={left + (daily.indexOf(selected) + 0.5) * slot} y1={top} y2={base} className="cursor" />}
        <text x={left} y={base + 20}>{formatShortDay(daily[0].day)}</text>
        <text x={width - right} y={base + 20} textAnchor="end">{formatShortDay(daily[daily.length - 1].day)}</text>
      </svg>
      <p className="meta" aria-live="polite">
        {!selected ? tr('Kesikli çizgi hedefiniz ({0}). Soluk sütun yarıdan az ölçülen, boş yer ölçülmeyen gündür. Günü görmek için dokunun.', formatPercent(goal))
          : selected.inRangePercent === undefined ? tr('{0}: ölçüm yok', formatShortDay(selected.day))
          : tr('{0}: aralıkta {1}, altında {2}, üstünde {3} ({4} ölçüldü)', formatShortDay(selected.day), formatPercent(selected.inRangePercent), formatPercent(selected.belowPercent!), formatPercent(selected.abovePercent!), formatDuration(selected.measuredMinutes))}
      </p>
    </>
  );
}

/** Üst köşeleri yuvarlak sütun. */
function column(x: number, y: number, width: number, base: number) {
  const r = Math.min(4, width / 2, Math.max(0, base - y));
  return `M${x} ${base}V${y + r}q0 ${-r} ${r} ${-r}h${width - 2 * r}q${r} 0 ${r} ${r}V${base}Z`;
}
