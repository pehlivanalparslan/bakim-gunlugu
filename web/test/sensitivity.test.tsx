// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import type { Sensitivity } from '../src/api';
import { MeContext, type Me } from '../src/me';
import { ReportView } from '../src/Report';

const result: Sensitivity = {
  days: 84, from: '2026-10-01', to: '2026-12-23', now: '2026-12-23T20:00:00+03:00', records: 8,
  hours: [
    { title: '06:00–11:00', records: 1, lows: 0, text: '1 uygun düzeltme var; en az 3 farklı günden 5 gerekir.' },
    { title: '17:00–24:00', records: 8, lows: 0, lowMgDl: 39, highMgDl: 41, currentMgDl: 60, text: '8 düzeltmeden.' },
  ],
  periods: [], links: [{ title: 'Egzersiz', text: 'Karşılaştırılmadı.', groups: [] }], skipped: [{ text: 'Neden', count: 2 }], notes: ['Not'],
};
const serve = (body: Sensitivity) => {
  const calls: string[] = [];
  vi.stubGlobal('fetch', async (url: string) => { calls.push(url); return url.includes('sensitivity') ? Response.json(body) : new Response(null, { status: 500 }); });
  return calls;
};
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

test('aralık, dayandığı kayıt ve eksik olanın nedeni görünür; dönem seçilmez', async () => {
  const calls = serve(result);
  render(<ReportView personal onSignedOut={() => {}} />);
  fireEvent.click(screen.getByRole('button', { name: 'İnsülin' }));
  const hours = within(await screen.findByRole('region', { name: 'Günün saatlerine göre' }));
  expect(hours.getByText('39–41 mg/dL')).toBeTruthy();
  expect(hours.getAllByText(/mg\/dL$/)).toHaveLength(1);
  expect(hours.getByText(/en az 3 farklı günden 5/)).toBeTruthy();
  expect(screen.getByText('Karşılaştırılmadı.')).toBeTruthy();
  expect(screen.queryByRole('group', { name: 'Dönem' })).toBeNull();
  expect(calls).toContain('/api/v1/insulin-sensitivity');
});

test('hesaplanamayan durumda yalnız nedeni yazılır', async () => {
  serve({ ...result, blocked: 'Otomatik sistem', hours: [], links: [], notes: [] });
  render(<ReportView personal onSignedOut={() => {}} />);
  fireEvent.click(screen.getByRole('button', { name: 'İnsülin' }));
  expect(await screen.findByText('Otomatik sistem')).toBeTruthy();
  expect(screen.queryByText('Günün saatlerine göre')).toBeNull();
});

test('doz izni olmayana bölüm gösterilmez', () => {
  serve(result);
  const me: Me = { id: 'a', name: 'Ada', roleName: 'Okul', owner: false, permissions: ['glucose', 'insulin', 'meals', 'history'] };
  render(<MeContext.Provider value={me}><ReportView personal onSignedOut={() => {}} /></MeContext.Provider>);
  expect(screen.queryByRole('button', { name: 'İnsülin' })).toBeNull();
});
