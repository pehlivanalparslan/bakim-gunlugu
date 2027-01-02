// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App, LocalizedApp } from '../src/App';
import { setLanguage } from '../src/i18n';

const NOW = '2027-03-05T09:30:00+03:00';

/** Kişisel kipteki arka uç taklidi. */
function serve(accountExists: boolean) {
  const server = { accountExists, signedIn: false, calls: [] as string[], headers: [] as Headers[], down: false, days: 0 };
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    const call = `${init?.method ?? 'GET'} ${url.replace('/api/v1/', '')}`;
    server.calls.push(call);
    if (init?.method) server.headers.push(new Headers(init.headers));
    if (server.down) throw new TypeError('ağ yok');
    if (call === 'GET session') return Response.json({ personal: true, accountExists: server.accountExists, signedIn: server.signedIn });
    if (call === 'POST session' || call === 'POST account') {
      const { password } = JSON.parse(init!.body as string);
      if (password !== 'dogru sifre 1234') return Response.json({ detail: 'Şifre yanlış' }, { status: 403 });
      server.signedIn = server.accountExists = true;
      return new Response(null, { status: 204 });
    }
    if (!server.signedIn) return new Response(null, { status: 401 });
    if (call === 'GET forecast') return Response.json({ method: 'none', points: [], used: [], missing: [] });
    if (call === 'DELETE session') { server.signedIn = false; return new Response(null, { status: 204 }); }
    if (init?.method) return new Response(null, { status: 204 });
    server.days++;
    return Response.json({ day: '2027-03-05', today: '2027-03-05', now: NOW, summary: { gaps: [] }, events: [] });
  });
  return server;
}

beforeEach(() => { vi.useFakeTimers({ shouldAdvanceTime: true, now: Date.parse(NOW) }); document.cookie = 'XSRF-TOKEN=belirtec'; });
afterEach(() => { cleanup(); vi.useRealTimers(); vi.unstubAllGlobals(); });

