import { useLayoutEffect, useRef, useState, type PointerEvent } from 'react';
import type { CareEvent, Forecast, Target } from './api';
import { formatNumber, formatTime, glucoseText } from './format';
import { Icon } from './Icon';
import { tr } from './i18n';
import { BREAK_MS, depth, levelOf, levelText, limitsNote, limitsOf, limitsText, outside, shownLevels, TICKS, URGENT } from './limits';

const DAY_MS = 86_400_000;
/** 5 dakikada bir gelen noktalar ayrı görünsün diye en az aralık; sığmayan gün yana kaydırılır. */
const STEP_PX = 6.4;
/** Yan yana işaretlerin ve yazılarının birbirine binmemesi için en az aralıklar. */
const MARK_PX = 11, LABEL_PX = 44;
const HOURS = Array.from({ length: 25 }, (_, h) => h);

export function chartSummary(readings: CareEvent[]) {
  if (!readings.length) return tr('Şeker grafiği. Bu gün için şeker verisi yok.');
  const values = readings.map((r) => r.value!);
  const sensor = readings.filter((r) => r.type === 'sensor').length;
  const last = readings[readings.length - 1];
  return tr('Şeker grafiği, mg/dL. {0} sensör ve {1} parmak ucu ölçümü. ', sensor, readings.length - sensor) +
    tr('En düşük {0}, en yüksek {1}, son {2}, saat {3}. ', Math.min(...values), Math.max(...values), last.value!, formatTime(last.effectiveAt)) +
    tr('Ölçümlerin, öğünlerin ve dozların listesi aşağıdaki kayıtlardadır.');
}

interface Mark { id: string; x: number; label?: string; solid: boolean; small: boolean }

/** Öğün veya doz şeridindeki işaretler. Miktarı bilinmeyen ya da toplama katılmayan kayıt boş çizilir ve "?" alır.
    Bazal ve uzun etkili insülin çizilmez: şekerdeki ani değişimi açıklamaz. */
export function laneMarks(events: CareEvent[], type: 'meal' | 'insulin', x: (iso: string) => number): Mark[] {
  const marks: Mark[] = [];
  let lastLabel = -Infinity;
  for (const e of events) {
    if (e.type !== type || e.carriedOver || e.delivery === 'basal' || e.delivery === 'longActing' || e.status === 'recommended' || e.status === 'cancelled') continue;
    const at = Math.max(x(e.effectiveAt), (marks.at(-1)?.x ?? -Infinity) + MARK_PX);
    const small = e.delivery === 'microbolus';
    const known = type === 'meal' ? e.consumedCarbsG : e.countedUnits;
    const reported = known ?? e.deliveredUnits ?? e.requestedUnits;
    const text = (reported === undefined ? '' : formatNumber(reported)) + (known === undefined ? '?' : '') + (type === 'meal' ? ' g' : '');
    const label = !small && at - lastLabel >= LABEL_PX ? text : undefined;
    if (label) lastLabel = at;
    marks.push({ id: e.id, x: at, label, solid: known !== undefined, small });
  }
  return marks;
}

