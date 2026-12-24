// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { App } from '../src/App';
import { toggle } from '../src/Sharing';
import type { Permission } from '../src/me';
import type { PermissionInfo, Task } from '../src/shareApi';

const NOW = '2027-03-05T09:30:00+03:00';
const TASK: Task = {
  id: 't1', version: 1, kind: 'insulin', title: 'Öğle dozu', plannedUnits: 3, createdBy: 'Anne', createdAt: NOW, audience: ['Anne', 'Öğretmen'],
  status: 'waiting', statusText: 'Henüz kimse üstlenmedi', late: false, closed: false,
  stages: [{ code: 'read', name: 'Okundu', state: 'waiting', text: 'Henüz kimse açmadı' }, { code: 'confirmed', name: 'Cihaz teyidi', state: 'review', text: 'Teyit yok' }],
  actions: ['take', 'report'], candidates: [], history: [{ at: NOW, person: 'Anne', text: 'görevi oluşturdu' }],
};
const INFO = (code: Permission, needs: Permission[] = [], action = false): PermissionInfo => ({ code, name: code, description: '', action, needs });

function serve(permissions: Permission[], answer: (call: string, body: unknown) => Response | undefined = () => undefined, owner = false) {
  const calls: { call: string; body: any }[] = [];
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    const call = `${init?.method ?? 'GET'} ${url.replace('/api/v1/', '')}`;
    const body = init?.body ? JSON.parse(init.body as string) : undefined;
    calls.push({ call, body });
    const special = answer(call, body);
    if (special) return special;
    if (call === 'GET session') return Response.json({ personal: true, accountExists: true, signedIn: true, me: { id: 'x', name: 'Teyze', roleName: 'Refakatçi', owner, permissions, until: owner ? undefined : NOW } });
    if (call.startsWith('GET days/')) return Response.json({ day: '2027-03-05', today: '2027-03-05', now: NOW, summary: { gaps: [] }, events: [], hidden: ['insulin', 'meals'] });
    if (call === 'GET tasks') return Response.json({ now: NOW, people: [{ id: 'owner', name: 'Anne' }], tasks: [TASK] });
    return new Response(null, { status: 204 });
  });
  return calls;
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const click = (name: RegExp | string) => fireEvent.click(screen.getByRole('button', { name }));

test('paylaşılmayan bölüm ve yapılamayacak iş görünmez, "kayıt yok" ile karışmaz', async () => {
  serve(['glucose']);
  render(<App />);
  await screen.findByText(/Sizinle paylaşılmayanlar: insülin kayıtları, öğünler/);
  expect(screen.queryByText('Teyitli insülin')).toBeNull();
  for (const name of ['Rapor', 'Bakım', 'Görevler', 'Paylaşım', 'Kayıt ekle', 'Şimdi ne yapmalı?', 'Önceki gün']) expect(screen.queryByRole('button', { name })).toBeNull();
  screen.getByText(/Teyze olarak girdiniz/);
});

test('yanıt kaybolunca aynı istek kimliğiyle yeniden denenir', async () => {
  let lost = true;
  const calls = serve(['tasks'], (call) => {
    if (!call.startsWith('PUT tasks/t1/actions/')) return undefined;
    if (lost) { lost = false; throw new TypeError('ağ yok'); }
    return Response.json(TASK);
  });
  render(<App />);
  fireEvent.click(await screen.findByText('Öğle dozu'));
  click('Ben ilgileniyorum');
  await screen.findByText(/ikinci işlem oluşmaz/);
  await vi.waitFor(() => expect((screen.getByRole('button', { name: 'Ben ilgileniyorum' }) as HTMLButtonElement).disabled).toBe(false));
  click('Ben ilgileniyorum');
  await vi.waitFor(() => expect(screen.queryByText(/ikinci işlem oluşmaz/)).toBeNull());
  const sent = calls.filter((c) => c.call.includes('/actions/'));
  expect(sent).toHaveLength(2);
  expect(sent[1].call).toBe(sent[0].call);
  expect(sent[0].body).toEqual({ action: 'take', version: 1 });
});

test('başkası önce davrandıysa neden gösterilir ve görev yenilenir', async () => {
  const calls = serve(['tasks'], (call) => call.includes('/actions/') ? Response.json({ detail: 'Bu sırada Öğretmen işlem yaptı' }, { status: 409 }) : undefined);
  render(<App />);
  fireEvent.click(await screen.findByText('Öğle dozu'));
  const before = calls.filter((c) => c.call === 'GET tasks').length;
  click('Ben ilgileniyorum');
  await screen.findByText('Bu sırada Öğretmen işlem yaptı.');
  await vi.waitFor(() => expect(calls.filter((c) => c.call === 'GET tasks').length).toBeGreaterThan(before));
});

