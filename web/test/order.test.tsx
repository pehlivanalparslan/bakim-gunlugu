// @vitest-environment jsdom
import { act, cleanup, render, screen } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { Diary } from '../src/App';
import { Tasks } from '../src/Tasks';
import type { DayView } from '../src/api';

const day = JSON.parse(readFileSync(resolve(__dirname, '../../contract/expected/day-2026-12-23.json'), 'utf8')) as DayView;

/** Her istek, sınama yanıtlayana kadar bekler. */
let requests: { url: string; answer: (body: unknown, status?: number) => Promise<void> }[];
beforeEach(() => {
  requests = [];
  vi.useFakeTimers();
  vi.stubGlobal('fetch', (url: string) => new Promise((done) => {
    requests.push({ url, answer: (body, status = 200) => act(async () => { done(Response.json(body, { status })); await vi.advanceTimersByTimeAsync(0); }) });
  }));
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.useRealTimers(); });
const minute = () => act(() => vi.advanceTimersByTimeAsync(60_000));

test('geciken eski günlük yanıtı yenisinin yerine geçmez', async () => {
  render(<Diary personal />);
  await minute();
  const [old, next] = requests.filter((r) => r.url.includes('/days/'));
  await next.answer({ ...day, summary: { ...day.summary, total: 9 } });
  expect(screen.getByTestId('total').textContent).toBe('9 ünite');
  await old.answer({ ...day, summary: { ...day.summary, total: 4 } });
  expect(screen.getByTestId('total').textContent).toBe('9 ünite');
});

test('geciken eski hata yeni günlüğü kaldırmaz', async () => {
  render(<Diary personal />);
  await minute();
  const [old, next] = requests.filter((r) => r.url.includes('/days/'));
  await next.answer(day);
  await old.answer({}, 500);
  expect(screen.getByTestId('total')).toBeTruthy();
  expect(screen.queryByRole('alert')).toBeNull();
});

test('sırayla gelen yavaş yanıtların ikisi de gösterilir', async () => {
  render(<Diary personal />);
  await minute();
  const [old, next] = requests.filter((r) => r.url.includes('/days/'));
  await old.answer({ ...day, summary: { ...day.summary, total: 4 } });
  expect(screen.getByTestId('total').textContent).toBe('4 ünite');
  await next.answer({ ...day, summary: { ...day.summary, total: 9 } });
  expect(screen.getByTestId('total').textContent).toBe('9 ünite');
});

test('geciken eski görev listesi yenisinin yerine geçmez', async () => {
  render(<Tasks personal />);
  await minute();
  const [old, next] = requests;
  const list = { now: '2026-12-23T14:00:00+03:00', me: 'owner', people: [], tasks: [] };
  await next.answer(list);
  await old.answer({}, 500);
  expect(screen.queryByRole('alert')).toBeNull();
  expect(screen.getByText('Açık görev yok.')).toBeTruthy();
});
