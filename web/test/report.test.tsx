// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import type { Report } from '../src/api';
import { formatDuration, glucoseText } from '../src/format';
import { ReportView } from '../src/Report';

const target = { lowMgDl: 70, highMgDl: 180, goalPercent: 70 };
const full: Report = {
  days: 14, from: '2026-12-10', to: '2026-12-23', now: '2026-12-23T14:00:00+03:00', target, measuredMinutes: 18000, coveragePercent: 92, daysWithData: 13,
  bands: [
    { code: 'VERY_LOW', toMgDl: 53, minutes: 0, percent: 0 }, { code: 'LOW', fromMgDl: 54, toMgDl: 69, minutes: 900, percent: 5 },
    { code: 'IN_RANGE', fromMgDl: 70, toMgDl: 180, minutes: 13500, percent: 75 }, { code: 'HIGH', fromMgDl: 181, toMgDl: 250, minutes: 3600, percent: 20 },
    { code: 'VERY_HIGH', fromMgDl: 251, minutes: 0, percent: 0 },
  ],
  averageMgDl: 141.2, variationPercent: 31.5, estimatedA1cPercent: 6.7, previous: { inRangePercent: 70, coveragePercent: 95 },
  hours: [{ hour: 3, p10: 60, p25: 80, median: 100, p75: 120, p90: 150, days: 13 }],
  daily: [{ day: '2026-12-22', measuredMinutes: 1440, belowPercent: 5, inRangePercent: 75, abovePercent: 20 }, { day: '2026-12-23', measuredMinutes: 0 }],
  sources: [{ name: 'Dexcom', readings: 3600 }], adviceDays: 14,
  advice: [{ kind: 'LOW', title: 'Gece düşükleri', finding: 'Bulgu', action: 'Yapılacak' }],
};

function serve(report: Report | undefined, status = 200) {
  const calls: string[] = [];
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    calls.push(`${init?.method ?? 'GET'} ${url} ${init?.body ?? ''}`.trim());
    return init?.method ? new Response(null, { status: 204 }) : Response.json(report ?? {}, { status });
  });
  return calls;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));

test('aralıklar süre ve payla, öneriler sırasıyla gösterilir', async () => {
  const calls = serve(full);
  render(<ReportView personal={false} onSignedOut={() => {}} />);
  expect((await screen.findByTestId('in-range')).textContent).toBe('%75');
  expect(screen.getByText(/Günde ortalama 18 saat/).textContent).toContain('5 puan arttı');
  expect(screen.getByRole('row', { name: /Düşük 54–69 mg\/dL 1 saat 12 dakika.*%5/ })).toBeTruthy();
  expect(screen.getByRole('row', { name: /Çok yüksek 250 mg\/dL üstü/ })).toBeTruthy();
  expect(screen.getByRole('row', { name: /Çok düşük 54 mg\/dL altı/ })).toBeTruthy();
  expect(screen.getByText('Yapılacak')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Sil' })).toBeNull();
  click('3 ay');
  await vi.waitFor(() => expect(calls).toContain('GET /api/v1/reports/90'));
});

test('eksik veri açıkça yazılır, veri yoksa sıfır gösterilmez', async () => {
  serve({ ...full, coveragePercent: 40, estimatedA1cPercent: undefined, previous: undefined });
  render(<ReportView personal={false} onSignedOut={() => {}} />);
  await screen.findByText(/yalnız bir kısmı ölçüldü/);
  expect(screen.getByText(/ölçülünce hesaplanır/)).toBeTruthy();
  cleanup();
  serve({ ...full, bands: [], hours: [], sources: [], coveragePercent: 0, measuredMinutes: 0, averageMgDl: undefined });
  render(<ReportView personal={false} onSignedOut={() => {}} />);
  await screen.findByText('Veri yok');
  expect(screen.queryByTestId('in-range')).toBeNull();
});

test('hedef kaydedilir, kaynak yalnız onaydan sonra silinir', async () => {
  const calls = serve(full);
  render(<ReportView personal onSignedOut={() => {}} />);
  await screen.findByTestId('in-range');
  click('Hedefi değiştir');
  fireEvent.change(screen.getByLabelText(/Üst sınır/), { target: { value: '160' } });
  click('Hedefi kaydet');
  await vi.waitFor(() => expect(calls).toContain('PUT /api/v1/target {"lowMgDl":70,"highMgDl":160,"goalPercent":70}'));
  click('Sil');
  expect(calls.some((c) => c.startsWith('DELETE'))).toBe(false);
  click('Evet, sil');
  await vi.waitFor(() => expect(calls).toContain('DELETE /api/v1/glucose?source=Dexcom'));
});

test('oturum kapandıysa giriş ekranına, hata varsa uyarıya düşer', async () => {
  serve(undefined, 401);
  const left = vi.fn();
  render(<ReportView personal onSignedOut={left} />);
  await vi.waitFor(() => expect(left).toHaveBeenCalled());
  cleanup();
  serve(undefined, 500);
  render(<ReportView personal onSignedOut={left} />);
  expect((await screen.findByRole('alert')).textContent).toContain('Rapor alınamadı');
});

test('süre ve sensör sınırı yazımı', () => {
  expect([0, 59.6, 60, 1267].map(formatDuration)).toEqual(['0 dakika', '1 saat', '1 saat', '21 saat 7 dakika']);
  const sensor = { type: 'sensor', value: 39 } as Parameters<typeof glucoseText>[0];
  expect(glucoseText(sensor)).toBe('40 mg/dL altı');
  expect(glucoseText({ ...sensor, value: 401 })).toBe('400 mg/dL üstü');
  expect(glucoseText({ ...sensor, value: 40 })).toBe('40 mg/dL');
});
