import type { Target } from './api';
import { tr } from './i18n';

/** Ölçümün aralığa göre yeri; iPhone ve Android'deki GlucoseLimits ile aynı kural. urgent: 70 mg/dL altı, kişinin alt sınırı daha düşük olsa da değişmez. */
export type Level = 'urgent' | 'low' | 'in-range' | 'high';
export interface Limits { low: number; high: number; personal: boolean }

export const URGENT = 70;
/** Değer ekseni her grafikte aynıdır. Dışındaki değer kenarda kalır; sayısı yanında yazar. */
export const TICKS = [0, 100, 200, 300, 400];
const TOP = 400;
/** İki örnek arası bundan uzunsa çizgi kesilir; eksik veri uydurulmaz. */
export const BREAK_MS = 11 * 60_000;

/** Kişinin belirlediği hedef; belirlemediyse 70–180 genel aralığı. İki sınır da aralığa dahildir. */
export const limitsOf = (target?: Pick<Target, 'lowMgDl' | 'highMgDl'>): Limits =>
  target ? { low: target.lowMgDl, high: target.highMgDl, personal: true } : { low: URGENT, high: 180, personal: false };

export const levelOf = (value: number, { low, high }: Limits): Level =>
  value < URGENT ? 'urgent' : value < low ? 'low' : value > high ? 'high' : 'in-range';

/** Aralıktaki değer için ek söz yoktur. */
export const levelText = (level: Level) =>
  level === 'urgent' ? tr('70 mg/dL altı') : level === 'low' ? tr('Aralığın altı') : level === 'high' ? tr('Aralığın üstü') : undefined;

/** Genel aralıkta alt sınır zaten 70'tir; "aralığın altı" ayrıca gösterilmez. */
export const shownLevels = ({ low }: Limits): Level[] => low > URGENT ? ['high', 'low', 'urgent'] : ['high', 'urgent'];

export const limitsText = ({ low, high }: Limits) => `${low}–${high} mg/dL`;

/** Hangi aralığın kullanıldığı her grafiğin yanında yazar. */
export const limitsNote = ({ low, high, personal }: Limits) =>
  personal ? tr('{0}–{1} mg/dL, belirlediğiniz hedef aralıktır.', low, high) : tr('70–180 mg/dL genel aralıktır, kişisel hedef değildir.');

/** Değerin eksendeki yeri: üstte 0, altta 1. */
export const depth = (value: number) => 1 - Math.min(TOP, Math.max(0, value)) / TOP;

export interface Point { t: number; value: number }
export interface Piece { level: Level; points: Point[] }

/** Eğriyi sınırları kestiği yerden böler; komşu parçalar kesişme noktasını paylaşır. Boşluk birleştirilmez, tek kalan ölçüm parça olmaz. */
export function levelPieces(points: Point[], limits: Limits): Piece[] {
  const cuts = [...new Set([URGENT, limits.low, limits.high])];
  const pieces: Piece[] = [];
  points.slice(1).forEach((b, i) => {
    const a = points[i];
    if (b.t - a.t > BREAK_MS) return;
    const crossed = cuts.filter((c) => Math.min(a.value, b.value) < c && c < Math.max(a.value, b.value))
      .sort((p, q) => a.value < b.value ? p - q : q - p)
      .map((value) => ({ t: a.t + (b.t - a.t) * (value - a.value) / (b.value - a.value), value }));
    const stops = [a, ...crossed, b];
    stops.slice(1).forEach((to, j) => {
      const from = stops[j], last = pieces.at(-1);
      const level = levelOf((from.value + to.value) / 2, limits);
      if (last?.level === level && last.points.at(-1) === from) last.points.push(to);
      else pieces.push({ level, points: [from, to] });
    });
  });
  return pieces;
}

/** Aralık dışındaki parçanın çizgisi ve sınıra kadar olan alanı. */
export function outside(points: Point[], limits: Limits, x: (t: number) => number, y: (value: number) => number) {
  return levelPieces(points, limits).filter((p) => p.level !== 'in-range').map((p) => {
    const line = p.points.map((q) => `${x(q.t).toFixed(1)} ${y(q.value).toFixed(1)}`).join('L');
    const edge = y(p.level === 'high' ? limits.high : Math.max(limits.low, URGENT)).toFixed(1);
    return { level: p.level, line: `M${line}`, area: `M${x(p.points[0].t).toFixed(1)} ${edge}L${line}V${edge}Z` };
  });
}
