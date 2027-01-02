// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import type { CareEvent, Entry } from '../src/api';
import { Diary as App } from '../src/App';
import { parseNumber } from '../src/format';

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

/** Kayıtları bellekte tutan arka uç taklidi; `fail` doluyken istekleri geri çevirir. */
function serve(extra: Partial<CareEvent> = {}) {
  const saved = new Map<string, Entry>();
  const server = { saved, ids: [] as string[], photos: [] as [string, string][], photoFails: false, fail: undefined as (() => Response) | undefined };
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    const last = url.split('/').pop()!;
    if (url.includes('/photos')) {
      if (init?.method === 'GET') return Response.json([]);
      server.photos.push([init!.method!, url]);
      return server.photoFails ? new Response(null, { status: 503 }) : new Response(null, { status: 204 });
    }
    if (init?.method) {
      server.ids.push(last);
      if (server.fail) return server.fail();
      if (init.method === 'PUT') saved.set(last, JSON.parse(init.body as string));
      else saved.delete(last);
      return new Response(null, { status: 204 });
    }
    const day = last.replace('today', '2026-12-23');
    const view = JSON.parse(readFileSync(resolve(__dirname, `../../contract/expected/day-${day}.json`), 'utf8'));
    for (const [id, e] of saved) {
      if (!e.effectiveAt.startsWith(day)) continue;
      view.events.push({
        id, sourceEventId: id, type: e.type, source: { kind: 'manual', name: 'Elle giriş' }, effectiveAt: e.effectiveAt,
        receivedAt: view.now, verification: 'verified', editable: true, value: e.glucoseMgDl, name: e.mealName, consumedCarbsG: e.carbsG,
        ...(e.type === 'insulin' && { delivery: e.delivery ?? 'bolus', status: 'completed', deliveredUnits: e.units, countedUnits: e.units }), ...extra,
      });
    }
    return new Response(JSON.stringify(view));
  });
  return server;
}

