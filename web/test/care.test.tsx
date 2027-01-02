// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, expect, test, vi } from 'vitest';
import { Care } from '../src/Care';

const expected = (name: string) => JSON.parse(readFileSync(resolve(__dirname, `../../contract/expected/${name}.json`), 'utf8'));
const sample = () => expected('care');
const sent: { url: string; method: string; body: any }[] = [];

const countries = [
  { code: 'US', name: 'Amerika Birleşik Devletleri', zones: [{ id: 'America/New_York', name: 'New York' }, { id: 'America/Chicago', name: 'Chicago' }] },
  { code: 'AT', name: 'Avusturya', zones: [{ id: 'Europe/Vienna', name: 'Viyana' }] },
];

function serve(view = sample(), save: () => Response = () => new Response(null, { status: 204 })) {
  sent.length = 0;
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (url.endsWith('/care/countries')) return new Response(JSON.stringify(countries));
    if (!init?.method) return new Response(JSON.stringify(url.endsWith('/health') ? expected('health') : view));
    sent.push({ url, method: init.method, body: init.body && JSON.parse(String(init.body)) });
    return url.endsWith('exercise-check') ? new Response(JSON.stringify({ level: 'stop', title: 'Henüz başlamayın', steps: ['Karbonhidrat verin.'] })) : save();
  });
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const section = (name: string) => within(screen.getByRole('region', { name }));
const click = (name: RegExp | string) => fireEvent.click(screen.getByRole('button', { name }));
const fill = (label: RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

test('süresi geçen parça, azalan malzeme ve dinlenen bölge görünür', async () => {
  serve();
  render(<Care />);
  expect((await screen.findByRole('region', { name: 'Yapılacaklar' })).textContent).toContain('İnfüzyon seti değişim zamanı geçti');
  expect(section('Sensör ve pompa').getByRole('button', { name: /İnfüzyon seti.*Karın sol.*Değişim zamanı geçti/ })).toBeTruthy();
  expect(section('Sensör ve pompa').getByText(/En uzun süredir dinlenen/).textContent).toContain('Kol sağ');
  expect(section('Malzeme').getByText('Azaldı')).toBeTruthy();
  expect(section('Acil durum ve okul kartı').getByText(/9 gram hızlı şeker/)).toBeTruthy();
  expect(section('Düzenli kontroller').getByText(/%7,6 .*%7,2/)).toBeTruthy();
});

test('set değişimi son kullanılan süreyle kaydedilir', async () => {
  serve();
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: /^İnfüzyon seti/ }));
  expect((screen.getByLabelText(/Kaç gün/) as HTMLInputElement).value).toBe('3');
  fill(/Takıldığı yer/, 'armRight');
  click('Kaydet');
  expect(await screen.findByText('İnfüzyon seti değişimi kaydedildi.')).toBeTruthy();
  expect(sent[0]).toMatchObject({ method: 'PUT', body: { kind: 'change', at: '2026-12-23T14:00:00+03:00', item: 'set', lastsDays: 3, site: 'armRight' } });
});

test('sayı olmayan keton gönderilmez, sunucu hatası formda kalır', async () => {
  serve(sample(), () => new Response(JSON.stringify({ detail: 'Keton çok yüksek' }), { status: 400 }));
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Keton ekle' }));
  fill(/Kandaki keton/, 'az');
  click('Kaydet');
  expect(screen.getByRole('alert').textContent).toContain('Sayıları rakamla yazın');
  expect(sent).toHaveLength(0);
  fill(/Kandaki keton/, '1,2');
  click('Kaydet');
  await waitFor(() => expect(screen.getByRole('alert').textContent).toBe('Kaydedilmedi: Keton çok yüksek.'));
  expect(sent[0].body.ketoneMmolL).toBe(1.2);
});

test('egzersiz yanıtı, değerler değişince kalkar', async () => {
  serve();
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Başlamadan önce kontrol et' }));
  fill(/Şu anki şeker/, '85');
  click('Kontrol et');
  expect(await screen.findByText('Henüz başlamayın')).toBeTruthy();
  expect(sent[0].body).toEqual({ glucoseMgDl: 85, falling: false, severeLow: false, loop: false });
  fill(/Şu anki şeker/, '120');
  expect(screen.queryByText('Henüz başlamayın')).toBeNull();
});

test('kart düzenlenince gösterilmeyen kişiler korunur', async () => {
  const view = sample();
  view.card.card.contacts = [1, 2, 3, 4].map((n) => ({ name: `Kişi ${n}`, phone: `050000000${n}` }));
  serve(view);
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Düzenle' }));
  fill(/Kilo/, '27,5');
  click('Kaydet');
  await screen.findByText('Acil durum kartı kaydedildi.');
  expect(sent[0].body.weightKg).toBe(27.5);
  expect(sent[0].body.contacts).toHaveLength(4);
});

test('sunucuya ulaşılamazsa "bekleyen iş yok" denmez', async () => {
  vi.stubGlobal('fetch', async () => new Response('', { status: 502 }));
  render(<Care />);
  expect((await screen.findByRole('alert')).textContent).toContain('Veri alınamadı');
  expect(screen.queryByRole('region', { name: 'Yapılacaklar' })).toBeNull();
});

