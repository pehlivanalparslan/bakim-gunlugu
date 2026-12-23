// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import { Diary as App } from '../src/App';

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
  await screen.findByRole('heading', { name: /Bugün 23 Aralık/ });
  click(/Önceki gün/);
  await screen.findByText(/22 Aralık 2026, Salı/);
  click(/Sonraki gün/);
  await screen.findByRole('heading', { name: /Bugün 23 Aralık/ });
});

test('dört filtre çalışır ve bekleyen bolus toplama girmez', async () => {
  serve();
  render(<App />);
  await screen.findByTestId('total');
  expect(screen.getByTestId('total').textContent).toBe('14,55 ünite');
  expect(rows().some((r) => /13:50.*3 ünite istendi.*Toplama katılmadı/.test(r))).toBe(true);
  const all = rows().length;
  for (const [label, pattern] of [[/Şeker$/, /Sensör ·|Parmak ucu/], [/Öğün$/, /Öğün:/], [/İnsülin$/, /bolus|Bolus|Bazal/]] as const) {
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

test('olası kopya satırda ve eksiklerde açıkça yazılır', async () => {
  const view = JSON.parse(fixture('2026-12-23'));
  const dose = view.events.find((e: { id: string }) => e.id === 'pump-3103');
  delete dose.countedUnits;
  dose.possibleDuplicateOf = 'pump-3100';
  view.summary.gaps = [{ code: 'POSSIBLE_DUPLICATE', count: 1 }];
  vi.stubGlobal('fetch', async () => new Response(JSON.stringify(view)));
  render(<App />);
  await screen.findByText(/1 kayıt başka bir kaydın kopyası olabilir/);
  expect(rows().some((r) => /10:35.*0,8 ünite bildirildi.*Olası kopya. Toplama katılmadı/.test(r))).toBe(true);
});

test('olası kopya ayrı doz olarak onaylanır ve gün yeniden yüklenir', async () => {
  const calls: string[] = [];
  let separate = false;
  let fail = true;
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (init?.method) {
      calls.push(`${init.method} ${url}`);
      if (fail) return new Response('', { status: 500 });
      separate = init.method === 'PUT';
      return new Response(null, { status: 204 });
    }
    const view = JSON.parse(fixture('2026-12-22'));
    if (separate) {
      const dose = view.events.find((e: { id: string }) => e.id === 'elle-2001');
      delete dose.possibleDuplicateOf;
      Object.assign(dose, { countedUnits: 2, separateFrom: 'pump-2103' });
      view.summary.total = 32.3;
    }
    return new Response(JSON.stringify(view));
  });
  render(<App />);
  const openDose = async () => fireEvent.click((await screen.findByText(/19:06 · Elle girilen bolus/)).closest('button')!);

  await openDose();
  expect(screen.getByRole('region', { name: 'Ayrı doz onayı' }).textContent)
    .toMatch(/19:05 · Pompa bolusu.*Örnek pompa.*4,8 ünite.*19:06 · Elle girilen bolus.*2 ünite/);
  click(/Ayrı doz olarak onayla/);
  expect((await screen.findByRole('alert')).textContent).toContain('İşlem tamamlanamadı');
  expect(screen.getByTestId('total').textContent).toBe('30,3 ünite');

  fail = false;
  click(/Ayrı doz olarak onayla/);
  await waitFor(() => expect(screen.getByTestId('total').textContent).toBe('32,3 ünite'));
  expect(rows().some((r) => /19:06.*2 ünite verildi.*Ayrı doz olarak onaylandı/.test(r))).toBe(true);

  await openDose();
  click(/Onayı geri al/);
  await waitFor(() => expect(screen.getByTestId('total').textContent).toBe('30,3 ünite'));
  const path = '/api/v1/insulin/elle-2001/separate-from/pump-2103';
  expect(calls).toEqual([`PUT ${path}`, `PUT ${path}`, `DELETE ${path}`]);
});
