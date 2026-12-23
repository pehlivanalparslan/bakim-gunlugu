// @vitest-environment jsdom
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import type { CareEvent } from '../src/api';
import { GlucoseChart } from '../src/GlucoseChart';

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
  expect(container.textContent).toContain('Bu gün için glukoz verisi yok.');
});