const click = (name: RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const type = (label: RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const signIn = async () => {
  await screen.findByRole('button', { name: 'Giriş yap' });
  type(/^Şifre/, 'dogru sifre 1234');
  click(/Giriş yap/);
  await screen.findByText(/Kişisel günlük\. Saat: 5 Mart 09:30/);
};

test('yanlış şifre günlüğü açmaz, doğru şifre açar, çıkış kapatır', async () => {
  const server = serve(true);
  render(<App />);
  await screen.findByRole('button', { name: 'Giriş yap' });
  type(/^Şifre/, 'yanlis');
  click(/Giriş yap/);
  await screen.findByText('Şifre yanlış.');
  expect(server.days).toBe(0);
  await signIn();
  expect(screen.queryByText(/Sentetik/)).toBeNull();
  expect(server.headers.every((h) => h.get('X-XSRF-TOKEN') === 'belirtec')).toBe(true);
  click(/Çıkış yap/);
  await screen.findByRole('button', { name: 'Giriş yap' });
  expect(screen.queryByText(/Kişisel günlük/)).toBeNull();
});

test('ilk açılışta şifre iki kez aynı yazılır', async () => {
  const server = serve(false);
  render(<App />);
  await screen.findByText('Şifre belirleyin');
  type(/Kurulum kodu/, 'ABC');
  type(/en az 12/, 'dogru sifre 1234');
  type(/tekrar/, 'dogru sifre 1235');
  click(/Şifreyi kaydet/);
  await screen.findByText('İki şifre aynı değil.');
  expect(server.calls).not.toContain('POST account');
  type(/tekrar/, 'dogru sifre 1234');
  click(/Şifreyi kaydet/);
  await screen.findByText(/Kişisel günlük/);
});

test('açık ekran yenilenir; sunucu kapanınca eski değer kalmaz, oturum bitince giriş istenir', async () => {
  const server = serve(true);
  render(<App />);
  await signIn();
  const before = server.days;
  await act(() => vi.advanceTimersByTimeAsync(61_000));
  expect(server.days).toBe(before + 1);
  server.down = true;
  await act(() => vi.advanceTimersByTimeAsync(60_000));
  await screen.findByText(/Veri alınamadı/);
  server.down = false;
  server.signedIn = false;
  await act(() => vi.advanceTimersByTimeAsync(60_000));
  await screen.findByRole('button', { name: 'Giriş yap' });
});

test('form açıkken yenileme yazılanı silmez ve güncel saat kullanılır', async () => {
  const server = serve(true);
  render(<App />);
  await signIn();
  click(/Kayıt ekle/);
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Öğün' }));
  type(/Ne yendi/, 'Elma');
  const before = server.days;
  await act(() => vi.advanceTimersByTimeAsync(10 * 60_000));
  expect(server.days).toBe(before);
  expect((screen.getByLabelText(/Ne yendi/) as HTMLInputElement).value).toBe('Elma');
  type(/Saat/, '09:38');
  click(/^Kaydet$/);
  await vi.waitFor(() => expect(server.calls.some((c) => c.startsWith('PUT entries/'))).toBe(true));
});

test('uzun süre dokunulmayan ekranda çıkış yapılır', async () => {
  const server = serve(true);
  render(<App />);
  await signIn();
  await act(() => vi.advanceTimersByTimeAsync(32 * 60_000));
  await screen.findByRole('button', { name: 'Giriş yap' });
  expect(server.calls).toContain('DELETE session');
});

test('dil giriş ekranında da seçilir; seçim ekranı ve sunucuya giden isteği değiştirir', async () => {
  const server = serve(true);
  render(<LocalizedApp />);
  await screen.findByRole('button', { name: 'Giriş yap' });
  click(/Ayarlar/);
  fireEvent.click(screen.getByRole('radio', { name: 'English' }));
  await screen.findByRole('button', { name: 'Sign in' });
  expect(document.documentElement.lang).toBe('en');
  click(/Settings/);
  screen.getByText(/has not been checked/);
  fireEvent.click(screen.getByRole('button', { name: 'Close' }));
  fireEvent.change(screen.getByLabelText(/^Password/), { target: { value: 'dogru sifre 1234' } });
  click(/Sign in/);
  await screen.findByRole('button', { name: 'Care' });
  expect(server.headers.at(-1)!.get('App-Language')).toBe('en');
  click(/Settings/);
  fireEvent.click(screen.getByRole('radio', { name: 'Türkçe' }));
  await screen.findByRole('button', { name: 'Bakım' });
  await act(() => setLanguage('tr'));
});

test('açık rıza verilmeden günlük açılmaz, geri alınınca kapanır', async () => {
  const server = serve(true);
  server.signedIn = true;
  const answer = globalThis.fetch;
  let givenAt: string | undefined;
  const sent: unknown[] = [];
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (url.endsWith('/consent')) {
      sent.push(init!.body && JSON.parse(init!.body as string));
      givenAt = init!.method === 'PUT' ? NOW : undefined;
      return new Response(null, { status: 204 });
    }
    if (!url.endsWith('/session') || init?.method) return answer(url, init);
    const me = { id: 'owner', name: 'Deneme', roleName: 'Günlük sahibi', owner: true, permissions: ['glucose', 'insulin', 'meals', 'sharing'] };
    return Response.json({ personal: true, accountExists: true, signedIn: true, me, consent: { version: 'v1', controller: 'Deneme Kişi', place: 'Paris', givenAt } });
  });
  render(<App />);
  await screen.findByText(/Deneme Kişi/);
  expect(server.days).toBe(0);
  const ticks = screen.getAllByRole('checkbox');
  expect(ticks).toHaveLength(3);
  for (const tick of ticks) { expect((tick as HTMLInputElement).checked).toBe(false); fireEvent.click(tick); }
  fireEvent.click(screen.getByRole('button', { name: 'Onayla' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Paylaşım' }));
  expect(sent).toEqual([{ version: 'v1', health: true, abroad: true, entitled: true }]);
  fireEvent.click(await screen.findByRole('button', { name: 'Onayımı geri al' }));
  fireEvent.click(screen.getByRole('button', { name: 'Evet, geri al' }));
  await screen.findByRole('button', { name: 'Onayla' });
});
