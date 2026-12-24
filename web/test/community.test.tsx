// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { App } from '../src/App';
import type { Me, Post } from '../src/community/api';
import { Community } from '../src/community/Community';

const adult: Me = { id: 'papatya', name: 'Papatya', space: 'adult', moderator: false };
const question: Post = { id: 'q1', space: 'adult', topic: 'daily', title: 'Set değişimi', body: '<img src=x onerror=alert(1)>', at: '2026-12-24T12:00:00+03:00', author: { id: 'lodos', name: 'Lodos', moderator: false }, mine: false, urgent: false, dose: false, answers: 1 };

function serve(me: Me | undefined, routes: Record<string, (body: any) => unknown> = {}) {
  const calls: { call: string; body: any }[] = [];
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    const call = `${init?.method ?? 'GET'} ${url.replace('/api/v1/', '').replace(/\?.*/, '').replace(/[0-9a-f]{8}-[0-9a-f-]{27}/g, '*')}`;
    const body = init?.body ? JSON.parse(init.body as string) : undefined;
    calls.push({ call, body });
    if (call === 'GET session') return Response.json({ contact: '', youth: true, meetings: true, samples: [], me });
    const answer = routes[call]?.(body);
    if (answer instanceof Response) return answer;
    return answer === undefined ? new Response(null, { status: 204 }) : Response.json(answer);
  });
  return calls;
}
const refusal = (code: string, detail: string, status = 409) => Response.json({ code, detail }, { status });
const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));

afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.useRealTimers(); });

test('acil uyarısı yazı gönderilmeden çıkar; onaylanınca aynı kimlikle gönderilir', async () => {
  let warned = false;
  const calls = serve(adult, { 'GET questions': () => [question], 'GET questions/*': () => ({ question, answers: [] }), 'PUT questions/*': (b) => (b.notUrgent ? undefined : (warned = true, refusal('urgent', 'Acil'))) });
  const urls: string[] = [];
  const inner = fetch;
  vi.stubGlobal('fetch', (url: string, init?: RequestInit) => { if (init?.method === 'PUT') urls.push(url); return inner(url, init); });
  render(<Community />);
  await screen.findByText('Set değişimi');
  click('Soru sor');
  const form = within(screen.getByRole('dialog'));
  fireEvent.change(form.getByLabelText('Konu'), { target: { value: 'daily' } });
  fireEvent.change(form.getByLabelText('Başlık'), { target: { value: 'Yardım' } });
  fireEvent.change(form.getByLabelText('Sorunuz'), { target: { value: 'Oğlum kusuyor' } });
  fireEvent.click(form.getByRole('button', { name: 'Yayımla' }));
  const alert = await form.findByRole('alert');
  expect(warned).toBe(true);
  expect(within(alert).getByRole('link', { name: "112'yi ara" }).getAttribute('href')).toBe('tel:112');
  fireEvent.click(form.getByRole('button', { name: 'Acil değil, yazıyı gönder' }));
  await screen.findByRole('button', { name: 'Sorulara dön' });
  expect(calls.filter((c) => c.call === 'PUT questions/*').map((c) => c.body.notUrgent)).toEqual([false, true]);
  expect(urls[0]).toBe(urls[1]);
});

test('üyelerin yazdığı metin düz yazıdır, doz geçen cevap uyarı taşır', async () => {
  serve(adult, { 'GET questions': () => [question], 'GET questions/q1': () => ({ question, answers: [{ ...question, id: 'a1', title: undefined, body: 'Ben 4 ünite yapıyorum', dose: true }] }) });
  render(<Community />);
  fireEvent.click(await screen.findByText('Set değişimi'));
  await screen.findByText('<img src=x onerror=alert(1)>');
  expect(document.querySelector('.written img')).toBeNull();
  expect(screen.getByText(/Başkasının dozu size uymaz/)).toBeTruthy();
  expect(screen.getByText(/tıbbi tavsiye değildir/)).toBeTruthy();
});

test('genç üyeye toplantı ve denetim, üyeye yaş alanı seçimi görünmez', async () => {
  serve({ ...adult, space: 'youth' }, { 'GET questions': () => [] });
  render(<Community />);
  await screen.findByText(/henüz soru yok/);
  expect(screen.queryByRole('button', { name: 'Toplantı' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Denetim' })).toBeNull();
  expect(screen.queryByRole('group', { name: 'Yaş alanı' })).toBeNull();
});

test('sohbet denetçi yokken kapalıdır, açılınca kendiliğinden yazılabilir olur', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  let open = false;
  serve(adult, { 'GET questions': () => [], 'GET chat': () => ({ open, messages: [{ ...question, title: undefined, body: 'Selam' }] }) });
  render(<Community />);
  fireEvent.click(await screen.findByRole('button', { name: 'Sohbet' }));
  await screen.findByText(/yazmaya kapalı/);
  expect(screen.queryByLabelText('İletiniz')).toBeNull();
  open = true;
  await act(() => vi.advanceTimersByTimeAsync(2500));
  await screen.findByLabelText('İletiniz');
});

test('bildirme neden ister ve kimin bildirdiğinin gizli olduğunu söyler', async () => {
  const calls = serve(adult, { 'GET questions': () => [question], 'GET questions/q1': () => ({ question, answers: [] }) });
  render(<Community />);
  fireEvent.click(await screen.findByText('Set değişimi'));
  fireEvent.click(await screen.findByRole('button', { name: 'Bildir' }));
  const form = within(screen.getByRole('dialog'));
  fireEvent.click(form.getByRole('button', { name: 'Bildir' }));
  await form.findByText('Bildirme nedenini seçin.');
  fireEvent.click(form.getByLabelText('Bir çocuğun güvenliği'));
  fireEvent.click(form.getByRole('button', { name: 'Bildir' }));
  await screen.findByText(/Kimin bildirdiği kimseye gösterilmez/);
  expect(calls.at(-1)).toMatchObject({ call: 'PUT posts/q1/reports/*', body: { reason: 'child' } });
});

test('günlükte topluluk bağlantısı yalnız adres ayarlanmışsa görünür ve adresini vermez', async () => {
  const session = (communityUrl?: string) => vi.stubGlobal('fetch', async (url: string) => url.endsWith('/session')
    ? Response.json({ personal: false, accountExists: true, signedIn: true, communityUrl }) : new Response(null, { status: 500 }));
  session();
  render(<App />);
  await screen.findByRole('button', { name: 'Günlük' });
  expect(screen.queryByRole('link', { name: /Topluluk/ })).toBeNull();
  cleanup();
  session('http://127.0.0.1:8090');
  render(<App />);
  const link = await screen.findByRole('link', { name: /Topluluk/ });
  expect([link.getAttribute('href'), link.getAttribute('rel'), link.getAttribute('target')]).toEqual(['http://127.0.0.1:8090', 'noopener noreferrer', '_blank']);
});
