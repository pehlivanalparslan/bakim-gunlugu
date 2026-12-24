import { useState } from 'react';
import type { MealOutcome, MealOutcomes, Target } from './api';
import { formatDateTime, formatNumber, formatShortDay } from './format';
import { useWidth } from './useWidth';

const PAGE = 20;

export const bolusText = ({ units, minutesBefore: m }: NonNullable<MealOutcome['bolus']>) =>
  `${formatNumber(units)} ünite, ${m === 0 ? 'yemekle birlikte' : `yemekten ${Math.abs(m)} dakika ${m > 0 ? 'önce' : 'sonra'}`}`;

/** Grafik öğünden yarım saat önce başlar. */
const inPlot = (bolus: NonNullable<MealOutcome['bolus']>) => bolus.minutesBefore <= 30;

/** Her öğünden sonra şekerin gidişi ve bolusun zamanı. Hesap yalnız arka uçtadır. */
export function MealList({ outcomes, personal }: { outcomes: MealOutcomes; personal: boolean }) {
  const [highestFirst, setHighestFirst] = useState(false);
  const [shown, setShown] = useState(PAGE);
  const { meals, timing, target } = outcomes;
  // Yükselişi hesaplanamayan öğün sıralamaya girmez, sıfır sayılmaz.
  const list = highestFirst ? meals.filter((m) => m.riseMgDl !== undefined).sort((a, b) => b.riseMgDl! - a.riseMgDl!) : meals;
  const order = (highest: boolean) => { setHighestFirst(highest); setShown(PAGE); };
  return (
    <>
      <p className="meta full">{formatShortDay(outcomes.from)} – {formatShortDay(outcomes.to)}, {meals.length} öğün.{!personal && ' Sentetik örnek veri.'}</p>
      <section className="panel full" aria-label="Bolus zamanı">
        <h2>Bolusu ne zaman yaptınız?</h2>
        {timing.early && timing.late && (
          <dl className="tiles">
            <div><dt className="meta">En az 10 dakika önce</dt><dd>+{timing.early.medianRiseMgDl} <small>mg/dL, {timing.early.meals} öğün</small></dd></div>
            <div><dt className="meta">Daha geç</dt><dd>+{timing.late.medianRiseMgDl} <small>mg/dL, {timing.late.meals} öğün</small></dd></div>
          </dl>
        )}
        <p className="last">{timing.text}</p>
        <p className="meta last">{timing.note}</p>
      </section>
      {outcomes.similar.length > 0 && (
        <section className="panel full" aria-label="Benzer öğünler">
          <h2>Benzer öğünler</h2>
          <p className="meta">Aynı adla kaydettiğiniz öğünler. Karşılaştırmak istediklerinize aynı adı verin.</p>
          <table className="plain">
            <thead><tr className="meta"><th scope="col">Öğün</th><th scope="col">Ortanca yükseliş</th><th scope="col">En az – en çok</th></tr></thead>
            <tbody>
              {outcomes.similar.map((s) => (
                <tr key={s.name}>
                  <th scope="row"><span><strong>{s.name}</strong>{' '}<span className="meta">
                    {[`${s.meals} öğün, ${s.measured} ölçülen`, s.lows > 0 && `${s.lows} öğünden sonra düşük`, s.withEvents > 0 && `${s.withEvents} öğün egzersiz veya hastalıkla aynı zamanda`].filter(Boolean).join(' · ')}
                  </span></span></th>
                  <td>{s.medianRiseMgDl === undefined ? 'veri yetersiz' : `+${s.medianRiseMgDl} mg/dL`}</td>
                  <td>{s.lowestRiseMgDl === undefined ? '' : `+${s.lowestRiseMgDl} – +${s.highestRiseMgDl}`}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="meta last">Fark tek başına öğünden kaynaklanmayabilir; porsiyon, bolus zamanı, egzersiz ve hastalık da değiştirir.</p>
        </section>
      )}
      {!!meals.length && (
        <div className="segments full" role="group" aria-label="Sıralama">
          <button aria-pressed={!highestFirst} onClick={() => order(false)}>En yeni</button>
          <button aria-pressed={highestFirst} onClick={() => order(true)}>En çok yükselten</button>
        </div>
      )}
      {!list.length && <p className="meta full">{meals.length ? 'Yükselişi hesaplanabilen öğün yok.' : 'Bu dönemde öğün kaydı yok. Öğünleri Günlük sekmesinden ekleyebilirsiniz.'}</p>}
      {list.slice(0, shown).map((meal) => <MealCard key={meal.id} meal={meal} target={target} />)}
      {list.length > shown && <p className="full no-print"><button onClick={() => setShown(shown + PAGE)}>Daha fazla göster ({list.length - shown})</button></p>}
    </>
  );
}

function MealCard({ meal, target }: { meal: MealOutcome; target: Target }) {
  const name = meal.name ?? 'Öğün';
  return (
    <article className="panel meal-outcome" aria-label={`${name}, ${formatDateTime(meal.at)}`}>
      <p className="meta">{formatDateTime(meal.at)}{meal.carbsG !== undefined && ` · ${formatNumber(meal.carbsG)} g karbonhidrat`}</p>
      <h3>{name}</h3>
      {meal.riseMgDl !== undefined
        ? <p><strong className="rise">+{meal.riseMgDl}</strong> mg/dL <span className="meta">({meal.startMgDl} → {meal.peakMgDl}, tepe {meal.peakMinute}. dakikada)</span></p>
        : meal.startMgDl !== undefined && <p>Başlangıç {meal.startMgDl} mg/dL</p>}
      {meal.lowestMgDl !== undefined && <p className="low-after">Düşük: {meal.lowestMinute}. dakikada {meal.lowestMgDl} mg/dL</p>}
      {meal.bolus && <p>{inPlot(meal.bolus) && <span className="bolus-key" aria-hidden="true" />}Bolus {bolusText(meal.bolus)}</p>}
      {meal.points.length > 1 && <Curve meal={meal} target={target} />}
      {meal.notes.map((note) => <p key={note} className="meta">{note}</p>)}
      {meal.same && <p className="meta">Bu adla {meal.same.meals} öğün var; ortanca yükseliş {meal.same.medianRiseMgDl} mg/dL.</p>}
    </article>
  );
}

/** Öğünden 30 dakika önceden 4 saat sonrasına. Yarım saatten uzun boşlukta çizgi kesilir. */
function Curve({ meal, target }: { meal: MealOutcome; target: Target }) {
  const [ref, width] = useWidth();
  const { points, bolus } = meal;
  const left = 36, right = 8, top = 8, base = 98, height = 120;
  const values = points.map((p) => p.mgDl);
  const max = Math.max(200, ...values), min = Math.min(60, ...values);
  const x = (minute: number) => left + ((minute + 30) / 270) * (width - left - right);
  const y = (v: number) => top + (1 - (v - min) / (max - min)) * (base - top);
  const path = points.map((p, i) => `${i && p.minute - points[i - 1].minute <= 30 ? 'L' : 'M'}${x(p.minute)} ${y(p.mgDl)}`).join('');
  return (
    <svg ref={ref} className="plot" height={height} role="img" aria-label={`Öğün çevresinde şeker: en düşük ${Math.min(...values)}, en yüksek ${Math.max(...values)} mg/dL.`}>
      <rect x={left} y={y(target.highMgDl)} width={width - left - right} height={y(target.lowMgDl) - y(target.highMgDl)} className="band" />
      {[target.lowMgDl, target.highMgDl].map((v) => <text key={v} x={left - 6} y={y(v) + 4} textAnchor="end">{v}</text>)}
      <line x1={x(0)} x2={x(0)} y1={top} y2={base} className="limit" />
      {bolus && inPlot(bolus) && <circle cx={x(-bolus.minutesBefore)} cy={base} r={4} className="bolus-mark" />}
      <path d={path} className="median" />
      <text x={x(0)} y={base + 18} textAnchor="middle">öğün</text>
      {[60, 120, 180, 240].map((m) => <text key={m} x={x(m)} y={base + 18} textAnchor={m === 240 ? 'end' : 'middle'}>{m / 60} sa</text>)}
    </svg>
  );
}
