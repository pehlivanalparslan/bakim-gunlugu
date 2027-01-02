// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { FamilyFeed } from '../src/FamilyFeed';
import { doseLike, type FeedItem } from '../src/feedApi';
import { MeContext, type Permission } from '../src/me';

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const at = (time: string) => `2026-12-23T${time}:00+03:00`;
const ITEMS: FeedItem[] = [
  { id: 'glucose:a', kind: 'glucose', at: at('08:55'), title: 'Sensör: 112 → 64 mg/dL', detail: 'En düşük 64, en yüksek 112', tone: 'low', mine: false, values: [112, 90, 64] },
  { id: 'event:m', kind: 'meal', at: at('09:00'), title: 'Mercimek', detail: '32,5 g karbonhidrat', by: 'Baba', mine: false, entry: 'm', photos: ['p'] },
  { id: 'event:d', kind: 'insulin', at: at('09:05'), title: 'Bolus: 2 ünite', detail: 'Uydurma pompa', note: 'Geç geldi: saat 09:05 için, günlüğe 42 dakika sonra, 23.12 09:47 zamanında ulaştı', arrivedAt: at('09:47'), mine: false },
  { id: 'message:1', kind: 'message', at: at('09:10'), title: '2 ünite yaptım', by: 'Teyze', mine: false, doseLike: true, reply: { id: 'event:m', day: '2026-12-23', title: 'Mercimek', at: at('09:00') } },
  { id: 'message:2', kind: 'message', at: at('09:12'), title: 'Tamam', by: 'Anne', mine: true, deletable: true },
];

function serve(live: object = { mgDl: 64, at: at('09:10'), stale: false }) {
  const server = { calls: [] as [string, string, unknown][], items: ITEMS, down: false, refuse: false };
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (server.down) throw new TypeError('ağ yok');
    const method = init?.method ?? 'GET';
    if (method !== 'GET') {
      server.calls.push([method, url, init?.body ? JSON.parse(init.body as string) : undefined]);
      return server.refuse ? new Response(null, { status: 503 }) : new Response(null, { status: 204 });
    }
    if (url.endsWith('/choice')) return Response.json({ messages: true, records: false, tasks: true });
    return Response.json({ day: '2026-12-23', today: '2026-12-23', now: at('09:15'), live, readers: ['Anne', 'Teyze'], hidden: ['tasks'], items: server.items });
  });
  return server;
}

const show = (...permissions: Permission[]) => render(
  <MeContext value={{ id: 'x', name: 'Anne', roleName: 'Ebeveyn', owner: false, permissions, until: at('10:00') }}><FamilyFeed personal={false} onSignedOut={() => {}} /></MeContext>);

test('kayıtlar ve mesajlar sırasıyla, gerekli açıklamalarla görünür', async () => {
  serve();
  show('feed', 'glucose', 'meals', 'insulin', 'write');
  await screen.findByText('Mercimek');
  const rows = screen.getAllByRole('listitem');
  expect(rows).toHaveLength(5);
  expect(within(rows[0]).getByText('Düşük')).toBeTruthy();
  expect(within(rows[1]).getByText(/Baba ekledi/)).toBeTruthy();
  expect(rows[1].querySelector('img')!.getAttribute('src')).toBe('/api/v1/entries/m/photos/p');
  expect(within(rows[2]).getByText(/42 dakika sonra/)).toBeTruthy();
  expect(within(rows[3]).getByText(/doz kaydı değildir/)).toBeTruthy();
  expect(within(rows[3]).getByText(/Yanıt: Mercimek/)).toBeTruthy();
  expect(within(rows[3]).queryByRole('button', { name: 'Mesajı sil' })).toBeNull();
  expect(screen.getByText(/Akışı görenler: Anne, Teyze/)).toBeTruthy();
  expect(screen.getByText(/bakım görevleri\./)).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Önceki gün' })).toBeNull();
});