test('malzeme yeriyle, bitiş tahmini aralıkla görünür; geçmiş yetmezse nedeni yazılır', async () => {
  serve();
  render(<Care />);
  await screen.findByRole('region', { name: 'Malzeme' });
  expect(section('Malzeme').getByText(/^Okul · Yaklaşık 6 gün/)).toBeTruthy();
  expect(section('Malzeme').getByText(/28 Ocak.*31 Ocak/)).toBeTruthy();
  expect(section('Malzeme').getByText(/Tahmin yapılamıyor/)).toBeTruthy();
});

test('taşıma aynı kimlikle yinelenir, kalandan çoğu gönderilmez', async () => {
  const view = sample();
  view.records.find((r: { id: string }) => r.id === 'care-supply-set').editable = true;
  let tries = 0;
  serve(view, () => new Response(null, { status: tries++ ? 204 : 503 }));
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: /İnfüzyon seti.*10 adet/ }));
  fill(/Kaç adet\?/, '11');
  click('Taşı');
  expect(screen.getByRole('alert').textContent).toContain('1 ile 10');
  fill(/Kaç adet\?/, '3');
  click('Taşı');
  await waitFor(() => expect(screen.getByRole('alert').textContent).toContain('iki kez taşınmaz'));
  click('Taşı');
  expect(await screen.findByText('3 adet taşındı: Ev → Okul.')).toBeTruthy();
  expect(sent).toHaveLength(2);
  expect(sent[0].url).toBe('/api/v1/care/supplies/care-supply-set/move');
  expect(sent[1].body).toEqual(sent[0].body);
});

test('süresi geçen plan açıkça yazılır, kişilerin görevi görünür', async () => {
  const view = sample();
  view.card.status = 'expired';
  serve(view);
  render(<Care />);
  await screen.findByRole('region', { name: 'Acil durum ve okul kartı' });
  const card = section('Acil durum ve okul kartı');
  expect(card.getByText(/Süresi geçti; yeni planı isteyin/)).toBeTruthy();
  expect(card.getByText(/Örnek Baba \(Yedek\)/)).toBeTruthy();
  expect(card.queryByText(/ÇÖZGER/)).toBeNull();
});

test('seyahat maddesi kaydedilir, kaydedilemezse işaret geri alınır', async () => {
  const view = sample();
  view.records.find((r: { id: string }) => r.id === 'care-trip-1').editable = true;
  serve(view, () => new Response('', { status: 503 }));
  render(<Care />);
  const box = (await screen.findByRole('checkbox', { name: /İnfüzyon seti: 4 adet.*çantada 1/ })) as HTMLInputElement;
  fireEvent.click(box);
  expect((await screen.findByRole('alert')).textContent).toContain('doğrulanamadı');
  expect(box.checked).toBe(false);
  expect(sent[0].body).toMatchObject({ kind: 'trip', startsOn: '2027-01-23', done: ['letter', 'set'] });
});

test('seyahatin günü gelen adımı ve kaynaklı kuralları görünür', async () => {
  serve();
  render(<Care />);
  await screen.findByText(/Diyabet ekibinizle görüşün/);
  const trips = section('Seyahat hazırlığı');
  expect(trips.getByRole('checkbox', { name: /Günü geldi, 12 Aralık.*Diyabet ekibinizle/ })).toBeTruthy();
  const guide = within(trips.getByText('Saat farkı').closest('details')!);
  expect(guide.getByText(/doz veya bazal saati yazmaz/)).toBeTruthy();
  for (const link of guide.getAllByRole('link', { hidden: true })) expect(link.getAttribute('href')).toMatch(/^https:/);
  fireEvent.click(trips.getByRole('button', { name: 'Acil yardım: Avusturya' }));
  expect(screen.getByRole('link', { name: /Acil çağrı: 144/ })).toBeTruthy();
});

test('ülke değişince eski saat dilimi gönderilmez', async () => {
  const view = sample();
  view.records.find((r: { id: string }) => r.id === 'care-trip-1').editable = true;
  serve(view);
  render(<Care />);
  fireEvent.click(within(await screen.findByRole('region', { name: 'Kayak gezisi' })).getByRole('button', { name: 'Düzenle' }));
  await screen.findByRole('option', { name: 'Amerika Birleşik Devletleri' });
  fill(/Nereye/, 'US');
  fill(/Saati hangi yerle/, 'America/Chicago');
  fill(/Günde toplam/, '');
  click('Kaydet');
  await screen.findByText(/Seyahat kaydedildi/);
  expect(sent[0].body.plan).toEqual({ country: 'US', zone: 'America/Chicago', flight: true });
  fireEvent.click(within(await screen.findByRole('region', { name: 'Kayak gezisi' })).getByRole('button', { name: 'Düzenle' }));
  await screen.findByRole('option', { name: 'Avusturya' });
  fill(/Nereye/, '');
  click('Kaydet');
  await waitFor(() => expect(sent).toHaveLength(2));
  expect(sent[1].body.plan).toEqual({ flight: true, insulinPerDay: 20 });
});

test('not, seçilmedikçe özete eklenmez', async () => {
  serve();
  render(<Care />);
  fireEvent.click(await screen.findByRole('button', { name: 'Not ekle' }));
  fill(/Bugün beni zorlayan/, 'Uykusuz kaldık');
  click('Kaydet');
  await screen.findByText('Not kaydedildi.');
  expect(sent[0].body).toEqual({ kind: 'note', at: '2026-12-23T14:00:00+03:00', text: 'Uykusuz kaldık' });
});
