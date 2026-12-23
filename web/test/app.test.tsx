// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import { App } from '../src/App';

// Arka ucun yerine sözleşmenin beklenen çıktıları kullanılır.
const fixture = (day: string) => readFileSync(resolve(__dirname, `../../contract/expected/day-${day}.json`), 'utf8');
const serve = () =>
  vi.stubGlobal('fetch', async (url: string) => {
    const day = url.split('/').pop()!.replace('today', '2026-12-23');
    return new Response(fixture(day));
  });
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const click = (name: RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const rows = () => [...document.querySelectorAll('.row')].map((r) => r.textContent!);

test('önceki güne gidip geri döner', async () => {
  serve();
  render(<App />);
  await screen.findByText(/Bugün · 23 Aralık/);
  click(/Önceki gün/);
  await screen.findByText(/22 Aralık 2026, Salı/);
  click(/Sonraki gün/);
  await screen.findByText(/Bugün · 23 Aralık/);
});

test('dört filtre çalışır ve bekleyen bolus toplama girmez', async () => {
  serve();
  render(<App />);
  await screen.findByTestId('total');
  expect(screen.getByTestId('total').textContent).toBe('14,55 ünite');
  expect(rows().some((r) => /13:50.*3 ünite istendi.*Toplama katılmadı/.test(r))).toBe(true);
  const all = rows().length;
  for (const [label, pattern] of [[/Glukoz$/, /Sensör ·|Parmak ucu/], [/Öğün$/, /Öğün:/], [/İnsülin$/, /bolus|Bolus|Bazal/]] as const) {
    click(label);
    expect(rows().length).toBeGreaterThan(0);
    expect(rows().every((r) => pattern.test(r))).toBe(true);
  }
  click(/Tümü$/);
  expect(rows()).toHaveLength(all);
});

test('kayıt açılır ve kapanır', async () => {
  serve();
  render(<App />);
  fireEvent.click((await screen.findByText(/07:50 · Pompa bolusu/)).closest('button')!);
  expect(screen.getByText('pump-3100')).toBeTruthy();
  expect(screen.getByText(/Örnek Loop \(loop-3100\)/)).toBeTruthy();
  click(/Kapat/);
  expect(screen.queryByText('pump-3100')).toBeNull();
});

test('arka uca ulaşılamazsa sıfır veya boş gün gösterilmez', async () => {
  vi.stubGlobal('fetch', async () => new Response('', { status: 502 }));
  render(<App />);
  expect((await screen.findByRole('alert')).textContent).toContain('Veri alınamadı');
  expect(screen.queryByTestId('total')).toBeNull();
});
