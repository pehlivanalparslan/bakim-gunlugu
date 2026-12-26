// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { AttentionCard } from '../src/Attention';

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

function serve(signal?: object) {
  const server = { signal, down: false, told: [] as string[] };
  const time = { id: 'a', at: '2026-12-26T04:00:00+03:00', until: '2026-12-26T04:30:00+03:00' };
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    expect(url).toBe('/api/v1/attention');
    if (server.down) throw new TypeError('ağ yok');
    if (init?.method === 'PUT') {
      const { kind } = JSON.parse(init.body as string);
      server.told.push(kind);
      server.signal = { ...time, kind, person: 'Ada', mine: true };
      return new Response(null, { status: 204 });
    }
    if (init?.method === 'DELETE') { server.signal = undefined; return new Response(null, { status: 204 }); }
    return Response.json({ now: time.at, signal: server.signal });
  });
  return server;
}
const button = (name: string) => screen.queryByRole('button', { name });

test('başkasının haberini gösterir, yanıt ve geri alma gönderilir', async () => {
  const server = serve({ id: 'x', kind: 'help', person: 'Teyze', mine: false, at: '2026-12-26T04:00:00+03:00', until: '2026-12-26T04:30:00+03:00' });
  render(<AttentionCard />);
  await screen.findByText('Teyze bakmanızı istiyor');
  expect(screen.getByText(/Saat 04:00/)).toBeTruthy();
  expect(button('Haberi geri al')).toBeNull();
  fireEvent.click(button('Ben ilgileniyorum')!);
  await screen.findByText('İlgilendiğinizi haber verdiniz');
  expect(server.told).toEqual(['handling']);
  expect(screen.getByText(/Şeker verildiği anlamına gelmez/)).toBeTruthy();
  expect(button('Ben ilgileniyorum')).toBeNull();
  await waitFor(() => expect((button('Haberi geri al') as HTMLButtonElement).disabled).toBe(false));
  fireEvent.click(button('Haberi geri al')!);
  await screen.findByText(/kimsenin uyarısını susturmaz/);
});

test('verilemeyen haber verilmiş gibi görünmez', async () => {
  const server = serve();
  render(<AttentionCard />);
  await screen.findByText(/kimsenin uyarısını susturmaz/);
  server.down = true;
  fireEvent.click(button('Ben ilgileniyorum')!);
  await screen.findByText('Haber verildiği doğrulanamadı. Yeniden deneyin.');
  expect(screen.queryByText('İlgilendiğinizi haber verdiniz')).toBeNull();
});
