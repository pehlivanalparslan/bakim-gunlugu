// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../src/App';
import type { ScreenView } from '../src/screenApi';

const NOW = Date.parse('2027-03-05T02:30:00+03:00');
const iso = (minutesAgo: number) => new Date(NOW - minutesAgo * 60_000).toISOString();
const every5 = (from: number, ...values: number[]) => values.map((mgDl, i) => ({ at: iso(from + (values.length - 1 - i) * 5), mgDl }));

function serve(start: { signedIn?: boolean; paired?: boolean; view?: ScreenView } = {}) {
  const server = { signedIn: false, paired: false, down: false, calls: [] as string[], view: { now: iso(0), readings: every5(2, 101, 108, 117), trend: 'slightUp' } as ScreenView, ...start };
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    const call = `${init?.method ?? 'GET'} ${url.replace('/api/v1/', '')}`;
    server.calls.push(call);
    if (server.down) throw new TypeError('ağ yok');
    const body = init?.body ? JSON.parse(init.body as string) : undefined;
    switch (call) {
      case 'GET session': return Response.json({ personal: true, accountExists: true, signedIn: server.signedIn, screen: server.paired || undefined,
        me: server.signedIn ? { id: 'owner', name: 'Ada', roleName: 'Günlük sahibi', owner: true, permissions: ['sharing'] } : undefined });
      case 'DELETE session': server.signedIn = false; return new Response(null, { status: 204 });
      case 'POST screens': return Response.json({ id: 'e1', code: 'ABCD-2345', validUntil: iso(-10) });
      case 'GET screens': return Response.json([{ id: 'e1', name: 'Salon', paired: true, until: iso(-1440) }]);
      case 'POST screen':
        if (body.code !== 'ABCD-2345') return Response.json({ detail: 'Ekran kodu yanlış, kullanılmış veya süresi dolmuş' }, { status: 403 });
        server.paired = true;
        return new Response(null, { status: 204 });
      case 'DELETE screen': server.paired = false; return new Response(null, { status: 204 });
      case 'GET screen': return server.paired ? Response.json(server.view) : new Response(null, { status: 401 });
      case 'GET members': return Response.json({ now: iso(0), ownerName: 'Ada', roles: [], permissions: [], members: [] });
      default: return new Response(null, { status: 204 });
    }
  });
  return server;
}

beforeEach(() => vi.useFakeTimers({ shouldAdvanceTime: true, now: NOW, toFake: ['Date', 'setInterval', 'clearInterval', 'performance'] }));
afterEach(() => { cleanup(); vi.useRealTimers(); vi.unstubAllGlobals(); localStorage.clear(); });
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const wait = (ms: number) => act(async () => { await vi.advanceTimersByTimeAsync(ms); });

test('televizyon kodla bağlanır ve yalnız şekeri gösterir', async () => {
  const server = serve();
  render(<App />);
  fireEvent.click(await screen.findByRole('button', { name: 'Ekran kodum var' }));
  const code = screen.getByLabelText('Ekran kodu');
  fireEvent.change(code, { target: { value: 'YANLIS' } });
  click('Bağla');
  await screen.findByText('Ekran kodu yanlış, kullanılmış veya süresi dolmuş.');
  fireEvent.change(code, { target: { value: 'ABCD-2345' } });
  click('Bağla');
  await screen.findByText('117');
  expect(screen.getByText('mg/dL, yükseliyor')).toBeTruthy();
  expect(screen.getByText(/2 dakika önce · Ölçüm 02:28/)).toBeTruthy();
  expect(server.calls.some((c) => c.includes('days'))).toBe(false);
});

test('ölçüm eskiyince ve sunucu kapanınca açıkça söyler, yön kalkar', async () => {
  const server = serve({ paired: true });
  render(<App />);
  await screen.findByText('117');
  server.down = true;
  await wait(40_000);
  expect(screen.getByText('Sunucuya ulaşılamadı. Yeniden deneniyor.')).toBeTruthy();
  expect(screen.queryByText('Güncel değil')).toBeNull();
  await wait(13 * 60_000);
  expect(screen.getByText('Güncel değil')).toBeTruthy();
  expect(screen.getByText(/Şu anki değer için sensörün kendi uygulamasına bakın/)).toBeTruthy();
  expect(screen.queryByText(/yükseliyor/)).toBeNull();
});

test('ölçüm yoksa eski değer uydurulmaz; sınır dışı değer sözcükle yazılır', async () => {
  const server = serve({ paired: true, view: { now: iso(0), readings: [] } });
  render(<App />);
  await screen.findByText(/Son 3 saatte ölçüm yok/);
  server.view = { now: iso(0), readings: [{ at: iso(1), mgDl: 39 }] };
  await wait(31_000);
  expect(screen.getByText('DÜŞÜK')).toBeTruthy();
  expect(screen.getByText('40 altı')).toBeTruthy();
});

test('sahip ekranı kaldırınca giriş ekranı açılır; ekran kendi üstünden de kapanır', async () => {
  const server = serve({ paired: true });
  render(<App />);
  await screen.findByText('117');
  server.paired = false;
  await wait(31_000);
  await screen.findByRole('button', { name: 'Giriş yap' });
  cleanup();

  server.paired = true;
  render(<App />);
  await screen.findByText('117');
  click('Ekranı kapat');
  expect(server.calls).not.toContain('DELETE screen');
  click('Evet, kapat');
  await screen.findByRole('button', { name: 'Giriş yap' });
  expect(server.calls).toContain('DELETE screen');
});

test('"Bu cihazda aç" günlük oturumunu kapatır', async () => {
  const server = serve({ signedIn: true });
  render(<App />);
  fireEvent.click(await screen.findByRole('button', { name: 'Paylaşım' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Bu cihazda aç' }));
  click('Aç');
  await screen.findByText('117');
  expect(server.signedIn).toBe(false);
});

test('ekran açık tutulamıyorsa söyler', async () => {
  serve({ paired: true });
  render(<App />);
  await screen.findByText(/Tarayıcı ekranı açık tutamıyor/);
});
