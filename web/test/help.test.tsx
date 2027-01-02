// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { Help } from '../src/Help';
import type { PlacesView } from '../src/help';

const read = (kind: string): PlacesView => JSON.parse(readFileSync(`../contract/expected/places-${kind}.json`, 'utf8'));
const asked: { path: string; body: unknown }[] = [];
const serve = (view: PlacesView | number) => vi.stubGlobal('fetch', async (path: string, init: RequestInit) => {
  asked.push({ path, body: JSON.parse(init.body as string) });
  return typeof view === 'number' ? new Response('', { status: view }) : Response.json(view);
});
const position = (give: (ok: PositionCallback, no: PositionErrorCallback) => void) =>
  vi.stubGlobal('navigator', { ...navigator, geolocation: { getCurrentPosition: give } });
const here = () => position((ok) => ok({ coords: { latitude: 41.000449, longitude: 29.000551 } } as GeolocationPosition));
const click = (name: string) => fireEvent.click(screen.getByRole('button', { name }));
const call = () => within(screen.getByRole('region', { name: 'Acil numara' })).getByRole('link');
const choose = (value: string) => fireEvent.change(screen.getByLabelText('Bulunduğunuz ülke'), { target: { value } });

afterEach(() => { cleanup(); vi.unstubAllGlobals(); localStorage.clear(); asked.length = 0; });

test('acil numara internet, giriş ve konum olmadan görünür; ülkeye göre değişir ve hatırlanır', () => {
  vi.stubGlobal('fetch', () => { throw new Error('istek gitmemeli'); });
  position(() => { throw new Error('konum sorulmamalı'); });
  render(<Help onClose={() => {}} />);
  expect(call().getAttribute('href')).toBe('tel:112');
  expect(screen.queryByRole('button', { name: 'En yakın hastane' })).toBeNull();
  expect(screen.getByRole('link', { name: 'Haritada hastane ara' })).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Alo 182' }).getAttribute('href')).toBe('tel:182');
  choose('US');
  expect(call().getAttribute('href')).toBe('tel:911');
  expect(screen.queryByRole('link', { name: 'Alo 182' })).toBeNull();
  cleanup();
  render(<Help onClose={() => {}} />);
  expect(call().getAttribute('href')).toBe('tel:911');
  choose('');
  expect(call().getAttribute('href')).toBe('tel:112');
  expect(screen.getByText(/numarasını doğrulayamadık/)).toBeTruthy();
});

test('seyahat rehberi ekranı ülkesi seçili açabilir', () => {
  render(<Help country="JP" onClose={() => {}} />);
  expect(call().getAttribute('href')).toBe('tel:119');
});

test('hastane araması konumu yuvarlar ve kaynağın yazmadığını söyler', async () => {
  serve(read('hospital'));
  here();
  render(<Help canSearch onClose={() => {}} />);
  expect(asked).toEqual([]);
  click('En yakın hastane');
  const list = within(await screen.findByRole('region', { name: 'En yakın hastane' }));
  expect(asked).toEqual([{ path: '/api/v1/places', body: { kind: 'hospital', latitude: 41, longitude: 29.001 } }]);
  expect(list.getAllByRole('heading').map((h) => h.textContent)).toEqual(['Örnek Hastane A', 'Örnek Hastane B', 'Örnek Göz Hastanesi']);
  expect(list.getByText('Acil servisi olup olmadığı yazmıyor')).toBeTruthy();
  expect(list.getByText('Kaynakta acil servisi yok yazıyor')).toBeTruthy();
  expect(list.getByText(/diyabet aciline baktığı bilinmiyor/)).toBeTruthy();
  expect(list.getByText('yaklaşık 2,2 km · Örnek Sokak')).toBeTruthy();
});

test('nöbetçi bilgisi yoksa eczane açık diye gösterilmez, varsa bitiş saati yazar', async () => {
  serve(read('pharmacy'));
  here();
  render(<Help canSearch onClose={() => {}} />);
  click('En yakın eczane');
  expect(await screen.findByText(/açık veya nöbetçi olduğu bilinmiyor/)).toBeTruthy();
  serve({ test: false, country: 'TR', duty: 'listed', places: [{ name: 'Nöbetçi Eczane', latitude: 41, longitude: 29, distanceM: 400, dutyUntil: '2026-12-29T09:00:00+03:00' }] });
  click('En yakın eczane');
  expect(await screen.findByText(/Nöbet bitişi: 29 Aralık/)).toBeTruthy();
  expect(screen.queryByText(/nöbetçi olduğu bilinmiyor/)).toBeNull();
});

test('konumun ülkesi başkaysa acil numara ona geçer', async () => {
  serve({ test: false, country: 'DE', duty: 'off', places: [] });
  here();
  render(<Help canSearch country="JP" onClose={() => {}} />);
  click('En yakın hastane');
  expect(await screen.findByText('Ülke konumunuza göre seçildi: Almanya.')).toBeTruthy();
  expect(call().getAttribute('href')).toBe('tel:112');
  expect(screen.getByText(/yakında olmadığı anlamına gelmez/)).toBeTruthy();
});

test('izin verilmezse veya servis yanıt vermezse harita ve numara kalır', async () => {
  position((_, no) => no({ code: 1 } as GeolocationPositionError));
  render(<Help canSearch onClose={() => {}} />);
  click('En yakın hastane');
  expect((await screen.findByRole('alert')).textContent).toContain('Konum izni verilmedi. Haritada arayabilirsiniz.');
  serve(503);
  here();
  click('En yakın eczane');
  expect((await screen.findByText(/Arama servisi yanıt vermedi/)).textContent).toContain('Haritada');
  expect(call().getAttribute('href')).toBe('tel:112');
});
