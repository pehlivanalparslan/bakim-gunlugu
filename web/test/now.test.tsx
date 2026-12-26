// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import type { DoseSettings, NowAdvice } from '../src/api';
import { NowDialog } from '../src/Now';

const settings: DoseSettings = { periods: [{ from: '00:00', gramsPerUnit: 10, mgDlPerUnit: 50 }], targetMgDl: 100, actionHours: 5, stepUnits: 0.5, maxUnits: 10, automatic: false };
const state: NowAdvice = {
  now: '2026-12-23T14:00:00+03:00', glucose: { mgDl: 200, at: '2026-12-23T13:57:00+03:00', source: 'Sensör', changePerMinute: 0 }, level: 'HIGH', title: 'Yüksek', action: 'Yapılacak',
  activeUnits: 1, activeDoses: [], noDose: ['Neden'], notes: [],
};
const dose = { units: 7, mealUnits: 6, correctionUnits: 2, activeSubtracted: 1, steps: ['Öğün: 60 g ÷ 10 = 6 ünite'], validUntil: '2026-12-23T14:07:00+03:00' };

function serve(saved: DoseSettings | undefined, answer: (body: Record<string, unknown>) => NowAdvice) {
  const calls: [string, unknown][] = [];
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    calls.push([`${init.method} ${url.split('/').pop()}`, body]);
    if (url.endsWith('/now')) return Response.json(answer(body));
    return init.method === 'GET' && saved ? Response.json(saved) : new Response(null, { status: 204 });
  });
  return calls;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.useRealTimers(); });
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const type = (label: RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const box = () => screen.getByLabelText(/Son 5 saatte/) as HTMLInputElement;
const open = (personal = false) => render(<NowDialog personal={personal} onClose={() => {}} />);

test('hesap adımlarıyla gösterilir, girdi değişince kalkar', async () => {
  const calls = serve(settings, (q) => (q.dosesComplete ? { ...state, dose, noDose: [] } : state));
  open();
  await screen.findByLabelText(/Şimdi yiyeceğim/);
  type(/Şimdi yiyeceğim/, '60');
  fireEvent.click(screen.getByLabelText(/Son 5 saatte/));
  click('Hesapla');
  expect((await screen.findByTestId('dose')).textContent).toBe('7 ünite');
  expect(screen.getByText('Öğün: 60 g ÷ 10 = 6 ünite')).toBeTruthy();
  expect(calls.at(-1)).toEqual(['POST now', { carbsG: 60, dosesComplete: true }]);
  type(/Şimdi yiyeceğim/, '6');
  expect(screen.queryByTestId('dose')).toBeNull();
});

test('rakam verilmiyorsa nedeni yazılır', async () => {
  serve(settings, () => ({ ...state, activeUnits: undefined }));
  open();
  await screen.findByLabelText(/Son 5 saatte/);
  expect(screen.getByText(/bilinmiyor, belirsiz kayıt var/)).toBeTruthy();
  expect(screen.queryByText('Neden')).toBeNull();
  click('Hesapla');
  expect(await screen.findByText('Neden')).toBeTruthy();
  expect(screen.queryByTestId('dose')).toBeNull();
});

test('düşükte doz alanı açılmaz, yüksekte keton sorulur', async () => {
  serve(settings, () => ({ ...state, level: 'LOW', title: 'Düşük', glucose: { ...state.glucose!, mgDl: 60 } }));
  open();
  await screen.findByText('Doz ayarlarımı değiştir');
  await screen.findByText('Düşük');
  expect(screen.queryByRole('button', { name: 'Hesapla' })).toBeNull();
  cleanup();
  const calls = serve(settings, () => ({ ...state, level: 'VERY_HIGH', glucose: { ...state.glucose!, mgDl: 300 } }));
  open();
  fireEvent.click(await screen.findByRole('button', { name: 'Var' }));
  click('Hesapla');
  await vi.waitFor(() => expect(calls.at(-1)![1]).toEqual({ dosesComplete: false, ketones: 'present' }));
});

test('ayarlar varsayılan değer olmadan girilir', async () => {
  const calls = serve(undefined, () => state);
  open();
  fireEvent.click(await screen.findByRole('button', { name: 'Doz ayarlarımı gir' }));
  for (const label of [/kaç g/, /kaç mg/, /Hedef şeker/, /etki süresi/, /en yüksek doz/]) expect((screen.getByLabelText(label) as HTMLInputElement).value).toBe('');
  type(/kaç g/, '10'); type(/kaç mg/, '50'); type(/Hedef şeker/, '100'); type(/etki süresi/, '5'); type(/en yüksek doz/, '10');
  click('Ayarları kaydet');
  expect(screen.getByRole('alert').textContent).toContain('doz adımını');
  click('0,5');
  click('Ayarları kaydet');
  expect(screen.getByRole('alert').textContent).toContain('Otomatik');
  click('Hayır');
  click('Ayarları kaydet');
  await screen.findByRole('button', { name: 'Hesapla' });
  expect(calls.find(([c]) => c === 'PUT dose-settings')![1]).toEqual(settings);
});

test('ölçüm eskiyince rakam kendiliğinden kalkar', async () => {
  serve(settings, (q) => (q.dosesComplete ? { ...state, dose, noDose: [] } : state));
  open(true);
  fireEvent.click(await screen.findByLabelText(/Son 5 saatte/));
  vi.useFakeTimers();
  await act(async () => { click('Hesapla'); await vi.advanceTimersByTimeAsync(0); });
  expect(screen.getByTestId('dose')).toBeTruthy();
  await act(() => vi.advanceTimersByTimeAsync(6 * 60_000));
  expect(screen.getByTestId('dose')).toBeTruthy();
  await act(() => vi.advanceTimersByTimeAsync(61_000));
  expect(screen.queryByTestId('dose')).toBeNull();
  fireEvent.click(box());
  // Cihaz uyuduysa zamanlayıcı ilerlemez; uyanınca rakam yine de kalkar.
  await act(async () => { click('Hesapla'); await vi.advanceTimersByTimeAsync(0); });
  expect(screen.getByTestId('dose')).toBeTruthy();
  vi.setSystemTime(Date.now() + 30 * 60_000);
  await act(() => vi.advanceTimersByTimeAsync(1_000));
  expect(screen.queryByTestId('dose')).toBeNull();
});

test('bütün dozlar onayı her hesapta yeniden istenir', async () => {
  const calls = serve(settings, (q) => (q.dosesComplete ? { ...state, dose, noDose: [] } : state));
  open();
  fireEvent.click(await screen.findByLabelText(/Son 5 saatte/));
  click('Hesapla');
  expect(await screen.findByTestId('dose')).toBeTruthy();
  expect(box().checked).toBe(false);
  click('Hesapla');
  await screen.findByText('Neden');
  expect(calls.at(-1)).toEqual(['POST now', { dosesComplete: false }]);
  fireEvent.click(box());
  cleanup();
  open();
  await screen.findByLabelText(/Son 5 saatte/);
  expect(box().checked).toBe(false);
});

test('bütün dozlar onayı süre geçince ve günlükteki dozlar değişince düşer', async () => {
  let activeDoses: NowAdvice['activeDoses'] = [{ at: '2026-12-23T13:00:00+03:00', units: 2, remainingUnits: 1.5 }];
  serve(settings, () => ({ ...state, activeDoses }));
  vi.useFakeTimers();
  await act(async () => { open(true); await vi.advanceTimersByTimeAsync(0); });
  fireEvent.click(box());
  // Yalnız kalan etkinin azalması yeni doz değildir.
  activeDoses = [{ ...activeDoses[0], remainingUnits: 1.4 }];
  await act(() => vi.advanceTimersByTimeAsync(4 * 60_000));
  expect(box().checked).toBe(true);
  await act(() => vi.advanceTimersByTimeAsync(61_000));
  expect(box().checked).toBe(false);
  fireEvent.click(box());
  activeDoses = [...activeDoses, { at: '2026-12-23T14:01:00+03:00', units: 1, remainingUnits: 1 }];
  await act(() => vi.advanceTimersByTimeAsync(2 * 60_000));
  expect(box().checked).toBe(false);
});

/** Yanıtı sınama bırakana kadar bekletir. */
function hold() {
  const real = globalThis.fetch;
  const waiting: (() => void)[] = [];
  vi.stubGlobal('fetch', (url: string, init: RequestInit) => new Promise((resolve) => { waiting.push(() => resolve(real(url, init))); }));
  return { free: async () => { await act(async () => { waiting.splice(0).forEach((go) => go()); await vi.advanceTimersByTimeAsync(0); }); }, off: () => vi.stubGlobal('fetch', real) };
}
async function openFrozen() {
  vi.useFakeTimers();
  await act(async () => { open(true); await vi.advanceTimersByTimeAsync(0); });
}
const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

test('geçerlilik süresi yanıtın gelişinden değil sorudan başlar', async () => {
  serve(settings, (q) => (q.dosesComplete ? { ...state, dose, noDose: [] } : state));
  await openFrozen();
  fireEvent.click(box());
  let held = hold();
  click('Hesapla');
  await pass(20_000);
  await held.free();
  held.off();
  expect(screen.getByTestId('dose')).toBeTruthy();
  await pass(6 * 60_000 + 39_000);
  expect(screen.getByTestId('dose')).toBeTruthy();
  await pass(2_000);
  expect(screen.queryByTestId('dose')).toBeNull();
  // Çok geciken yanıtın rakamı hiç görünmez.
  for (const delay of [40_000, 8 * 60_000]) {
    fireEvent.click(box());
    held = hold();
    click('Hesapla');
    await pass(delay);
    await held.free();
    held.off();
    expect(screen.queryByTestId('dose')).toBeNull();
    expect(screen.getByText(/Yanıt geç geldiği için/)).toBeTruthy();
  }
});

test('ölçüm veya kayıtlar değişince rakam kalkar', async () => {
  const same: NowAdvice = { ...state, basis: 'a', dose, noDose: [] };
  let answer: NowAdvice = same;
  serve(settings, (q) => (q.dosesComplete ? answer : { ...answer, dose: undefined, noDose: ['Neden'] }));
  await openFrozen();
  const changes: [string, NowAdvice][] = [
    ['başka kayıt', { ...same, basis: 'b' }],
    ['yeni ölçüm', { ...same, glucose: { ...state.glucose!, at: '2026-12-23T14:02:00+03:00' } }],
    ['yeni doz', { ...same, activeDoses: [{ at: '2026-12-23T14:01:00+03:00', units: 1, remainingUnits: 1 }] }],
    ['rakam artık verilmiyor', { ...same, dose: undefined, noDose: ['Son 15 dakikada'] }],
  ];
  for (const [name, changed] of changes) {
    answer = same;
    fireEvent.click(box());
    await act(async () => { click('Hesapla'); await vi.advanceTimersByTimeAsync(0); });
    // Etkisi süren insülinin azalması kayıt değişikliği değildir.
    answer = { ...same, activeUnits: 0.9, dose: { ...dose, units: 7.5 } };
    await pass(65_000);
    expect(screen.getByTestId('dose').textContent, name).toBe('7 ünite');
    answer = changed;
    await pass(31_000);
    expect(screen.queryByTestId('dose'), name).toBeNull();
    expect(screen.getByText(/Yeniden hesaplayın/), name).toBeTruthy();
  }
});

test('kayıtlar denetlenemiyorsa rakam kalmaz', async () => {
  serve(settings, (q) => (q.dosesComplete ? { ...state, dose, noDose: [] } : state));
  await openFrozen();
  fireEvent.click(box());
  await act(async () => { click('Hesapla'); await vi.advanceTimersByTimeAsync(0); });
  hold();
  await pass(32_000);
  expect(screen.getByTestId('dose')).toBeTruthy();
  await pass(10_000);
  expect(screen.queryByTestId('dose')).toBeNull();
});

test('gizlenen keton seçimi gönderilmez, keton var yanıtı görünür kalır', async () => {
  let mgDl = 300;
  const calls = serve(settings, () => ({ ...state, glucose: { ...state.glucose!, mgDl } }));
  await openFrozen();
  click('Yok');
  mgDl = 240;
  await pass(61_000);
  expect(screen.queryByRole('group', { name: 'Keton' })).toBeNull();
  await act(async () => { click('Hesapla'); await vi.advanceTimersByTimeAsync(0); });
  expect(calls.at(-1)![1]).toEqual({ dosesComplete: false });
  // Şeker yeniden yükselince eski yanıt seçili gelmez.
  mgDl = 300;
  await pass(5 * 60_000 + 1_000);
  expect(screen.getByRole('button', { name: 'Yok' }).getAttribute('aria-pressed')).toBe('false');
  // "Var" hesabı durdurur; kişi görüp değiştirebilmelidir.
  click('Var');
  mgDl = 240;
  await pass(61_000);
  expect(screen.getByRole('button', { name: 'Var' }).getAttribute('aria-pressed')).toBe('true');
  await act(async () => { click('Hesapla'); await vi.advanceTimersByTimeAsync(0); });
  expect(calls.at(-1)![1]).toEqual({ dosesComplete: false, ketones: 'present' });
});
