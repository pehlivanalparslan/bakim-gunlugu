// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import { Care } from '../src/Care';
import { MeContext } from '../src/me';

const expected = (name: string) => JSON.parse(readFileSync(resolve(__dirname, `../../contract/expected/${name}.json`), 'utf8'));
const ok = () => new Response(null, { status: 204 });
const sent: { url: string; method: string; type?: string; body: any }[] = [];

function serve(health = expected('health'), save: (url: string) => Response = ok) {
  sent.length = 0;
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (!init?.method) return new Response(JSON.stringify(url.endsWith('/health') ? health : expected('care')));
    const blob = init.body instanceof Blob;
    sent.push({ url, method: init.method, type: (init.headers as Record<string, string>)['Content-Type'], body: blob ? init.body : init.body && JSON.parse(String(init.body)) });
    return save(url);
  });
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const section = async (name: string) => within(await screen.findByRole('region', { name }));
const click = (name: RegExp | string) => fireEvent.click(screen.getByRole('button', { name }));
const fill = (label: RegExp | string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

test('biten raporlar, tahlil aralığı ve ortalama görünür', async () => {
  serve();
  render(<Care />);
  const documents = await section('Tıbbi belgeler');
  expect(await documents.findByText('50 gün kaldı')).toBeTruthy();
  expect(documents.getByText('Geçerli')).toBeTruthy();
  const health = await section('Sağlık verileri');
  expect(health.getByRole('button', { name: /D vitamini.*17,5 ng\/mL.*aralığın altında/ })).toBeTruthy();
  expect(health.getByRole('button', { name: /Tansiyon.*102\/64 mmHg/ })).toBeTruthy();
  expect(health.getByText(/7 günlük ortalama 9300 adım/)).toBeTruthy();
  fireEvent.click(health.getByRole('button', { name: /^Kilo/ }));
  expect(within(screen.getByRole('dialog')).getByText('28,1 kg')).toBeTruthy();
});

test('yarıda kalan yükleme aynı kimliklerle yinelenir', async () => {
  let broken = true;
  serve(undefined, (url) => (broken && url.includes('/files/') ? new Response(null, { status: 500 }) : ok()));
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Belge ekle' }));
  await screen.findByRole('dialog');
  fireEvent.change(screen.getByLabelText('Fotoğraf veya PDF ekle'), { target: { files: [new File(['%PDF-1.7'], 'rapor.pdf', { type: 'application/pdf' })] } });
  await screen.findByText('rapor.pdf');
  fill('Belge tarihi', '2026-12-01');
  fill('Geçerlilik bitişi', '2026-11-01');
  expect(screen.getByRole('option', { name: '90 gün önce (önerilen)' })).toBeTruthy();
  fill('Ne zaman hatırlatılsın?', '180');
  click('Kaydet');
  expect(screen.getByRole('alert').textContent).toContain('önce olamaz');
  expect(sent).toHaveLength(0);
  fill('Geçerlilik bitişi', '2028-12-01');
  click('Kaydet');
  await waitFor(() => expect(screen.getByRole('alert').textContent).toContain('yüklendiği doğrulanamadı'));
  broken = false;
  click('Kaydet');
  expect(await screen.findByText('Belge kaydedildi.')).toBeTruthy();
  expect(sent.map((s) => s.url)).toEqual([sent[0].url, sent[1].url, sent[0].url, sent[1].url]);
  expect(sent[1].url).toMatch(new RegExp(`^${sent[0].url}/files/`));
  expect(sent[1].type).toBe('application/pdf');
  expect(sent[0].body).toEqual({ type: 'cozger', issued: '2026-12-01', validUntil: '2028-12-01', noticeDays: 180 });
});

test('eklenen belgenin dosyaları açılır; silme onay ister', async () => {
  const health = expected('health');
  Object.assign(health.documents[0], { editable: true, files: [{ id: 'f1', type: 'application/pdf', bytes: 5 }] });
  serve(health);
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: /^Sensör raporu/ }));
  expect(screen.getByRole('link', { name: /1. dosyayı aç/ }).getAttribute('href')).toBe('/api/v1/health/documents/health-device/files/f1');
  expect((screen.getByLabelText(/Adı/) as HTMLInputElement).value).toBe('Sensör raporu');
  click('1. dosyayı sil');
  expect(sent).toHaveLength(0);
  click('Kalıcı olarak sil');
  await screen.findByText('Dosya silindi.');
  expect(sent[0]).toMatchObject({ method: 'DELETE', url: '/api/v1/health/documents/health-device/files/f1' });
});

test('tansiyon iki değerle, tahlil kendi aralığıyla kaydedilir', async () => {
  serve();
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Değer ekle' }));
  await screen.findByRole('dialog');
  fill('Ne ölçüldü?', 'bloodPressure');
  fill(/Büyük tansiyon/, '105');
  fill(/Küçük tansiyon/, 'x');
  click('Kaydet');
  expect(screen.getByRole('alert').textContent).toContain('rakamla');
  fill(/Küçük tansiyon/, '66');
  click('Kaydet');
  await screen.findByText('Tansiyon kaydedildi.');
  expect(sent[0].body).toEqual({ type: 'bloodPressure', day: '2026-12-23', value: 105, value2: 66 });
  click('Değer ekle');
  fill('Ne ölçüldü?', 'tsh');
  fill(/^Değer \(/, '2,4');
  fill('Aralığın altı', '0,6');
  click('Kaydet');
  await screen.findByText('TSH kaydedildi.');
  expect(sent[1].body).toEqual({ type: 'tsh', day: '2026-12-23', value: 2.4, low: 0.6 });
});

test('yazma izni olmayan kişi belgeyi okur ama değiştiremez', async () => {
  serve();
  render(<MeContext value={{ id: 'x', name: 'Amca', roleName: 'Ebeveyn', owner: false, permissions: ['care', 'health'] }}><Care /></MeContext>);
  const documents = await section('Tıbbi belgeler');
  fireEvent.click((await documents.findByText('50 gün kaldı')).closest('button')!);
  const sheet = within(screen.getByRole('dialog'));
  expect(sheet.getByText('Geçerlilik bitişi')).toBeTruthy();
  for (const name of ['Belge ekle', 'Değer ekle', 'Kaydet', 'Kaydı sil']) expect(screen.queryByRole('button', { name })).toBeNull();
});

test('belge izni olmayan kişide bu bölüm görünmez', async () => {
  serve();
  render(<MeContext value={{ id: 'x', name: 'Teyze', roleName: 'Ebeveyn', owner: false, permissions: ['care'] }}><Care /></MeContext>);
  await section('Yapılacaklar');
  expect(screen.queryByRole('region', { name: 'Tıbbi belgeler' })).toBeNull();
});
