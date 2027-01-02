// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import type { CareEvent, Forecast } from '../src/api';
import { ForecastNote } from '../src/Forecast';
import { GlucoseChart, laneMarks } from '../src/GlucoseChart';
import { prefs, setPrefs } from '../src/prefs';
import { levelOf, levelPieces, limitsOf } from '../src/limits';

afterEach(cleanup);

const reading = (time: string, value: number, type = 'sensor') =>
  ({ type, id: `${type}-${time}`, effectiveAt: `2026-12-23T${time}:00+03:00`, value }) as CareEvent;

test('her ölçüm noktadır, yalnız komşu ölçümler birleşir', () => {
  render(<GlucoseChart day="2026-12-23" readings={[
    reading('08:00', 100), reading('08:05', 104), reading('08:07', 99, 'fingerstick'), reading('08:10', 108),
    // 15 dakikalık boşluk
    reading('08:25', 120), reading('08:30', 122),
    // Tek başına kalan ölçüm
    reading('09:00', 130),
  ]} />);
  const dots = [...document.querySelectorAll('circle.dot')];
  expect(dots).toHaveLength(6);
  expect(document.querySelectorAll('rect.diamond')).toHaveLength(1);
  const path = document.querySelector('path.line')!.getAttribute('d')!;
  expect(path.replace(/[^ML]/g, '')).toBe('MLLMLM');
  // Çizgi tam noktalardan geçer.
  const corners = path.split(/[ML]/).slice(1);
  expect(corners).toEqual(dots.map((d) => `${d.getAttribute('cx')} ${d.getAttribute('cy')}`));
  expect(Number(dots[1].getAttribute('cx')) - Number(dots[0].getAttribute('cx'))).toBeGreaterThanOrEqual(6);
});

test('ölçüm yoksa boş gün yazılır', () => {
  const { container } = render(<GlucoseChart day="2026-12-23" readings={[]} />);
  expect(document.querySelectorAll('circle')).toHaveLength(0);
  expect(container.textContent).toContain('Bu gün için şeker verisi yok.');
});

test('şeritte bilinmeyen ve toplama katılmayan miktar boş işaretlenir, öneri ve iptal gösterilmez', () => {
  const at = (minute: string, rest: object) => ({ id: minute, effectiveAt: `2026-12-23T10:${minute}:00+03:00`, ...rest }) as CareEvent;
  const bolus = { type: 'insulin', delivery: 'bolus' };
  const events = [
    at('00', { type: 'meal', consumedCarbsG: 45 }), at('01', { type: 'meal' }),
    at('02', { ...bolus, status: 'completed', deliveredUnits: 2, countedUnits: 2 }),
    at('30', { ...bolus, status: 'started', requestedUnits: 3 }),
    at('35', { type: 'insulin', delivery: 'longActing', status: 'completed', deliveredUnits: 14, countedUnits: 14 }),
    at('40', { ...bolus, status: 'recommended', requestedUnits: 1 }), at('50', { ...bolus, status: 'cancelled', requestedUnits: 1 }),
  ];
  const x = (iso: string) => Number(iso.slice(14, 16)) * 2;
  expect(laneMarks(events, 'meal', x)).toMatchObject([{ x: 0, label: '45 g', solid: true }, { x: 11, label: undefined, solid: false }]);
  expect(laneMarks(events, 'insulin', x)).toMatchObject([{ label: '2', solid: true }, { label: '3?', solid: false }]);
});

const own = { lowMgDl: 80, highMgDl: 160, goalPercent: 70 };

test('aralığın üstü, altı ve 70 altı ayrı düzeydir; sınırlar aralığa dahildir', () => {
  const levels = (values: number[], target?: typeof own) => values.map((v) => levelOf(v, limitsOf(target)));
  expect(levels([161, 160, 80, 79, 70, 69], own)).toEqual(['high', 'in-range', 'in-range', 'low', 'low', 'urgent']);
  expect(levels([181, 180, 70, 69])).toEqual(['high', 'in-range', 'in-range', 'urgent']);
  // Alt sınırı 70'in altında olan kişide de 70 altı vurgulanır.
  expect(levels([69, 65, 59], { ...own, lowMgDl: 60 })).toEqual(['urgent', 'urgent', 'urgent']);
});

test('eğri sınırı kestiği yerden bölünür, boşluk birleştirilmez', () => {
  const at = (minute: number, value: number) => ({ t: minute * 60_000, value });
  const pieces = levelPieces([at(0, 150), at(5, 170), at(10, 170), at(30, 60), at(35, 100)], limitsOf(own));
  expect(pieces.map((p) => p.level)).toEqual(['in-range', 'high', 'urgent', 'low', 'in-range']);
  expect(pieces[0].points.at(-1)).toEqual(at(2.5, 160));
  expect(pieces[1].points[0]).toBe(pieces[0].points.at(-1));
});

