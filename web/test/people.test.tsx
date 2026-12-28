// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../src/App';
import { appLink, inviteLink, keepInvite, qrPath, takeInvite } from '../src/invite';

const NOW = '2027-03-05T09:30:00+03:00';
const ECE = { id: 'd-ece', person: 'Ece', role: 'Bakım veren', owner: false };
const CAN = { id: 'd-can', person: 'Can', role: 'Günlük sahibi', owner: true };
const PASSWORD = 'dogru sifre 1234';

/** Birden çok günlüklü sunucunun taklidi. */
function serve({ diaries = [ECE, CAN] as (typeof ECE)[], signedIn = true, operator = false, mayCreate = true, accountExists = true } = {}) {
  const server = { diaries, signedIn, calls: [] as { call: string; diary: string | null; body: any }[], slow: undefined as Promise<void> | undefined, invites: {} as Record<string, object> };
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    const call = `${init?.method ?? 'GET'} ${url.replace('/api/v1/', '')}`;
    const diary = new Headers(init?.headers).get('Diary-Id');
    const body = init?.body ? JSON.parse(init.body as string) : undefined;
    server.calls.push({ call, diary, body });
    const wrong = () => Response.json({ detail: 'Kod yanlış' }, { status: 403 });
    if (call === 'GET session') {
      const mine = server.diaries.find((d) => d.id === diary);
      if (diary && !mine) return Response.json({}, { status: 403 });
      const me = mine && { id: 'x', name: 'Teyze', roleName: mine.role, owner: mine.owner, permissions: ['glucose', 'insulin', 'meals', 'write', 'sharing'], until: mine.owner ? undefined : NOW };
      return Response.json({ personal: true, accountExists, signedIn: server.signedIn, manyDiaries: true, me });
    }
    if (call === 'POST session') { server.signedIn = true; return new Response(null, { status: 204 }); }
    if (call === 'POST people/invite') return server.invites[body.code] ? Response.json(server.invites[body.code]) : wrong();
    if (call === 'POST people') { server.signedIn = true; return Response.json({ recoveryCode: 'KURTAR-1234' }); }
    if (!server.signedIn) return new Response(null, { status: 401 });
    if (call === 'DELETE session') { server.signedIn = false; return new Response(null, { status: 204 }); }
    if (call === 'GET account') return Response.json({ login: 'teyze', name: 'Teyze', mayCreate, operator, diaries: server.diaries });
    if (call === 'POST account/join') { server.diaries = [...server.diaries, ECE]; return Response.json(ECE); }
    if (call === 'POST account/diaries') { const made = { id: 'd-yeni', person: body.name, role: 'Günlük sahibi', owner: true }; server.diaries = [...server.diaries, made]; return Response.json(made); }
    if (call.endsWith('/deletion')) { if (body.password !== PASSWORD) return Response.json({ detail: 'Şifre yanlış' }, { status: 403 }); server.diaries = server.diaries.filter((d) => !call.includes(d.id)); return new Response(null, { status: 204 }); }
    if (call === 'GET account/family-invites') return Response.json([]);
    if (call === 'POST account/family-invites') return Response.json({ code: 'AILE-KODU', validUntil: NOW });
    if (call.startsWith('GET days/')) {
      if (server.slow) await server.slow;
      const name = server.diaries.find((d) => d.id === diary)!.person;
      return Response.json({ day: '2027-03-05', today: '2027-03-05', now: NOW, summary: { gaps: [] }, events: [{ type: 'meal', id: 'm', sourceEventId: 'm', source: { kind: 'manual', name: 'Elle' }, effectiveAt: NOW, receivedAt: NOW, verification: 'verified', name: `${name} bulgur`, editable: true }] });
    }
    if (init?.method) return new Response(null, { status: 204 });
    return Response.json([]);
  });
  return server;
}