export function GlucoseChart({ readings, events = [], day, hidden = [], target, forecast, live = false }: {
  readings: CareEvent[]; events?: CareEvent[]; day: string; hidden?: string[]; target?: Target; forecast?: Forecast;
  /** Bugünün grafiği: geriye kaydırılınca en yeni ölçüme dönme düğmesi çıkar. */
  live?: boolean;
}) {
  const box = useRef<HTMLDivElement>(null);
  const [visible, setVisible] = useState(600);
  const [selected, setSelected] = useState<CareEvent>();
  const [away, setAway] = useState(false);
  useLayoutEffect(() => {
    const node = box.current;
    if (!node || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => setVisible(node.clientWidth));
    observer.observe(node);
    return () => observer.disconnect();
  }, []);

  // Üstte şeker eğrisi, altında aynı saat ekseninde öğün ve doz şeritleri.
  const axis = 44, left = 10, right = 22, top = 10, base = 230;
  // Paylaşılmayan türün boş şeridi "kayıt yok" gibi okunmasın.
  const meal = !hidden.includes('meals'), insulin = !hidden.includes('insulin');
  const mealY = base + 50, insulinY = meal ? mealY + 34 : mealY, height = insulin ? insulinY + 18 : meal ? mealY + 18 : base + 26;
  const width = Math.max(visible, 288 * STEP_PX + left + right);
  const start = Date.parse(`${day}T00:00:00+03:00`);
  const limits = limitsOf(target);
  const at = (t: number) => left + ((t - start) / DAY_MS) * (width - left - right);
  const x = (iso: string) => at(Date.parse(iso));
  const y = (v: number) => top + depth(v) * (base - top);
  const hourX = (h: number) => left + (h / 24) * (width - left - right);

  const sensor = readings.filter((r) => r.type === 'sensor');
  const latest = sensor.at(-1);
  const parts = outside(sensor.map((r) => ({ t: Date.parse(r.effectiveAt), value: r.value! })), limits, at, y);
  let path = '';
  let previous = 0;
  for (const r of sensor) {
    const t = Date.parse(r.effectiveAt);
    path += `${t - previous <= BREAK_MS ? 'L' : 'M'}${x(r.effectiveAt)} ${y(r.value!)}`;
    previous = t;
  }
  const meals = laneMarks(events, 'meal', x);
  const doses = laneMarks(events, 'insulin', x);

  // Tahmin, ekrandaki son ölçümden başlamıyorsa eskidir; çizilmez. Gece yarısından sonrası bu günün eksenine sığmaz.
  const from = forecast?.start && latest && Date.parse(forecast.start.at) === Date.parse(latest.effectiveAt) ? Date.parse(latest.effectiveAt) : undefined;
  const ahead = from === undefined ? [] : [{ t: from, mgDl: latest!.value!, low: latest!.value!, high: latest!.value! },
    ...forecast!.points.map((p) => ({ ...p, t: from + p.minutes * 60_000 }))].filter((p) => p.t <= start + DAY_MS);
  const join = (points: string[]) => points.map((p, i) => `${i ? 'L' : 'M'}${p}`).join('');
  const aheadLine = join(ahead.map((p) => `${at(p.t)} ${y(p.mgDl)}`));
  const aheadArea = join([...ahead.map((p) => `${at(p.t)} ${y(p.high)}`), ...[...ahead].reverse().map((p) => `${at(p.t)} ${y(p.low)}`)]);

  // Grafik en yeni ölçümde, tahmin varsa onun sonunda açılır. Geriye kaydıran kişi yeni ölçüm gelince yerinden oynatılmaz.
  const newest = readings.at(-1)?.effectiveAt;
  const end = newest && Math.max(x(newest), ahead.length > 1 ? at(ahead.at(-1)!.t) : 0) + 28;
  const goLive = () => { if (box.current && end) box.current.scrollLeft = end - box.current.clientWidth; setAway(false); };
  useLayoutEffect(() => { if (!away) goLive(); }, [end, width, visible]);
  const scrolled = () => {
    if (live && box.current && newest) setAway(box.current.scrollLeft + box.current.clientWidth < x(newest) - ((width - left - right) / 48));
  };

  const pick = (event: PointerEvent<SVGSVGElement>) => {
    const px = event.clientX - event.currentTarget.getBoundingClientRect().left;
    let best: CareEvent | undefined;
    for (const r of readings) if (!best || Math.abs(x(r.effectiveAt) - px) < Math.abs(x(best.effectiveAt) - px)) best = r;
    setSelected(best);
  };

  return (
    <>
      <div className="chart">
        <svg aria-hidden="true" width={axis} height={height}>
          {TICKS.map((v) => <text key={v} x={axis - 8} y={y(v) + 4} textAnchor="end">{v}</text>)}
          {meal && <g className="lane-meal" transform={`translate(${axis - 26} ${mealY - 9})`}><Icon name="meal" size={18} /></g>}
          {insulin && <g className="lane-insulin" transform={`translate(${axis - 26} ${insulinY - 9})`}><Icon name="insulin" size={18} /></g>}
        </svg>
        <div ref={box} className="scroll" onScroll={scrolled} tabIndex={0} role="group" aria-label={tr('Şeker grafiği, yana kaydırılır')}>
          <svg role="img" aria-label={chartSummary(readings)} width={width} height={height} onPointerMove={pick} onPointerDown={pick}>
            <rect x={0} y={y(limits.high)} width={width} height={y(limits.low) - y(limits.high)} className="band" />
            {HOURS.map((h) => <line key={h} x1={hourX(h)} x2={hourX(h)} y1={top} y2={base} className="grid" />)}
            {[...TICKS.map(y), ...(meal ? [mealY] : []), ...(insulin ? [insulinY] : [])].map((v) => <line key={v} x1={0} x2={width} y1={v} y2={v} className="grid" />)}
            {HOURS.map((h) => (
              <text key={h} x={hourX(h)} y={base + 18} textAnchor={h === 0 ? 'start' : 'middle'}>{`${String(h).padStart(2, '0')}:00`}</text>
            ))}
            <line x1={0} x2={width} y1={y(URGENT)} y2={y(URGENT)} className="urgent-line" />
            {parts.map((p) => <path key={p.area} d={p.area} className={`beyond ${p.level}`} />)}
            {ahead.length > 1 && <><path d={aheadArea} className="ahead-band" /><path d={aheadLine} className="ahead" /></>}
            <path d={path} className="line" />
            {parts.map((p) => <path key={p.line} d={p.line} className={`beyond-line ${p.level}`} />)}
            {sensor.map((r) => {
              const level = levelOf(r.value!, limits);
              return <circle key={r.id} cx={x(r.effectiveAt)} cy={y(r.value!)} r={level === 'urgent' ? 3.6 : 2.3} className={`dot ${level}`} />;
            })}
            {latest && <circle cx={x(latest.effectiveAt)} cy={y(latest.value!)} r={6} className={`latest ${levelOf(latest.value!, limits)}`} />}
            {readings.filter((r) => r.type === 'fingerstick').map((r) => (
              <rect key={r.id} x={x(r.effectiveAt) - 5} y={y(r.value!) - 5} width={10} height={10} className="diamond"
                transform={`rotate(45 ${x(r.effectiveAt)} ${y(r.value!)})`} />
            ))}
            {meals.map((m) => (
              <g key={m.id}>
                <circle cx={m.x} cy={mealY} r={5.5} className={m.solid ? 'mark-meal' : 'mark-meal hollow'} />
                <Label mark={m} y={mealY - 5} />
              </g>
            ))}
            {doses.map((m) => (
              <g key={m.id}>
                {m.small ? <circle cx={m.x} cy={insulinY} r={2} className="mark-insulin" />
                  : <rect x={m.x - 4} y={insulinY - 9} width={8} height={18} rx={4} className={m.solid ? 'mark-insulin' : 'mark-insulin hollow'} />}
                <Label mark={m} y={insulinY - 5} />
              </g>
            ))}
            {selected && <line x1={x(selected.effectiveAt)} x2={x(selected.effectiveAt)} y1={top} y2={base} className="cursor" />}
          </svg>
        </div>
      </div>
      {live && away && <button className="to-live" onClick={goLive}>{tr('Canlıya dön')}</button>}
      <p className="legend meta">
        <span><svg aria-hidden="true" width="24" height="10"><path d="M3 5h18" className="line" /><path d="M3 5h0M12 5h0M21 5h0" className="dots" /></svg>{tr('Sensör')}</span>
        <span><svg aria-hidden="true" width="14" height="14"><path d="M7 1.5l5.5 5.5L7 12.5 1.5 7z" className="diamond" /></svg>{tr('Parmak ucu')}</span>
        {ahead.length > 1 && <span><svg aria-hidden="true" width="24" height="12"><rect width="24" height="12" rx="3" className="ahead-band" /><path d="M1 6h22" className="ahead" /></svg>{tr('Tahmin')}</span>}
        <span><svg aria-hidden="true" width="16" height="12"><rect width="16" height="12" rx="3" className="band" /></svg>{limitsText(limits)}</span>
        {shownLevels(limits).map((level) => (
          <span key={level}><svg aria-hidden="true" width="14" height="14"><rect x={level === 'urgent' ? 1 : 3} y={level === 'urgent' ? 1 : 3} width={level === 'urgent' ? 12 : 8} height={level === 'urgent' ? 12 : 8} rx="6" className={`dot ${level}`} /></svg>{levelText(level)}</span>
        ))}
      </p>
      <p className="meta">{limitsNote(limits)}</p>
      <p className="meta" aria-live="polite">
        {!readings.length ? tr('Bu gün için şeker verisi yok.')
          : selected ? `${formatTime(selected.effectiveAt)} · ${glucoseText(selected)} · ${[selected.type === 'sensor' ? tr('Sensör') : tr('Parmak ucu'), levelText(levelOf(selected.value!, limits))].filter(Boolean).join(' · ')}`
          : tr('Değer görmek için grafiğe dokunun, önceki saatler için kaydırın. Çizgideki boşluk veri olmadığını gösterir.')}
      </p>
    </>
  );
}

/** Miktar, işaretin soluna yazılır; günün başında sığmazsa sağına. */
function Label({ mark, y }: { mark: Mark; y: number }) {
  if (!mark.label) return null;
  const right = mark.x < LABEL_PX;
  return <text className="strong" x={mark.x + (right ? 10 : -10)} y={y} textAnchor={right ? 'start' : 'end'}>{mark.label}</text>;
}
