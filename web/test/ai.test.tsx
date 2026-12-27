// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import type { AiAnswer, AiView, DoseEstimate, DoseSettings, NowAdvice } from '../src/api';
import { NowDialog } from '../src/Now';

const settings: DoseSettings = { periods: [{ from: '00:00', gramsPerUnit: 12, mgDlPerUnit: 50 }], targetMgDl: 100, actionHours: 5, stepUnits: 0.5, maxUnits: 10, automatic: false };
const state: NowAdvice = { now: '2026-12-23T14:00:00+03:00', level: 'HIGH', title: 'Yüksek', action: 'Yapılacak', activeUnits: 1, activeDoses: [], noDose: [], notes: [], basis: 'a' };
const estimate: DoseEstimate = {
  days: 30, from: '2026-11-24', to: '2026-12-23', now: '2026-12-23T14:00:00+03:00', skipped: [], notes: [],
  rows: [{ id: 'carbs-06:00', kind: 'carbs', title: 'K/İ, 06:00–11:00', unit: 'g', current: 12, value: 8, offer: 11, text: '6 kayıttan.', records: [] }],
};
const view: AiView = { service: 'claude', on: true, mayChange: true, consent: ['Veriler Anthropic şirketine gider.'] };
const comment: AiAnswer = { by: 'ai', test: false, summary: 'Şeker durağan.', points: ['30 dakika sonra bakın.'], proposals: [], retry: false, basis: 'a' };

/** ai verilmezse sunucu eskidir. */
function serve(options: { ai?: AiView; answer?: () => Promise<Response> | Response; now?: () => NowAdvice }) {
  const calls: [string, unknown][] = [];
  let ai = options.ai;
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const path = `${init.method} ${url.replace('/api/v1/', '')}`;
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    calls.push([path, body]);
    if (path === 'PUT ai') { ai = { ...ai!, on: body.on }; return Response.json(ai); }
    if (path === 'GET ai') return ai ? Response.json(ai) : new Response(null, { status: 404 });
    if (/\/ai(\?|$)/.test(path)) return options.answer!();
    if (path === 'POST now') return Response.json(options.now?.() ?? state);
    if (path === 'GET dose-estimate') return Response.json(estimate);
    return Response.json(settings);
  });
  return calls;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.useRealTimers(); });
const open = (personal = false) => render(<NowDialog personal={personal} onClose={() => {}} />);
const asked = (calls: [string, unknown][]) => calls.filter(([c]) => /^POST .*\/ai(\?|$)/.test(c)).length;

test('kapalıyken sorulmaz, bilgi gösterilip açılınca yorum gelir, kapatılınca kalkar', async () => {
  const calls = serve({ ai: { ...view, on: false }, answer: () => Response.json(comment) });
  open();
  const accept = await screen.findByRole('button', { name: 'Kabul ediyorum, aç', hidden: true });
  expect(screen.getByText('Veriler Anthropic şirketine gider.')).toBeTruthy();
  expect(asked(calls)).toBe(0);
  fireEvent.click(accept);
  expect(await screen.findByText('Şeker durağan.')).toBeTruthy();
  expect(screen.getByText(/Bunu yapay zeka yazdı/)).toBeTruthy();
  expect(asked(calls)).toBe(1);
  // Yorum dururken de yenisi istenebilir.
  fireEvent.click(screen.getByRole('button', { name: 'Yeniden yorumla' }));
  expect(await screen.findByText('Şeker durağan.')).toBeTruthy();
  expect(calls.filter(([c]) => /\/ai/.test(c)).map(([c]) => c)).toEqual(['POST now/ai', 'POST now/ai?again=true']);
  fireEvent.click(screen.getByRole('button', { name: 'Yapay zekayı kapat', hidden: true }));
  await screen.findByRole('button', { name: 'Kabul ediyorum, aç', hidden: true });
  expect(screen.queryByText('Şeker durağan.')).toBeNull();
});

test.each([['servis yok', { ...view, service: 'none', on: false }], ['eski sunucu', undefined], ['izinsiz kişi, kapalı', { ...view, on: false, mayChange: false }]] as [string, AiView | undefined][])('%s: ekran bugünkü gibi', async (_, ai) => {
  const calls = serve({ ai });
  open();
  await screen.findByText('Yapılacak');
  await screen.findByRole('button', { name: 'Hesapla' });
  expect(screen.queryByText(/yapay zeka/i)).toBeNull();
  expect(asked(calls)).toBe(0);
});

