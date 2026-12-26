// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { FileImport } from '../src/FileImport';
import type { ImportResult } from '../src/importApi';

const result: ImportResult = {
  source: 'Dexcom Clarity', person: 'Deneme Kişi', from: '2026-01-20', to: '2026-03-20', added: 1202, low: 3, high: 1,
  lines: [{ title: 'Sensör ölçümü', found: 1300, added: 1200, known: 100 }, { title: 'Öğün karbonhidratı', found: 2, added: 2, known: 0 }],
  skipped: [{ text: 'kaydın zamanı gelecekte', count: 4 }],
};

function serve(answers: Record<string, unknown>) {
  const calls: string[] = [];
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    const call = `${init?.method ?? 'GET'} ${url.replace('/api/v1/', '')}`;
    calls.push(call);
    if (call.startsWith('DELETE')) return new Response(null, { status: 204 });
    const answer = answers[call];
    return answer instanceof Response ? answer : Response.json(answer ?? []);
  });
  return calls;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const click = async (name: string | RegExp) => fireEvent.click(await screen.findByRole('button', { name }));
const choose = () => fireEvent.change(screen.getByLabelText(/dosya/i, { selector: 'input' }), { target: { files: [new File(['x'], 'ornek.csv')] } });

test('önce ön izleme gösterilir, onaydan sonra eklenir', async () => {
  const calls = serve({ 'POST imports/preview': result, 'PUT imports': { ...result, possibleDuplicates: 2 } });
  const changed = vi.fn();
  render(<FileImport onChanged={changed} />);
  await click('Dosya aktar');
  choose();
  expect(await screen.findByText(/Dosyadaki ad: Deneme Kişi/)).toBeTruthy();
  expect(screen.getByRole('row', { name: 'Sensör ölçümü 1.300 1.200 100' })).toBeTruthy();
  expect(screen.getByText(/^3 ölçümde sayı yerine "Low", 1 ölçümde "High"/)).toBeTruthy();
  expect(screen.getByText('4: kaydın zamanı gelecekte')).toBeTruthy();
  expect(calls.some((c) => c.startsWith('PUT'))).toBe(false);
  await click('1.202 kaydı günlüğe ekle');
  expect((await screen.findByText(/1.202 yeni kayıt eklendi/))).toBeTruthy();
  expect(screen.getByText(/^2 doz, yakın saatteki/)).toBeTruthy();
  await click('Tamam');
  expect(changed).toHaveBeenCalledOnce();
});

test('tarih sırası belirsizse sorulur ve seçim kayıtta da gönderilir', async () => {
  const calls = serve({
    'POST imports/preview': { lines: [], skipped: [], added: 0, low: 0, high: 0, dateChoices: [{ order: 'dayFirst', from: '2026-04-03', to: '2026-04-03' }, { order: 'monthFirst', from: '2026-03-04', to: '2026-03-04' }] },
    'POST imports/preview?dateOrder=monthFirst': result, 'PUT imports?dateOrder=monthFirst': result,
  });
  render(<FileImport onChanged={() => {}} />);
  await click('Dosya aktar');
  choose();
  expect(await screen.findByRole('button', { name: /3 Nisan/ })).toBeTruthy();
  expect(screen.queryByRole('button', { name: /günlüğe ekle/ })).toBeNull();
  await click(/4 Mart/);
  await click(/günlüğe ekle/);
  await vi.waitFor(() => expect(calls).toContain('PUT imports?dateOrder=monthFirst'));
});

test('okunamayan dosyanın nedeni yazılır, eklenecek kayıt yoksa düğme çıkmaz', async () => {
  serve({ 'POST imports/preview': Response.json({ detail: 'Bu bir Excel dosyası' }, { status: 400 }) });
  render(<FileImport onChanged={() => {}} />);
  await click('Dosya aktar');
  choose();
  expect((await screen.findByRole('alert')).textContent).toBe('Bu bir Excel dosyası.');
  serve({ 'POST imports/preview': { ...result, added: 0 } });
  choose();
  expect(await screen.findByText('Eklenecek yeni kayıt yok.')).toBeTruthy();
  expect(screen.queryByRole('button', { name: /günlüğe ekle/ })).toBeNull();
});

test('aktarılanlar yalnız onaydan sonra silinir', async () => {
  const calls = serve({ 'GET imports': [{ source: 'LibreView', readings: 500, records: 12, from: '2026-01-20', to: '2026-01-25' }] });
  const changed = vi.fn();
  render(<FileImport onChanged={changed} />);
  await click('Sil');
  expect(calls.some((c) => c.startsWith('DELETE'))).toBe(false);
  await click('Evet, sil');
  await vi.waitFor(() => expect(changed).toHaveBeenCalledOnce());
  expect(calls).toContain('DELETE imports?source=LibreView');
});
