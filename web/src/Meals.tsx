import { useState } from 'react';
import type { MealOutcome, MealOutcomes, Target } from './api';
import { formatDateTime, formatNumber, formatShortDay } from './format';
import { useWidth } from './useWidth';
import { tr } from './i18n';

const PAGE = 20;

export const bolusText = ({ units, minutesBefore: m }: NonNullable<MealOutcome['bolus']>) =>
  m === 0 ? tr('{0} ünite, yemekle birlikte', formatNumber(units))
  : m > 0 ? tr('{0} ünite, yemekten {1} dakika önce', formatNumber(units), m)
  : tr('{0} ünite, yemekten {1} dakika sonra', formatNumber(units), -m);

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
      <p className="meta full">{tr('{0} – {1}, {2} öğün.', formatShortDay(outcomes.from), formatShortDay(outcomes.to), meals.length)}{!personal && tr(' Sentetik örnek veri.')}</p>
      <section className="panel full" aria-label={tr('Bolus zamanı')}>
        <h2>{tr('Bolusu ne zaman yaptınız?')}</h2>
        {timing.early && timing.late && (
          <dl className="tiles">
            <div><dt className="meta">{tr('En az 10 dakika önce')}</dt><dd>+{timing.early.medianRiseMgDl} <small>{tr('mg/dL, {0} öğün', timing.early.meals)}</small></dd></div>
            <div><dt className="meta">{tr('Daha geç')}</dt><dd>+{timing.late.medianRiseMgDl} <small>{tr('mg/dL, {0} öğün', timing.late.meals)}</small></dd></div>
          </dl>
        )}
        <p className="last">{timing.text}</p>
        <p className="meta last">{timing.note}</p>
      </section>
      {outcomes.similar.length > 0 && (
        <section className="panel full" aria-label={tr('Benzer öğünler')}>
          <h2>{tr('Benzer öğünler')}</h2>
          <p className="meta">{tr('Aynı adla kaydettiğiniz öğünler. Karşılaştırmak istediklerinize aynı adı verin.')}</p>
          <table className="plain">
            <thead><tr className="meta"><th scope="col">{tr('Öğün')}</th><th scope="col">{tr('Ortanca yükseliş')}</th><th scope="col">{tr('En az – en çok')}</th></tr></thead>
            <tbody>
              {outcomes.similar.map((s) => (
                <tr key={s.name}>
                  <th scope="row"><span><strong>{s.name}</strong>{' '}<span className="meta">
                    {[tr('{0} öğün, {1} ölçülen', s.meals, s.measured), s.lows > 0 && tr('{0} öğünden sonra düşük', s.lows), s.withEvents > 0 && tr('{0} öğün egzersiz veya hastalıkla aynı zamanda', s.withEvents)].filter(Boolean).join(' · ')}
                  </span></span></th>
                  <td>{s.medianRiseMgDl === undefined ? tr('veri yetersiz') : `+${s.medianRiseMgDl} mg/dL`}</td>
                  <td>{s.lowestRiseMgDl === undefined ? '' : `+${s.lowestRiseMgDl} – +${s.highestRiseMgDl}`}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="meta last">{tr('Fark tek başına öğünden kaynaklanmayabilir; porsiyon, bolus zamanı, egzersiz ve hastalık da değiştirir.')}</p>
        </section>
      )}
      {!!meals.length && (
        <div className="segments full" role="group" aria-label={tr('Sıralama')}>
          <button aria-pressed={!highestFirst} onClick={() => order(false)}>{tr('En yeni')}</button>
          <button aria-pressed={highestFirst} onClick={() => order(true)}>{tr('En çok yükselten')}</button>
        </div>
      )}
      {!list.length && <p className="meta full">{meals.length ? tr('Yükselişi hesaplanabilen öğün yok.') : tr('Bu dönemde öğün kaydı yok. Öğünleri Günlük sekmesinden ekleyebilirsiniz.')}</p>}
      {list.slice(0, shown).map((meal) => <MealCard key={meal.id} meal={meal} target={target} />)}
      {list.length > shown && <p className="full no-print"><button onClick={() => setShown(shown + PAGE)}>{tr('Daha fazla göster ({0})', list.length - shown)}</button></p>}
    </>
  );
}

function MealCard({ meal, target }: { meal: MealOutcome; target: Target }) {
  const name = meal.name ?? tr('Öğün');
  return (
    <article className="panel meal-outcome" aria-label={`${name}, ${formatDateTime(meal.at)}`}>
      <p className="meta">{formatDateTime(meal.at)}{meal.carbsG !== undefined && ` · ${tr('{0} g karbonhidrat', formatNumber(meal.carbsG))}`}</p>
      <h3>{name}</h3>
      {meal.riseMgDl !== undefined
        ? <p><strong className="rise">+{meal.riseMgDl}</strong> mg/dL <span className="meta">{tr('({0} → {1}, tepe {2}. dakikada)', meal.startMgDl!, meal.peakMgDl!, meal.peakMinute!)}</span></p>
        : meal.startMgDl !== undefined && <p>{tr('Başlangıç {0} mg/dL', meal.startMgDl)}</p>}
      {meal.lowestMgDl !== undefined && <p className="low-after">{tr('Düşük: {0}. dakikada {1} mg/dL', meal.lowestMinute!, meal.lowestMgDl)}</p>}
      {meal.bolus && <p>{inPlot(meal.bolus) && <span className="bolus-key" aria-hidden="true" />}{tr('Bolus {0}', bolusText(meal.bolus))}</p>}
      {meal.points.length > 1 && <Curve meal={meal} target={target} />}
      {meal.notes.map((note) => <p key={note} className="meta">{note}</p>)}
      {meal.same && <p className="meta">{tr('Bu adla {0} öğün var; ortanca yükseliş {1} mg/dL.', meal.same.meals, meal.same.medianRiseMgDl)}</p>}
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
    <svg ref={ref} className="plot" height={height} role="img" aria-label={tr('Öğün çevresinde şeker: en düşük {0}, en yüksek {1} mg/dL.', Math.min(...values), Math.max(...values))}>
      <rect x={left} y={y(target.highMgDl)} width={width - left - right} height={y(target.lowMgDl) - y(target.highMgDl)} className="band" />
      {[target.lowMgDl, target.highMgDl].map((v) => <text key={v} x={left - 6} y={y(v) + 4} textAnchor="end">{v}</text>)}
      <line x1={x(0)} x2={x(0)} y1={top} y2={base} className="limit" />
      {bolus && inPlot(bolus) && <circle cx={x(-bolus.minutesBefore)} cy={base} r={4} className="bolus-mark" />}
      <path d={path} className="median" />
      <text x={x(0)} y={base + 18} textAnchor="middle">{tr('öğün')}</text>
      {[60, 120, 180, 240].map((m) => <text key={m} x={x(m)} y={base + 18} textAnchor={m === 240 ? 'end' : 'middle'}>{tr('{0} sa', m / 60)}</text>)}
    </svg>
  );
}
