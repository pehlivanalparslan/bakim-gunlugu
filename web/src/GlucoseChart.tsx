import { useLayoutEffect, useRef, useState, type PointerEvent } from 'react';
import type { CareEvent } from './api';
import { formatTime } from './format';

const DAY_MS = 86_400_000;
/** İki sensör örneği arası bundan uzunsa çizgi kesilir; eksik veri uydurulmaz. */
const BREAK_MS = 11 * 60_000;
/** 5 dakikada bir gelen noktalar ayrı görünsün diye en az aralık; sığmayan gün yana kaydırılır. */
const STEP_PX = 6;
const LEVELS = [100, 150, 200, 250];
const HOURS = Array.from({ length: 25 }, (_, h) => h);

export function chartSummary(readings: CareEvent[]) {
  if (!readings.length) return 'Glukoz grafiği. Bu gün için glukoz verisi yok.';
  const values = readings.map((r) => r.value!);
  const sensor = readings.filter((r) => r.type === 'sensor').length;
  const last = readings[readings.length - 1];
  return `Glukoz grafiği, mg/dL. ${sensor} sensör ve ${readings.length - sensor} parmak ucu ölçümü. ` +
    `En düşük ${Math.min(...values)}, en yüksek ${Math.max(...values)}, son ${last.value}, saat ${formatTime(last.effectiveAt)}. ` +
    'Ölçümlerin listesi aşağıdaki zaman çizelgesindedir.';
}

export function GlucoseChart({ readings, day }: { readings: CareEvent[]; day: string }) {
  const box = useRef<HTMLDivElement>(null);
  const [visible, setVisible] = useState(600);
  const [selected, setSelected] = useState<CareEvent>();
  useLayoutEffect(() => {
    const node = box.current;
    if (!node || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => setVisible(node.clientWidth));
    observer.observe(node);
    return () => observer.disconnect();
  }, []);

  const height = 220, left = 8, right = 8, top = 10, bottom = 22;
  const width = Math.max(visible, 288 * STEP_PX + left + right);
  const start = Date.parse(`${day}T00:00:00+03:00`);
  const max = Math.max(250, ...readings.map((r) => r.value!));
  const min = Math.min(50, ...readings.map((r) => r.value!));
  const x = (iso: string) => left + ((Date.parse(iso) - start) / DAY_MS) * (width - left - right);
  const y = (v: number) => top + (1 - (v - min) / (max - min)) * (height - top - bottom);

  const sensor = readings.filter((r) => r.type === 'sensor');
  let path = '';
  let previous = 0;
  for (const r of sensor) {
    const t = Date.parse(r.effectiveAt);
    path += `${t - previous <= BREAK_MS ? 'L' : 'M'}${x(r.effectiveAt)} ${y(r.value!)}`;
    previous = t;
  }

  // Grafik en yeni ölçümde açılır.
  const newest = readings.at(-1)?.effectiveAt;
  useLayoutEffect(() => {
    if (box.current && newest) box.current.scrollLeft = x(newest) + 24 - box.current.clientWidth;
  }, [newest, width]);

  const pick = (event: PointerEvent<SVGSVGElement>) => {
    const px = event.clientX - event.currentTarget.getBoundingClientRect().left;
    let best: CareEvent | undefined;
    for (const r of readings) if (!best || Math.abs(x(r.effectiveAt) - px) < Math.abs(x(best.effectiveAt) - px)) best = r;
    setSelected(best);
  };

  return (
    <section className="panel">
      <p className="legend meta">
        <span><b className="sensor">●</b> Sensör</span>
        <span><b className="stick">◆</b> Parmak ucu</span>
        <span>Birim: mg/dL</span>
      </p>
      <div className="chart">
      <svg aria-hidden="true" width={28} height={height}>
        {LEVELS.map((v) => <text key={v} x={24} y={y(v) + 4} textAnchor="end">{v}</text>)}
      </svg>
      <div ref={box} className="scroll" tabIndex={0} role="group" aria-label="Glukoz grafiği, yana kaydırılır">
      <svg role="img" aria-label={chartSummary(readings)} width={width} height={height} onPointerMove={pick} onPointerDown={pick}>
        {LEVELS.map((v) => <line key={v} x1={0} x2={width} y1={y(v)} y2={y(v)} className="grid" />)}
        {HOURS.map((h) => (
          <text key={h} x={left + (h / 24) * (width - left - right)} y={height - 4} textAnchor={h === 0 ? 'start' : h === 24 ? 'end' : 'middle'}>
            {`${String(h).padStart(2, '0')}:00`}
          </text>
        ))}
        <path d={path} className="line" />
        {sensor.map((r) => <circle key={r.id} cx={x(r.effectiveAt)} cy={y(r.value!)} r={2} className="dot" />)}
        {readings.filter((r) => r.type === 'fingerstick').map((r) => (
          <rect key={r.id} x={x(r.effectiveAt) - 5} y={y(r.value!) - 5} width={10} height={10} className="diamond"
            transform={`rotate(45 ${x(r.effectiveAt)} ${y(r.value!)})`} />
        ))}
        {selected && <line x1={x(selected.effectiveAt)} x2={x(selected.effectiveAt)} y1={top} y2={height - bottom} className="cursor" />}
      </svg>
      </div>
      </div>
      <p className="meta" aria-live="polite">
        {!readings.length ? 'Bu gün için glukoz verisi yok.'
          : selected ? `${formatTime(selected.effectiveAt)} · ${selected.value} mg/dL · ${selected.type === 'sensor' ? 'Sensör' : 'Parmak ucu'}`
          : 'Değer görmek için grafiğe dokunun, önceki saatler için kaydırın. Çizgideki boşluk veri olmadığını gösterir.'}
      </p>
    </section>
  );
}