beforeEach(() => { vi.useFakeTimers({ shouldAdvanceTime: true, now: Date.parse(NOW) }); sessionStorage.clear(); keepInvite(undefined); });
afterEach(() => { cleanup(); vi.useRealTimers(); vi.unstubAllGlobals(); });
const click = (name: RegExp | string) => fireEvent.click(screen.getByRole('button', { name }));
const type = (label: RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const bar = () => screen.getByRole('region', { name: 'Açık günlük' }).textContent;

test('birden çok günlük varsa önce sorulur; üstte ve doz formunda kimin günlüğü olduğu yazar, kayıt ona gider', async () => {
  const server = serve();
  render(<App />);
  await screen.findByText('Kimin günlüğünü açacaksınız?');
  expect(server.calls.some((c) => c.call.startsWith('GET days/'))).toBe(false);
  click(/^Ece/);
  await screen.findByText(/Ece bulgur/);
  expect(bar()).toContain('Ece');
  click(/Kayıt ekle/);
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'İnsülin' }));
  const form = within(screen.getByRole('dialog'));
  expect(form.getByText('Günlük:').textContent).toBe('Günlük: Ece');
  fireEvent.change(form.getByLabelText(/Doz|ünite/i), { target: { value: '2' } });
  fireEvent.click(form.getByRole('button', { name: 'Ece için kaydet' }));
  await vi.waitFor(() => expect(server.calls.find((c) => c.call.startsWith('PUT entries/'))?.diary).toBe('d-ece'));

  await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  click('Günlük değiştir');
  expect(screen.queryByText(/Ece bulgur/)).toBeNull();
  click(/^Can/);
  await screen.findByText(/Can bulgur/);
  expect(bar()).toContain('Can');
  expect(screen.queryByText(/Ece bulgur/)).toBeNull();
  expect(server.calls.filter((c) => c.call.startsWith('GET days/')).at(-1)!.diary).toBe('d-can');
});

test('günlük değişince öncekinden geç gelen yanıt gösterilmez', async () => {
  const server = serve();
  let release = () => {};
  server.slow = new Promise((done) => { release = done; });
  render(<App />);
  await screen.findByText('Kimin günlüğünü açacaksınız?');
  click(/^Ece/);
  await vi.waitFor(() => expect(server.calls.some((c) => c.call.startsWith('GET days/'))).toBe(true));
  server.slow = undefined;
  click('Günlük değiştir');
  click(/^Can/);
  await screen.findByText(/Can bulgur/);
  await act(async () => { release(); await Promise.resolve(); });
  await act(() => vi.advanceTimersByTimeAsync(50));
  expect(screen.queryByText(/Ece bulgur/)).toBeNull();
});

test('erişimi biten günlük sekmede seçili kalmış olsa da açılmaz', async () => {
  sessionStorage.setItem('gunluk', 'd-ece');
  const server = serve({ diaries: [CAN] });
  render(<App />);
  await screen.findByText(/Can bulgur/);
  expect(server.calls.some((c) => c.diary === 'd-ece')).toBe(false);
  expect(screen.queryByRole('button', { name: 'Günlük değiştir' })).toBeNull();
});

test('davet bağlantısı kodu doldurur ve adresten silinir; hesap açılınca günlüğe katılınır', async () => {
  history.replaceState(null, '', '/#davet=ABCD-1234');
  const server = serve({ diaries: [], signedIn: false, mayCreate: false });
  server.invites['ABCD-1234'] = { newFamily: false, person: 'Ece', name: 'Hemşire', validUntil: NOW };
  render(<App />);
  await screen.findByText('Ece için tutulan günlüğe "Hemşire" adıyla davet edildiniz.');
  expect(location.hash).toBe('');
  expect(server.calls.every((c) => !c.call.includes('ABCD'))).toBe(true);
  type(/Kullanıcı adı/, 'hemsire');
  type(/en az 12/, PASSWORD);
  type(/tekrar/, 'baska sifre 1234');
  click('Hesap aç');
  await screen.findByText('İki şifre aynı değil.');
  type(/tekrar/, PASSWORD);
  click('Hesap aç');
  await screen.findByText('KURTAR-1234');
  expect(server.calls.find((c) => c.call === 'POST people')!.body).toMatchObject({ code: 'ABCD-1234', login: 'hemsire', name: 'Hemşire' });
  expect(server.calls.find((c) => c.call === 'POST account/join')!.body).toEqual({ code: 'ABCD-1234' });
  click('Kaydettim, devam et');
  await screen.findByText(/Ece bulgur/);
});

test('hesabı olan kişi daveti girişten sonra onaylar; yeni aile daveti açık hesaba işlemez', async () => {
  const server = serve({ diaries: [CAN], signedIn: false });
  server.invites.KOD = { newFamily: false, person: 'Ece', name: 'Teyze', validUntil: NOW };
  server.invites.AILE = { newFamily: true, validUntil: NOW };
  render(<App />);
  fireEvent.click(await screen.findByRole('button', { name: 'Davet kodum var' }));
  type(/Davet kodu/, 'YANLIS');
  click('Devam');
  await screen.findByText('Kod yanlış.');
  click('Giriş ekranına dön');
  click('Davet kodum var');
  type(/Davet kodu/, 'KOD');
  click('Devam');
  fireEvent.click(await screen.findByRole('button', { name: 'Zaten hesabım var' }));
  type(/Kullanıcı adı/, 'teyze');
  type(/Şifre/, PASSWORD);
  click('Giriş yap');
  await screen.findByText(/teyze hesabıyla katılacaksınız/);
  expect(server.calls.some((c) => c.call === 'POST account/join')).toBe(false);
  click('Katıl');
  await screen.findByText(/Ece bulgur/);
  expect(bar()).toContain('Ece');

  history.replaceState(null, '', '/#davet=AILE');
  fireEvent(window, new HashChangeEvent('hashchange'));
  await screen.findByText(/yeni hesap içindir/);
  expect(screen.queryByRole('button', { name: 'Katıl' })).toBeNull();
});

