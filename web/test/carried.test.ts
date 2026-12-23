import { expect, test } from 'vitest';
import type { CareEvent } from '../src/api';
import { itemRow } from '../src/format';

test('dünden sarkan bazal dilim tarihli ve tahmini pay olarak yazılır', () => {
  const event: CareEvent = {
    type: 'insulin', id: 'a', sourceEventId: 'a', source: { kind: 'pump', name: 'Örnek pompa' },
    effectiveAt: '2026-12-21T23:00:00+03:00', receivedAt: '2026-12-22T00:30:00+03:00', verification: 'verified',
    delivery: 'basal', status: 'completed', deliveredUnits: 0.7, countedUnits: 0.233,
    endsAt: '2026-12-22T00:30:00+03:00', carriedOver: true, splitEstimate: true,
  };
  const row = itemRow({ key: 'a', time: event.effectiveAt, events: [event] });
  expect(row.time).toBe('21 Aralık 23:00');
  expect(row.value).toBe('0,233 ünite bu güne düşen tahmini pay');
});
