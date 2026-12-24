// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import type { MealOutcomes } from '../src/api';
import { bolusText } from '../src/Meals';
import { ReportView } from '../src/Report';

const sample: MealOutcomes = JSON.parse(readFileSync('../contract/expected/meals-7.json', 'utf8'));

async function open(outcomes: MealOutcomes) {
  const calls: string[] = [];
  vi.stubGlobal('fetch', async (url: string) => {
    calls.push(url);
    return url.includes('/meals/') ? Response.json(outcomes) : new Response(null, { status: 500 });
  });
  render(<ReportView personal={false} onSignedOut={() => {}} />);
  click('Öğünler');
  await screen.findByRole('region', { name: 'Bolus zamanı' });
  return calls;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const names = () => screen.getAllByRole('article').map((a) => a.getAttribute('aria-label'));

test('öğünler yükseliş, bolus zamanı ve notlarla gösterilir', async () => {
  const calls = await open(sample);
  expect(calls).toContain('/api/v1/meals/14');
  const menemen = within(screen.getByRole('article', { name: /Menemen/ }));
  expect(menemen.getByText('+25')).toBeTruthy();
  expect(menemen.getByText('(91 → 116, tepe 100. dakikada)')).toBeTruthy();
  expect(menemen.getByText('Bolus 4,5 ünite, yemekten 10 dakika önce')).toBeTruthy();
  // Süresi dolmayan öğünün yükselişi yazılmaz.
  const ongoing = within(screen.getByRole('article', { name: /Kuru fasulye.*23 Aralık/ }));
  expect(ongoing.getByText('Başlangıç 174 mg/dL')).toBeTruthy();
  expect(ongoing.queryByText(/^\+/)).toBeNull();
  click('3 ay');
  await vi.waitFor(() => expect(calls).toContain('/api/v1/meals/90'));
});

test('en çok yükselten sıralaması hesaplanamayan öğünü içermez', async () => {
  await open(sample);
  expect(names()[0]).toContain('Kuru fasulye');
  click('En çok yükselten');
  expect(names()[0]).toContain('Lahmacun');
  expect(names().some((n) => n!.includes('Kuru fasulye'))).toBe(false);
});

test('sonraki düşük, sonradan yapılan bolus ve uzun liste', async () => {
  const meal = { ...sample.meals[2], lowestMgDl: 62, lowestMinute: 200, bolus: { units: 3, minutesBefore: -12 } };
  await open({ ...sample, meals: Array.from({ length: 25 }, (_, i) => ({ ...meal, id: `m${i}` })) });
  expect(screen.getAllByText('Düşük: 200. dakikada 62 mg/dL')).toHaveLength(20);
  expect(screen.getAllByText('Bolus 3 ünite, yemekten 12 dakika sonra')).toHaveLength(20);
  click('Daha fazla göster (5)');
  expect(screen.getAllByRole('article')).toHaveLength(25);
  expect(bolusText({ units: 1, minutesBefore: 0 })).toBe('1 ünite, yemekle birlikte');
});

test('öğün yoksa ne yapılacağı söylenir', async () => {
  await open({ ...sample, meals: [], timing: { text: 'Yeterli öğün yok', note: '' } });
  expect(screen.getByText(/Bu dönemde öğün kaydı yok/)).toBeTruthy();
});