test('ilk hesap kurulum koduyla açılır, sonra günlük kurulur', async () => {
  const server = serve({ diaries: [], signedIn: false, accountExists: false });
  render(<App />);
  await screen.findByText('İlk hesap');
  type(/Kurulum kodu/, 'KURULUM');
  type(/Adınız/, 'Yönetici');
  type(/Kullanıcı adı/, 'yonetici');
  type(/en az 12/, PASSWORD);
  type(/tekrar/, PASSWORD);
  click('Hesap aç');
  await screen.findByText('KURTAR-1234');
  click('Kaydettim, devam et');
  fireEvent.change(await screen.findByLabelText(/Günlük kimin için/), { target: { value: 'Ada' } });
  click('Günlüğü kur');
  await screen.findByText(/Ada bulgur/);
  expect(server.calls.find((c) => c.call === 'POST account/diaries')!.body).toEqual({ name: 'Ada' });
});

test('günlük yalnız sahibince ve şifreyle silinir; yönetici yeni aile daveti verir', async () => {
  const server = serve({ operator: true });
  sessionStorage.setItem('gunluk', 'd-ece');
  render(<App />);
  await screen.findByText(/Ece bulgur/);
  click('Hesabım');
  const dialog = () => within(screen.getByRole('dialog'));
  // Hesap penceresi açık günlüğe kayıt yazmaz; o günlüğün adı başında durmaz.
  expect(dialog().queryByText('Günlük:')).toBeNull();
  fireEvent.click(dialog().getByRole('button', { name: /^Ece/ }));
  expect(dialog().queryByRole('button', { name: 'Günlüğü sil' })).toBeNull();
  dialog().getByRole('button', { name: 'Günlükten ayrıl' });
  click('Geri');
  fireEvent.click(dialog().getByRole('button', { name: /^Can/ }));
  expect(dialog().getByRole('link', { name: 'İndir' }).getAttribute('href')).toBe('/api/v1/export?diary=d-can');
  click('Günlüğü sil');
  type(/Şifreniz/, 'yanlis');
  click('Günlüğü kalıcı olarak sil');
  await screen.findByText('Şifre yanlış.');
  type(/Şifreniz/, PASSWORD);
  await vi.waitFor(() => expect((screen.getByRole('button', { name: 'Günlüğü kalıcı olarak sil' }) as HTMLButtonElement).disabled).toBe(false));
  click('Günlüğü kalıcı olarak sil');
  await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  await screen.findByText(/Ece bulgur/);
  expect(server.diaries).toEqual([ECE]);

  click('Hesabım');
  click('Yeni aile davet et');
  type(/Kimin için/, 'Can ailesi');
  click('Davet oluştur');
  await screen.findByText('AILE-KODU');
  screen.getByText(`${location.origin}/#davet=AILE-KODU`);
  screen.getByRole('img', { name: 'Davet bağlantısının kare kodu' });
});

test('bağlantı ve kare kod aynı daveti taşır; bozuk bağlantı kodsuz açılır', () => {
  history.replaceState(null, '', new URL(inviteLink('A B/ç')).hash);
  expect(takeInvite()).toBe('A B/ç');
  history.replaceState(null, '', '/#davet=ABCD-1234&kod=ABCDEFGHJKLMNP23');
  expect(takeInvite()).toBe('ABCD-1234');
  expect(appLink('ABCD-1234')).toBe(`bakimgunlugu://davet?sunucu=${encodeURIComponent(`${location.hostname}:${location.port || 443}`)}&davet=ABCD-1234&kod=ABCDEFGHJKLMNP23`);
  keepInvite(undefined);
  history.replaceState(null, '', '/#davet=%E0%A4');
  expect(takeInvite()).toBeUndefined();
  expect(location.hash).toBe('');
  const { size, path } = qrPath(inviteLink('ABCD-1234'));
  expect(size).toBeGreaterThanOrEqual(29);
  // Üst sol köşedeki bulucu desen, dört birimlik boşluktan sonra başlar.
  expect(path.startsWith('M4 4h1v1h-1z')).toBe(true);
});