test('eksen her zaman 0–400, aralık dışı renk ve sözle ayrılır', () => {
  const readings = [reading('08:00', 150), reading('08:05', 190), reading('08:10', 75), reading('08:15', 55)];
  const { container, rerender } = render(<GlucoseChart day="2026-12-23" readings={readings} target={own} />);
  const axis = () => [...container.querySelectorAll('.chart > svg text')].map((t) => t.textContent);
  expect(axis()).toEqual(['0', '100', '200', '300', '400']);
  expect([...container.querySelectorAll('.scroll circle.dot')].map((d) => d.getAttribute('class'))).toEqual(['dot in-range', 'dot high', 'dot low', 'dot urgent']);
  expect(container.querySelectorAll('path.beyond.high, path.beyond.low, path.beyond.urgent').length).toBeGreaterThanOrEqual(3);
  for (const text of ['80–160 mg/dL, belirlediğiniz hedef aralıktır.', 'Aralığın üstü', 'Aralığın altı', '70 mg/dL altı']) expect(container.textContent).toContain(text);

  rerender(<GlucoseChart day="2026-12-23" readings={[reading('08:00', 420)]} />);
  expect(axis()).toEqual(['0', '100', '200', '300', '400']);
  expect(container.textContent).toContain('70–180 mg/dL genel aralıktır, kişisel hedef değildir.');
  expect(container.textContent).not.toContain('Aralığın altı');
});

const forecast = (time: string, points: [number, number][] = [[5, 130], [10, 120], [15, 68]]): Forecast => ({
  method: 'records', start: { at: `2026-12-23T${time}:00+03:00`, mgDl: 140 }, used: ['son 20 dakikanın yönü', 'etkisi süren 2 ünite insülin'], missing: [],
  points: points.map(([minutes, mgDl]) => ({ minutes, mgDl, low: mgDl - 10, high: mgDl + 10 })),
});

test('tahmin son ölçümden başlayan kesikli çizgidir; eski ölçümden gelen tahmin çizilmez', () => {
  const readings = [reading('08:00', 150), reading('08:05', 140)];
  const { rerender } = render(<GlucoseChart day="2026-12-23" readings={readings} forecast={forecast('08:05')} />);
  const points = document.querySelector('path.ahead')!.getAttribute('d')!.split(/[ML]/).slice(1);
  expect(points).toHaveLength(4);
  const last = [...document.querySelectorAll('circle.dot')].at(-1)!;
  expect(points[0]).toBe(`${last.getAttribute('cx')} ${last.getAttribute('cy')}`);
  rerender(<GlucoseChart day="2026-12-23" readings={readings} forecast={forecast('08:00')} />);
  expect(document.querySelector('.ahead')).toBeNull();
});

test('tahmin gece yarısını geçen bölümünde kesilir', () => {
  render(<GlucoseChart day="2026-12-23" readings={[reading('23:50', 140)]} forecast={forecast('23:50')} />);
  expect(document.querySelector('path.ahead')!.getAttribute('d')!.split(/[ML]/).slice(1)).toHaveLength(3);
});

test('tahminin dayanağı ve sınırı yazar, 70 altına inişte ne yapılacağı söylenir, kapatılabilir', () => {
  const { container } = render(<ForecastNote forecast={forecast('08:05')} />);
  expect(container.textContent).toContain('08:05 ölçümünden sonraki 15 dakika. Kullanılan: son 20 dakikanın yönü, etkisi süren 2 ünite insülin.');
  expect(container.textContent).toContain("Tahmin 15 dakika içinde 70'in altına iniyor.");
  expect(container.textContent).toContain('doz için kullanmayın');
  fireEvent.click(screen.getByRole('switch', { name: 'Tahmini seyir' }));
  expect(prefs().forecast).toBe(false);
  expect(container.textContent).toBe('Tahmini seyir');
  setPrefs({ forecast: true });
});

test('çizilmeyen tahminin nedeni yazar', () => {
  const { container } = render(<ForecastNote forecast={{ method: 'none', points: [], used: [], missing: ['Şeker düşük; önce düşüğü tedavi edin.'] }} />);
  expect(container.textContent).toContain('Şu an çizilmiyor: Şeker düşük; önce düşüğü tedavi edin.');
  expect(container.textContent).not.toContain('Açık renkli alan');
});

test('bugünün grafiği geriye kaydırılınca canlıya dönülür', () => {
  const { rerender } = render(<GlucoseChart day="2026-12-23" live readings={[reading('20:00', 140)]} />);
  const box = screen.getByRole('group');
  expect(screen.queryByRole('button')).toBeNull();
  box.scrollLeft = 0;
  fireEvent.scroll(box);
  // Geçmişe bakarken gelen ölçüm grafiği yerinden oynatmaz.
  rerender(<GlucoseChart day="2026-12-23" live readings={[reading('20:00', 140), reading('20:05', 141)]} />);
  expect(box.scrollLeft).toBe(0);
  fireEvent.click(screen.getByRole('button', { name: 'Canlıya dön' }));
  expect(box.scrollLeft).toBeGreaterThan(1000);
  expect(screen.queryByRole('button')).toBeNull();
});