test('yanıt beklenirken ve gelmeyince uygulamanın kendi önerisi durur', async () => {
  let fail!: () => void;
  serve({ ai: view, answer: () => new Promise((_, reject) => { fail = () => reject(new Error('x')); }) });
  open();
  await screen.findByText(/Yapay zeka yorumluyor/);
  expect(screen.getByText('Yapılacak')).toBeTruthy();
  await act(async () => fail());
  expect(await screen.findByText(/Yapay zekaya ulaşılamadı. Ekrandaki sonuç uygulamanın kendi hesabıdır/)).toBeTruthy();
  expect(screen.getByText('Yapılacak')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Yeniden yorumla' })).toBeTruthy();
});

test('kayıtlar değişince yorum kalkar, kendiliğinden yeniden sorulmaz', async () => {
  vi.useFakeTimers();
  let basis = 'a';
  const calls = serve({ ai: view, answer: () => Response.json({ ...comment, basis }), now: () => ({ ...state, basis }) });
  open(true);
  await act(() => vi.advanceTimersByTimeAsync(100));
  expect(screen.getByText('Şeker durağan.')).toBeTruthy();
  await act(() => vi.advanceTimersByTimeAsync(61_000));
  expect(screen.getByText('Şeker durağan.')).toBeTruthy();
  basis = 'b';
  await act(() => vi.advanceTimersByTimeAsync(61_000));
  expect(screen.queryByText('Şeker durağan.')).toBeNull();
  expect(asked(calls)).toBe(1);
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Yeniden yorumla' })); await vi.advanceTimersByTimeAsync(100); });
  expect(screen.getByText('Şeker durağan.')).toBeTruthy();
  expect(asked(calls)).toBe(2);
});

test('sorulmayacak durumda önceki yorum kalkar, yeniden yorumlama önerilmez', async () => {
  vi.useFakeTimers();
  let rulesOnly = false;
  serve({ ai: view, answer: () => Response.json(comment), now: () => ({ ...state, rulesOnly }) });
  open(true);
  await act(() => vi.advanceTimersByTimeAsync(100));
  expect(screen.getByText('Şeker durağan.')).toBeTruthy();
  // Keton kaydı basis değerini değiştirmez.
  rulesOnly = true;
  await act(() => vi.advanceTimersByTimeAsync(61_000));
  expect(screen.queryByText('Şeker durağan.')).toBeNull();
  expect(screen.queryByRole('button', { name: 'Yeniden yorumla' })).toBeNull();
  rulesOnly = false;
  await act(() => vi.advanceTimersByTimeAsync(61_000));
  expect(screen.getByText('Şeker durağan.')).toBeTruthy();
});

test('yapılacak bir şey varken aralıktaki şeker uyarı rengindedir', async () => {
  let rulesOnly = true;
  serve({ now: () => ({ ...state, level: 'IN_RANGE', title: 'Keton yüksek, şeker aralıkta', rulesOnly }) });
  open();
  const card = async () => (await screen.findByRole('region', { name: 'Şu anki durum' })).className.split(' ');
  expect(await card()).toContain('low');
  cleanup();
  rulesOnly = false;
  open();
  expect(await card()).toContain('in-range');
});

test('sorulmadıysa yalnız nedeni yazar', async () => {
  serve({ ai: view, answer: () => Response.json({ by: 'rules', test: false, note: 'Bu durumda sorulmaz.', points: [], proposals: [], retry: false, basis: 'a' }) });
  open();
  expect(await screen.findByText('Bu durumda sorulmaz.')).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Yeniden yorumla' })).toBeNull();
});

const openEstimate = async (proposal: AiAnswer['proposals'][number]) => {
  const calls = serve({ ai: view, answer: () => Response.json({ ...comment, basis: undefined, test: true, proposals: [proposal] }) });
  open();
  fireEvent.click(await screen.findByRole('button', { name: "K/İ ve İDF'yi kayıtlardan hesapla" }));
  await screen.findByText(/Sabah kayıtları/);
  return calls;
};

test('yapay zekanın değeri ayrı seçilir ve işaretiyle gönderilir', async () => {
  const calls = await openEstimate({ id: 'carbs-06:00', from: 12, to: 11.5, reason: 'Sabah kayıtları dağınık.' });
  expect(screen.getByText(/Test verisi/)).toBeTruthy();
  const app = screen.getByLabelText('12 yerine 11 g kullan') as HTMLInputElement;
  const ai = screen.getByLabelText('12 yerine 11,5 g kullan (yapay zeka)') as HTMLInputElement;
  expect(app.checked || ai.checked).toBe(false);
  fireEvent.click(app);
  fireEvent.click(ai);
  expect([app.checked, ai.checked]).toEqual([false, true]);
  fireEvent.click(screen.getByRole('button', { name: 'Seçilenleri uygula (1)' }));
  await screen.findByText(/doz ayarlarınıza yazıldı/);
  expect(calls.filter(([c]) => c.startsWith('PUT'))).toEqual([['PUT dose-estimate/applied', { changes: [{ id: 'carbs-06:00', from: 12, to: 11.5, ai: true }] }]]);
  // Değerler yenilendi: eski yorum kalkar.
  expect(screen.queryByText(/Sabah kayıtları/)).toBeNull();
});

test('yeniden sorulunca yapay zekanın seçili değeri düşer, uygulamanınki durur', async () => {
  await openEstimate({ id: 'carbs-06:00', from: 12, to: 11.5, reason: 'Sabah kayıtları dağınık.' });
  const again = async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Yeniden yorumla' }));
    await screen.findByText(/Sabah kayıtları/);
  };
  fireEvent.click(screen.getByLabelText('12 yerine 11,5 g kullan (yapay zeka)'));
  await again();
  expect((screen.getByLabelText('12 yerine 11,5 g kullan (yapay zeka)') as HTMLInputElement).checked).toBe(false);
  expect(screen.getByRole('button', { name: 'Uygulamak istediklerinizi seçin' })).toBeTruthy();
  fireEvent.click(screen.getByLabelText('12 yerine 11 g kullan'));
  await again();
  expect((screen.getByLabelText('12 yerine 11 g kullan') as HTMLInputElement).checked).toBe(true);
});

test('aynı değeri öneriyorsa ikinci seçenek çıkmaz', async () => {
  await openEstimate({ id: 'carbs-06:00', from: 12, to: 11, reason: 'Sabah kayıtları tutarlı.' });
  expect(screen.getByText(/Yapay zeka da bu değeri öneriyor/)).toBeTruthy();
  expect(screen.getAllByRole('checkbox')).toHaveLength(1);
});