test('eski ölçüm büyük yazılmaz', async () => {
  serve({ mgDl: 143, at: at('08:00'), stale: true });
  show('feed', 'glucose');
  const live = await screen.findByLabelText('Son şeker');
  expect(within(live).getByText('Güncel değil')).toBeTruthy();
  expect(live.querySelector('.big')).toBeNull();
  expect(within(live).getByText(/Son ölçüm 143 mg\/dL, saat 08:00/)).toBeTruthy();
});

test('doğrulanamayan mesaj aynı kimlikle yinelenir; doza benzeyen mesaj uyarır', async () => {
  const server = serve();
  show('feed', 'glucose', 'write', 'insulin');
  const field = await screen.findByLabelText('Mesaj');
  fireEvent.change(field, { target: { value: '3,5 ünite yaptım' } });
  expect(screen.getByText(/Mesaj doz kaydı oluşturmaz/)).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Yanıtla: Mercimek' }));
  expect(screen.getByText(/yalnız yanıtladığınız kaydı görebilenler/)).toBeTruthy();
  server.refuse = true;
  fireEvent.click(screen.getByRole('button', { name: 'Gönder' }));
  await screen.findByText(/Gönderildiği doğrulanamadı/);
  expect((screen.getByLabelText('Mesaj') as HTMLTextAreaElement).value).toBe('3,5 ünite yaptım');
  server.refuse = false;
  fireEvent.click(screen.getByRole('button', { name: 'Gönder' }));
  await waitFor(() => expect((screen.getByLabelText('Mesaj') as HTMLTextAreaElement).value).toBe(''));
  expect(server.calls).toHaveLength(2);
  expect(server.calls[0]).toEqual(server.calls[1]);
  expect(server.calls[0][2]).toEqual({ text: '3,5 ünite yaptım', replyTo: { id: 'event:m', day: '2026-12-23' } });
  // Mesajdan hiçbir kayıt isteği çıkmaz.
  expect(server.calls.every(([, url]) => url.startsWith('/api/v1/feed/messages/'))).toBe(true);
});

test('kendi mesajı onaydan sonra silinir, bildirim seçimi kaydedilir', async () => {
  const server = serve();
  show('feed');
  fireEvent.click(await screen.findByRole('button', { name: 'Mesajı sil' }));
  expect(server.calls).toEqual([]);
  fireEvent.click(screen.getByRole('button', { name: 'Kalıcı olarak sil' }));
  await waitFor(() => expect(server.calls).toEqual([['DELETE', '/api/v1/feed/messages/2', undefined]]));
  fireEvent.click(screen.getByRole('button', { name: 'Bildirimler' }));
  const dialog = within(screen.getByRole('dialog'));
  fireEvent.click(await dialog.findByLabelText(/Elle eklenen kayıtlar/));
  fireEvent.click(dialog.getByRole('button', { name: 'Kaydet' }));
  await waitFor(() => expect(server.calls.at(-1)).toEqual(['PUT', '/api/v1/feed/choice', { messages: true, records: true, tasks: true }]));
  // Kayıt ekleme izni olmayan kişiye düğmesi gösterilmez.
  expect(screen.queryByRole('button', { name: 'Kayıt ekle' })).toBeNull();
});

test('ağ kesilince eski liste uyarıyla kalır', async () => {
  const server = serve();
  show('feed', 'history');
  fireEvent.click(await screen.findByRole('button', { name: 'Mesajı sil' }));
  server.down = true;
  fireEvent.click(screen.getByRole('button', { name: 'Önceki gün' }));
  await screen.findByText(/Akış alınamadı/);
  expect(screen.queryByText('Mercimek')).toBeNull();
});

test('doza benzeyen metni tanır', () => {
  for (const text of ['3 ünite', '2,5ü yaptım', '4 U', '1.5 unite', '6 units']) expect(doseLike(text), text).toBe(true);
  for (const text of ['3 üzüm', '45 g', 'ünite', 'saat 3', '2 ütü']) expect(doseLike(text), text).toBe(false);
});
