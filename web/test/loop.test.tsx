// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import { LoopPanel } from '../src/LoopSetup';
import type { LoopView } from '../src/loopApi';

const sample = (): LoopView => JSON.parse(readFileSync(resolve(__dirname, '../../contract/expected/loop-setup.json'), 'utf8'));
const fresh = (): LoopView => ({ ...sample(), accepted: false, app: undefined, github: undefined, done: [], steps: [], build: undefined, checkedAt: undefined });
const sent: { url: string; method: string; body: any }[] = [];

function serve(view: LoopView, answer: (url: string, method: string) => Response = () => new Response(JSON.stringify(view))) {
  sent.length = 0;
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (!init?.method) return new Response(JSON.stringify(view));
    sent.push({ url, method: init.method, body: init.body && JSON.parse(String(init.body)) });
    return answer(url, init.method);
  });
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const changed = vi.fn();
const show = () => render(<LoopPanel loads={0} onChanged={changed} onSignedOut={() => {}} />);
const click = (name: RegExp | string) => fireEvent.click(screen.getByRole('button', { name }));

test('uyarı onaylanmadan adımlar görünmez', async () => {
  serve(fresh(), () => new Response(JSON.stringify({ ...fresh(), accepted: true })));
  show();
  fireEvent.click(await screen.findByRole('button', { name: 'Nasıl kurulur?' }));
  expect(screen.getByText(/onaylı tıbbi cihaz değildir/)).toBeTruthy();
  expect(screen.queryByText('Hangisini kuracaksınız?')).toBeNull();
  expect((screen.getByRole('button', { name: 'Devam et' }) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(screen.getByRole('checkbox'));
  click('Devam et');
  expect(await screen.findByText('Hangisini kuracaksınız?')).toBeTruthy();
  expect(sent[0]).toMatchObject({ url: '/api/v1/loop-setup', method: 'PUT', body: { accepted: true, done: [] } });
  expect(screen.getByRole('rowheader', { name: /Omnipod DASH/ })).toBeTruthy();
});

test('kartta ilerleme ve bitiş günü; adımlarda sonuç ve resmî bağlantı görünür', async () => {
  serve(sample());
  show();
  expect(await screen.findByText(/9\/14 adım tamam/)).toBeTruthy();
  expect(screen.getByText(/8 Ocak.* gününe kadar açılır, 11 gün kaldı/).className).toBe('banner');
  click('Adımları aç');
  const build = within(screen.getByText(/uygulamasını derleyin/).closest('li')!);
  expect(build.getByText('Düzeltilmeli')).toBeTruthy();
  expect(build.getByText(/bilgisayar ayıramadı/)).toBeTruthy();
  for (const link of screen.getAllByRole('link') as HTMLAnchorElement[]) expect([link.rel, link.protocol]).toEqual(['noreferrer', 'https:']);
  // GitHub'da görülen adımın işareti kaldırılamaz.
  expect(within(screen.getByText(/Değerleri doğrulayın/).closest('li')!).queryByRole('checkbox')).toBeNull();
});

test('adım işaretlenince öncekiler korunur, hesap adı saklanıp denetlenir', async () => {
  serve(sample());
  show();
  fireEvent.click(await screen.findByRole('button', { name: 'Adımları aç' }));
  fireEvent.click(within(screen.getByText(/^\d+\. TestFlight grubuna kendinizi/).closest('li')!).getByRole('checkbox'));
  await waitFor(() => expect(sent).toHaveLength(1));
  expect(sent[0].body).toMatchObject({ app: 'loop', github: 'ayse-t1d', done: [...sample().done, 'testflight'] });
  await waitFor(() => expect((screen.getByRole('button', { name: 'Denetle' }) as HTMLButtonElement).disabled).toBe(false));
  fireEvent.change(screen.getByLabelText('GitHub adınız'), { target: { value: ' baska-ad ' } });
  click('Denetle');
  await waitFor(() => expect(sent).toHaveLength(3));
  expect(sent[1].body.github).toBe('baska-ad');
  expect(sent[2]).toMatchObject({ url: '/api/v1/loop-setup/check', method: 'POST' });
});

test('denetim hatası pencerede kalır, silme onay ister', async () => {
  serve(sample(), (url, method) => method === 'DELETE' ? new Response(null, { status: 204 })
    : url.endsWith('check') ? new Response(JSON.stringify({ detail: 'GitHub\'a ulaşılamadı' }), { status: 503 }) : new Response(JSON.stringify(sample())));
  show();
  fireEvent.click(await screen.findByRole('button', { name: 'Adımları aç' }));
  click('Denetle');
  expect((await screen.findByRole('alert')).textContent).toContain('GitHub\'a ulaşılamadı');
  click('Kurulum kaydını sil');
  expect(sent.some((s) => s.method === 'DELETE')).toBe(false);
  click('Evet, sil');
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  expect(sent.at(-1)!.method).toBe('DELETE');
});