test('bildirimde bilinmeyen miktar sıfır gönderilmez', async () => {
  const calls = serve(['tasks']);
  render(<App />);
  fireEvent.click(await screen.findByText('Öğle dozu'));
  click('Sonucu bildir');
  click('Bildir');
  screen.getByText('Sonucu seçin.');
  click('Kısmen');
  screen.getByText(/insülin toplamını değiştirmez/);
  click('Bildir');
  await vi.waitFor(() => expect(calls.some((c) => c.call.includes('/actions/'))).toBe(true));
  const { body } = calls.find((c) => c.call.includes('/actions/'))!;
  expect(body.outcome).toBe('partial');
  expect('units' in body).toBe(false);
});

test('uzun etkili insülin görevi ayrı türle kaydedilir', async () => {
  const calls = serve(['tasks']);
  render(<App />);
  fireEvent.click(await screen.findByRole('button', { name: 'Görev ekle' }));
  click('Uzun etkili');
  expect(screen.getByRole('button', { name: 'İnsülin' }).getAttribute('aria-pressed')).toBe('true');
  fireEvent.change(screen.getByLabelText('Ne yapılacak?'), { target: { value: 'Gece insülini' } });
  fireEvent.change(screen.getByLabelText(/^Miktar/), { target: { value: '14' } });
  click('Kaydet');
  await vi.waitFor(() => expect(calls.find((c) => c.call.startsWith('PUT tasks/'))?.body).toMatchObject({ kind: 'longInsulin', plannedUnits: 14 }));
});

test('kişi eklerken önce önizleme gösterilir, sonra kaydedilip kod alınır', async () => {
  const roles = [{ code: 'school', name: 'Okul', days: 120, maxDays: 366, permissions: ['card', 'tasks'] }];
  const calls = serve(['glucose', 'sharing', 'tasks', 'card'], (call) => {
    if (call === 'GET members') return Response.json({ now: NOW, ownerName: 'Anne', roles, permissions: [INFO('glucose'), INFO('card'), INFO('tasks', [], true)], members: [] });
    if (call === 'POST members/preview') return Response.json({ text: 'Önizleme metni', lines: [{ shared: false, title: 'Şeker', answer: 'görmez', text: '' }, { shared: true, title: 'Kart', answer: 'görür', text: 'x' }] });
    if (call.endsWith('/invite')) return Response.json({ code: 'ABCD-EFGH', validUntil: NOW });
    return undefined;
  }, true);
  render(<App />);
  fireEvent.click(await screen.findByRole('button', { name: 'Paylaşım' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Kişi ekle' }));
  fireEvent.change(screen.getByLabelText(/^Rol/), { target: { value: 'school' } });
  fireEvent.change(screen.getByLabelText(/^Ad \(/), { target: { value: 'Öğretmen' } });
  expect((screen.getByLabelText(/^glucose/) as HTMLInputElement).checked).toBe(false);
  click('Önizle');
  await screen.findByText('Şeker: görmez');
  expect(calls.some((c) => c.call.startsWith('PUT members/'))).toBe(false);
  click('Kaydet ve davet kodu al');
  await screen.findByText('ABCD-EFGH');
  expect(calls.find((c) => c.call.startsWith('PUT members/'))!.body).toMatchObject({ name: 'Öğretmen', role: 'school', permissions: ['card', 'tasks'], until: '2027-07-03T09:30:00+03:00' });
});

test('izin, gerektirdikleriyle açılır ve bağlı olanlarla kapanır', () => {
  const all = [INFO('glucose'), INFO('insulin'), INFO('dose', ['glucose', 'insulin'])];
  expect(toggle(all, [], 'dose', true)).toEqual(['dose', 'glucose', 'insulin']);
  expect(toggle(all, ['dose', 'glucose', 'insulin'], 'glucose', false)).toEqual(['insulin']);
});

test('davet koduyla katılan kişi kendi şifresini belirler', async () => {
  const calls = serve([], (call) => call === 'GET session' ? Response.json({ personal: true, accountExists: true, signedIn: false }) : undefined);
  render(<App />);
  fireEvent.click(await screen.findByRole('button', { name: 'Davet kodum var' }));
  fireEvent.change(screen.getByLabelText(/Davet kodu/), { target: { value: 'ABCD' } });
  fireEvent.change(screen.getByLabelText(/en az 12/), { target: { value: 'dogru sifre 1234' } });
  fireEvent.change(screen.getByLabelText(/tekrar/), { target: { value: 'dogru sifre 1234' } });
  click('Katıl');
  await vi.waitFor(() => expect(calls.find((c) => c.call === 'POST join')?.body).toEqual({ code: 'ABCD', password: 'dogru sifre 1234' }));
});
