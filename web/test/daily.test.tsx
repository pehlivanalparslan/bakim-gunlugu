// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { afterEach, expect, test, vi } from 'vitest';
import { MeContext } from '../src/me';
import { ReportView } from '../src/Report';

const expected = (name: string) => JSON.parse(readFileSync(`../contract/expected/${name}.json`, 'utf8'));
const sent: { url: string; body: any }[] = [];
function open(section: string, answers: Record<string, unknown> = {}) {
  sent.length = 0;
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (init?.method) { sent.push({ url, body: JSON.parse(String(init.body)) }); return new Response(null, { status: 204 }); }
    const all: Record<string, unknown> = { 'sleep-report': expected('sleep-report-7'), 'visit-summary': expected('visit-summary-14'), meals: expected('meals-7'), ...answers };
    const body = all[url.split('/')[3]];
    return body ? Response.json(body) : new Response(null, { status: 500 });
  });
  render(<ReportView personal={false} onSignedOut={() => {}} />);
  fireEvent.click(screen.getByRole('button', { name: section }));
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const fill = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

test('uyku raporu dönemleri tabloda, bilinmeyen günleri uyarıda gösterir', async () => {
  open('Uyku');
  expect(await screen.findByRole('row', { name: /Uykuda ortalama 119 mg\/dL.*%0 %100 %0/ })).toBeTruthy();
  expect(screen.getByText(/Uykusu bilinmeyen 6 gün/)).toBeTruthy();
});

test('gece yarısını aşan uyku bir önceki günden başlar, gelecekteki uyanma kaydedilmez', async () => {
  open('Uyku');
  fireEvent.click(await screen.findByRole('button', { name: 'Uyku kaydet' }));
  fill('Uyuduğunuz saat', '23:30');
  fill('Uyandığınız saat', '15:00');
  fireEvent.click(screen.getByRole('button', { name: 'Kaydet' }));
  expect(screen.getByRole('alert').textContent).toContain('gelecekte olamaz');
  fill('Uyandığınız saat', '07:00');
  fireEvent.click(screen.getByRole('button', { name: 'Kaydet' }));
  await waitFor(() => expect(sent).toHaveLength(1));
  expect(sent[0].body).toEqual({ kind: 'sleep', at: '2026-12-22T20:30:00.000Z', minutes: 450 });
});

test('randevu özeti seçilen soruları ve veri boşluklarını yazar', async () => {
  open('Randevu');
  expect(await screen.findByText('Yüzme günlerinde bazalı azaltalım mı?')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Veri boşlukları' })).toBeTruthy();
});

test('benzer öğünler çakışan olayla birlikte yazılır, ölçüm yetmezse sayı uydurulmaz', async () => {
  const meals = expected('meals-7');
  meals.similar.push({ name: 'Pizza', meals: 2, measured: 1, lows: 0, withEvents: 0, mealIds: [] });
  open('Öğünler', { meals });
  expect((await screen.findByRole('row', { name: /Tavuk, bulgur, salata/ })).textContent).toContain('1 öğün egzersiz veya hastalıkla aynı zamanda');
  expect(screen.getByRole('row', { name: /Pizza/ }).textContent).toContain('veri yetersiz');
});

test('günlük sahibi olmayan kişi uyku ve randevu bölümünü görmez', () => {
  vi.stubGlobal('fetch', async () => new Response(null, { status: 500 }));
  render(<MeContext value={{ id: 'x', name: 'Teyze', roleName: 'Ebeveyn', owner: false, permissions: ['glucose', 'insulin', 'meals', 'history'] }}><ReportView personal onSignedOut={() => {}} /></MeContext>);
  expect(screen.getByRole('button', { name: 'Öğünler' })).toBeTruthy();
  for (const name of ['Uyku', 'Randevu']) expect(screen.queryByRole('button', { name })).toBeNull();
});
