// @vitest-environment jsdom
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import type { CareEvent } from '../src/api';
import { GlucoseChart, laneMarks } from '../src/GlucoseChart';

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
