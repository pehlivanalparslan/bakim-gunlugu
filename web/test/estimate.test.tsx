// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import type { DoseEstimate, DoseSettings } from '../src/api';
import { NowDialog } from '../src/Now';

const settings: DoseSettings = { periods: [{ from: '00:00', gramsPerUnit: 12, mgDlPerUnit: 50 }], targetMgDl: 100, actionHours: 5, stepUnits: 0.5, maxUnits: 10, automatic: false };
const applied: DoseSettings = { ...settings, periods: [{ from: '00:00', gramsPerUnit: 11, mgDlPerUnit: 50 }] };
const record = { id: 'a', at: '2026-12-22T08:00:00+03:00', name: 'Yulaf', carbsG: 40, units: 4, startMgDl: 110, endMgDl: 150, value: 8.1 };
const estimate: DoseEstimate = {
  days: 30, from: '2026-11-24', to: '2026-12-23', now: '2026-12-23T14:00:00+03:00',
  rows: [
    { id: 'carbs-06:00', kind: 'carbs', title: 'K/İ, 06:00–11:00', unit: 'g', current: 12, value: 8, offer: 11, text: '6 kayıttan.', records: [record] },
    { id: 'carbs-11:00', kind: 'carbs', title: 'K/İ, 11:00–17:00', unit: 'g', current: 12, text: 'şu an 2 var.', records: [] },
    { id: 'correction-all', kind: 'correction', title: 'İDF, bütün gün', unit: 'mg/dL', current: 50, value: 40, offer: 45, text: '7 kayıttan.', records: [] },
  ],
  skipped: [{ text: 'Egzersizle çakışan kayıt', count: 3 }], notes: ['Klinik olarak doğrulanmamıştır.'],
};

function serve(saved: DoseSettings | undefined, answer: DoseEstimate, reject = false) {
  const calls: [string, unknown][] = [];
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    calls.push([`${init.method} ${url.replace('/api/v1/', '')}`, init.body ? JSON.parse(init.body as string) : undefined]);
    if (url.endsWith('/now')) return Response.json({ now: estimate.now, level: 'IN_RANGE', title: 'Aralıkta', action: '', activeDoses: [], noDose: [], notes: [] });
    if (url.endsWith('/applied')) return reject ? Response.json({ detail: 'Kayıtlar değişti' }, { status: 409 }) : Response.json(applied);
    if (url.endsWith('/dose-estimate')) return Response.json(answer);
    return saved ? Response.json(saved) : new Response(null, { status: 204 });
  });
  return calls;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const open = async () => {
  render(<NowDialog personal={false} onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('button', { name: "K/İ ve İDF'yi kayıtlardan hesapla" }));
};
const writes = (calls: [string, unknown][]) => calls.filter(([c]) => /^(PUT|DELETE)/.test(c));

test('yalnız seçilen değer uygulanır', async () => {
  const calls = serve(settings, estimate);
  await open();
  expect(await screen.findByText(/şu an 2 var/)).toBeTruthy();
  expect(screen.getByText(/Yulaf, 40 g, 4 ünite, şeker 110 → 150; tek başına 8,1 g/)).toBeTruthy();
  expect((screen.getByRole('button', { name: 'Uygulamak istediklerinizi seçin' }) as HTMLButtonElement).disabled).toBe(true);
  expect(screen.getAllByRole('checkbox').every((c) => !(c as HTMLInputElement).checked)).toBe(true);
  expect(writes(calls)).toEqual([]);
  fireEvent.click(screen.getByLabelText('12 yerine 11 g kullan'));
  fireEvent.click(screen.getByRole('button', { name: 'Seçilenleri uygula (1)' }));
  expect(await screen.findByText(/doz ayarlarınıza yazıldı/)).toBeTruthy();
  expect(writes(calls)).toEqual([['PUT dose-estimate/applied', { changes: [{ id: 'carbs-06:00', from: 12, to: 11 }] }]]);
});

test('reddedilen değişiklik uygulanmış görünmez, sonuç yenilenir', async () => {
  const calls = serve(settings, estimate, true);
  await open();
  fireEvent.click(await screen.findByLabelText('50 yerine 45 mg/dL kullan'));
  fireEvent.click(screen.getByRole('button', { name: 'Seçilenleri uygula (1)' }));
  expect((await screen.findByRole('alert')).textContent).toContain('Uygulanmadı: Kayıtlar değişti');
  expect(screen.queryByText(/doz ayarlarınıza yazıldı/)).toBeNull();
  expect(calls.filter(([c]) => c === 'GET dose-estimate')).toHaveLength(2);
  expect(screen.getByRole('button', { name: 'Uygulamak istediklerinizi seçin' })).toBeTruthy();
});

test('önceki değere dönülür', async () => {
  const calls = serve(settings, { ...estimate, previous: { at: '2026-12-20T09:00:00+03:00', periods: [{ from: '00:00', gramsPerUnit: 13, mgDlPerUnit: 55 }] } });
  await open();
  expect(await screen.findByText('00:00: K/İ 13 g, İDF 55 mg/dL')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Önceki değerlere dön' }));
  await screen.findByText('Önceki değerlere dönüldü.');
  expect(writes(calls)).toEqual([['DELETE dose-estimate/applied', undefined]]);
});

test('ayar yokken değerler forma taşınır, kendiliğinden kaydedilmez', async () => {
  const calls = serve(undefined, {
    ...estimate, rows: [{ id: 'carbs-06:00', kind: 'carbs', title: 'K/İ, 06:00–11:00', unit: 'g', value: 8.5, text: '6 kayıttan.', records: [] }],
    draft: [{ from: '00:00' }, { from: '06:00', gramsPerUnit: 8.5, mgDlPerUnit: 40 }],
  });
  await open();
  fireEvent.click(await screen.findByRole('button', { name: 'Bu değerlerle doz ayarlarımı doldur' }));
  expect(screen.getAllByLabelText(/kaç g/).map((i) => (i as HTMLInputElement).value)).toEqual(['', '8,5']);
  expect(writes(calls)).toEqual([]);
});

test('otomatik sistemde yalnız neden yazılır', async () => {
  serve({ ...settings, automatic: true }, { ...estimate, blocked: 'Hesaplanamaz.', rows: [], skipped: [], notes: [] });
  await open();
  expect(await screen.findByText('Hesaplanamaz.')).toBeTruthy();
  expect(screen.queryByRole('checkbox')).toBeNull();
});