const click = (name: RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const type = (label: RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const openForm = async () => {
  fireEvent.click(await screen.findByRole('button', { name: /Kayıt ekle/ }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Öğün' }));
  return within(screen.getByRole('dialog'));
};

test('ondalık virgül ve nokta aynı okunur, belirsiz yazım reddedilir', () => {
  expect([parseNumber('2,5'), parseNumber(' 2.5 '), parseNumber('45')]).toEqual([2.5, 2.5, 45]);
  for (const bad of ['', '2,', ',5', '-1', '1e2', '1.000,5', '2 5', '1,500', '1.500', '12,000']) expect(parseNumber(bad)).toBeNaN();
  expect([parseNumber('0,125'), parseNumber('1.253', 3)]).toEqual([0.125, 1.253]);
});

test('karbonhidratı bilinmeyen öğün eklenir', async () => {
  const server = serve();
  render(<App />);
  await openForm();
  type(/Ne yendi/, 'Elma');
  type(/Saat/, '11:30');
  click(/^Kaydet$/);
  expect((await screen.findByText(/Kaydedildi: 23 Aralık 11:30, Öğün: Elma, Karbonhidrat bilinmiyor/))).toBeTruthy();
  expect([...server.saved.values()]).toEqual([{ type: 'meal', effectiveAt: '2026-12-23T11:30:00+03:00', mealName: 'Elma' }]);
});

test('kaydedilemezse form açık kalır ve yeniden deneme aynı kimliği kullanır', async () => {
  const server = serve();
  render(<App />);
  const form = await openForm();
  fireEvent.click(form.getByRole('button', { name: /İnsülin/ }));
  type(/Verilen doz/, '2,5');
  server.fail = () => new Response('', { status: 500 });
  click(/^Kaydet$/);
  expect((await screen.findByRole('alert')).textContent).toContain('kayıt iki kez eklenmez');
  server.fail = () => new Response(JSON.stringify({ detail: 'Kayıt zamanı gelecekte olamaz' }), { status: 400 });
  click(/^Kaydet$/);
  await screen.findByText('Kaydedilmedi: Kayıt zamanı gelecekte olamaz.');
  server.fail = undefined;
  click(/^Kaydet$/);
  await screen.findByText(/Kaydedildi:.*2,5 ünite verildi/);
  expect(server.ids).toHaveLength(3);
  expect(new Set(server.ids).size).toBe(1);
  expect(server.saved.get(server.ids[0])!.units).toBe(2.5);
});

test('geçersiz değer veya gelecek saat gönderilmez', async () => {
  const server = serve();
  render(<App />);
  const form = await openForm();
  fireEvent.click(form.getByRole('button', { name: /Şeker/ }));
  type(/Parmak ucu şekeri/, 'yüz');
  click(/^Kaydet$/);
  expect(screen.getByRole('alert').textContent).toContain('sayı olarak');
  type(/Parmak ucu şekeri/, '112');
  type(/Saat/, '14:01');
  click(/^Kaydet$/);
  expect(screen.getByRole('alert').textContent).toContain('sonra olamaz');
  expect(server.ids).toEqual([]);
});

test('kopya olabilecek doz kaydedilince toplama katılmadığı söylenir', async () => {
  serve({ possibleDuplicateOf: 'pump-3100', countedUnits: undefined });
  render(<App />);
  const form = await openForm();
  fireEvent.click(form.getByRole('button', { name: /İnsülin/ }));
  type(/Verilen doz/, '2');
  click(/^Kaydet$/);
  await screen.findByText(/kopyası olabileceği için toplama katılmadı/);
});

test('kendi kaydını düzeltir ve onayla siler; örnek kayıt düzeltilemez', async () => {
  const server = serve();
  server.saved.set('a', { type: 'fingerstick', effectiveAt: '2026-12-23T11:31:00+03:00', glucoseMgDl: 121 });
  render(<App />);
  fireEvent.click((await screen.findByText(/07:50 · Pompa bolusu/)).closest('button')!);
  expect(screen.queryByRole('button', { name: /Düzelt/ })).toBeNull();
  click(/Kapat/);

  const edit = async () => {
    fireEvent.click((await screen.findByText(/11:31 · Parmak ucu/)).closest('button')!);
    click(/Düzelt veya sil/);
  };
  await edit();
  expect((screen.getByLabelText(/Parmak ucu şekeri/) as HTMLInputElement).value).toBe('121');
  type(/Parmak ucu şekeri/, '112');
  click(/^Kaydet$/);
  await screen.findByText(/Kaydedildi:.*112 mg\/dL/);
  expect(server.saved.size).toBe(1);

  await edit();
  click(/Kaydı sil/);
  expect(server.saved.size).toBe(1);
  click(/Evet, sil/);
  await screen.findByText('Kayıt silindi.');
  expect(server.saved.size).toBe(0);
});

test('uzun etkili doz ayrı kaydedilir ve düzeltirken türü korunur', async () => {
  const server = serve();
  render(<App />);
  const form = await openForm();
  fireEvent.click(form.getByRole('button', { name: /İnsülin/ }));
  expect(form.getByRole('button', { name: 'Hızlı etkili' }).getAttribute('aria-pressed')).toBe('true');
  fireEvent.click(form.getByRole('button', { name: 'Uzun etkili' }));
  type(/Verilen doz/, '14');
  click(/^Kaydet$/);
  await screen.findByText(/Kaydedildi:.*Uzun etkili insülin, 14 ünite verildi/);
  expect([...server.saved.values()][0]).toMatchObject({ units: 14, delivery: 'longActing' });
  fireEvent.click(screen.getByRole('button', { name: /Uzun etkili insülin.*14 ünite/ }));
  fireEvent.click(await screen.findByRole('button', { name: /Düzelt/ }));
  expect(within(screen.getByRole('dialog')).getByRole('button', { name: 'Uzun etkili' }).getAttribute('aria-pressed')).toBe('true');
});

test('öğün fotoğrafı kayıttan sonra yüklenir; yüklenemezse aynı kimliklerle yinelenir', async () => {
  const server = serve();
  vi.stubGlobal('createImageBitmap', async () => ({ width: 10, height: 10, close: () => {} }));
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue({ drawImage: () => {} } as never);
  vi.spyOn(HTMLCanvasElement.prototype, 'toBlob').mockImplementation((done) => done(new Blob(['x'], { type: 'image/jpeg' })));
  URL.createObjectURL = () => 'blob:uydurma';
  render(<App />);
  await openForm();
  type(/Ne yendi/, 'Elma');
  type(/Saat/, '11:30');
  fireEvent.change(screen.getByLabelText(/Öğünün fotoğrafını ekle/), { target: { files: [new File(['x'], 'a.png', { type: 'image/png' })] } });
  await screen.findByAltText('Eklenecek fotoğraf');
  expect(server.photos).toEqual([]);
  server.photoFails = true;
  click(/^Kaydet$/);
  await screen.findByText(/Öğün kaydedildi ama fotoğrafın/);
  server.photoFails = false;
  click(/^Kaydet$/);
  await screen.findByText(/Kaydedildi: 23 Aralık 11:30/);
  expect(server.saved.size).toBe(1);
  expect(server.photos).toHaveLength(2);
  expect(server.photos[0]).toEqual(server.photos[1]);
  expect(server.photos[0][1]).toContain(`/entries/${[...server.saved.keys()][0]}/photos/`);
});
