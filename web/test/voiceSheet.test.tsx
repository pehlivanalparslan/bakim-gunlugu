// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../src/App';
import type { Permission } from '../src/me';
import { setLanguage } from '../src/i18n';
import { setPrefs } from '../src/prefs';
import { spokenTime } from '../src/voiceText';

const expected = (name: string) => JSON.parse(readFileSync(resolve(__dirname, `../../contract/expected/${name}.json`), 'utf8'));
const sent: { url: string; body: any }[] = [];
const said: string[] = [];

/** Cihazda tanıyan tarayıcının taklidi. */
class Recognition {
  static state = 'available';
  static last: Recognition;
  static available = async () => Recognition.state;
  static install = async () => { Recognition.state = 'available'; return true; };
  processLocally = false;
  lang = '';
  onresult?: (e: unknown) => void;
  onend?: () => void;
  onerror?: (e: unknown) => void;
  start() { Recognition.last = this; }
  stop() { this.onend?.(); }
  abort() {}
  hear(text: string) {
    this.onresult?.({ results: [Object.assign([{ transcript: text }], { isFinal: true })] });
    this.onend?.();
  }
}
Object.defineProperty(Recognition.prototype, 'processLocally', { value: false, writable: true });

beforeEach(() => {
  sent.length = said.length = 0;
  Recognition.state = 'available';
  vi.stubGlobal('SpeechRecognition', Recognition);
  vi.stubGlobal('SpeechSynthesisUtterance', class { constructor(public text: string) {} });
  vi.stubGlobal('speechSynthesis', {
    getVoices: () => [{ lang: 'tr-TR', localService: false, name: 'uzak' }, { lang: 'tr-TR', localService: true, name: 'yerel' }],
    speak: (u: { text: string; voice: { name: string } }) => said.push(`${u.voice.name}: ${u.text}`), cancel: () => {}, addEventListener: () => {}, removeEventListener: () => {},
  });
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); setPrefs({ text: 100, contrast: false, big: false, speak: false }); localStorage.clear(); });

async function open(permissions?: Permission[]) {
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (init?.method && !url.endsWith('/now')) { sent.push({ url, body: JSON.parse(String(init.body)) }); return new Response(null, { status: 204 }); }
    const name = url.split('/')[3];
    if (name === 'session') {
      const me = permissions && { id: 'x', name: 'Teyze', roleName: 'Refakatçi', owner: false, permissions, until: '2026-12-24T14:00:00+03:00' };
      return Response.json({ personal: false, accountExists: false, signedIn: true, me });
    }
    if (name === 'days') return Response.json(expected(url.endsWith('today') ? 'day-2026-12-23' : `day-${url.split('/')[4]}`));
    return existing(name);
  });
  render(<App />);
  await screen.findByText(/Örnek saat/);
}
const existing = (name: string) => { try { return Response.json(expected(name)); } catch { return new Response(null, { status: 500 }); } };
const press = (name: string) => fireEvent.click(screen.getByRole('button', { name }));
async function speakCommand(text: string) {
  press('Sesli komut');
  await screen.findByText('Dinleniyor…');
  expect(Recognition.last.processLocally).toBe(true);
  expect(Recognition.last.lang).toBe('tr-TR');
  Recognition.last.hear(text);
}
const value = (label: RegExp) => (screen.getByLabelText(label) as HTMLInputElement).value;

test('söylenen doz formu doldurur, Kaydet\'e basılmadan gönderilmez', async () => {
  await open();
  await speakCommand('20 dakika önce dört buçuk ünite yaptım');
  await screen.findByText(/Anlaşılan: Hızlı etkili insülin, 4,5 ünite, saat 13:40\. Türü söylenmedi, hızlı etkili seçildi\. Uzun etkiliyse değiştirin\. Henüz kaydedilmedi/);
  expect(screen.getByText('Söylenen: "20 dakika önce dört buçuk ünite yaptım"')).toBeTruthy();
  expect(value(/Verilen doz/)).toBe('4,5');
  expect(value(/^Saat/)).toBe('13:40');
  expect(sent).toEqual([]);
  press('Kaydet');
  await waitFor(() => expect(sent).toHaveLength(1));
  expect(sent[0].body).toEqual({ type: 'insulin', effectiveAt: '2026-12-23T13:40:00+03:00', units: 4.5 });
});

test('emin olunmayan miktar ve saat boş kalır', async () => {
  await open();
  await speakCommand('dün 4 değil 5 ünite yaptım');
  await screen.findByText(/Miktardan emin olunamadı.*Saat anlaşılamadı/);
  expect(value(/Verilen doz/)).toBe('');
  expect(value(/^Saat/)).toBe('');
});

test('elle düzeltilince eski okuma ekranda kalmaz', async () => {
  await open();
  await speakCommand('şekerim 112');
  await screen.findByText(/Anlaşılan: Parmak ucu şekeri, 112 mg\/dL/);
  fireEvent.change(screen.getByLabelText(/Parmak ucu şekeri/), { target: { value: '121' } });
  expect(screen.queryByText(/Anlaşılan/)).toBeNull();
});

test('açık form da sesle doldurulur; başka komut formu değiştirmez', async () => {
  await open();
  press('Kayıt ekle');
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'İnsülin' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Sesle doldur' }));
  Recognition.last.hear('3 ünite yaptım');
  await waitFor(() => expect(value(/Verilen doz/)).toBe('3'));
  fireEvent.click(await screen.findByRole('button', { name: 'Sesle doldur' }));
  Recognition.last.hear('raporu aç');
  await screen.findByText(/kayıt olarak anlaşılamadı/);
  expect(value(/Verilen doz/)).toBe('3');
});

test('açık formda seçili insülin türü söylenen doza geçmez', async () => {
  await open();
  press('Kayıt ekle');
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'İnsülin' }));
  press('Uzun etkili');
  fireEvent.click(await screen.findByRole('button', { name: 'Sesle doldur' }));
  Recognition.last.hear('3 ünite yaptım');
  await screen.findByText(/Türü söylenmedi, hızlı etkili seçildi/);
  expect(screen.getByRole('button', { name: 'Hızlı etkili' }).getAttribute('aria-pressed')).toBe('true');
  fireEvent.click(await screen.findByRole('button', { name: 'Sesle doldur' }));
  Recognition.last.hear('Lantus 14 ünite yaptım');
  await screen.findByText(/Anlaşılan: Uzun etkili insülin, 14 ünite/);
  press('Kaydet');
  await waitFor(() => expect(sent).toHaveLength(1));
  expect(sent[0].body).toMatchObject({ type: 'insulin', units: 14, delivery: 'longActing' });
});

test('soru günlükten yanıtlanır ve yalnız cihazdaki sesle, istenirse okunur', async () => {
  await open();
  await speakCommand('şekerim kaç');
  await screen.findByText(/^Son şeker \d+ mg\/dL, .*dakika önce\.$/);
  expect(said).toEqual([]);
  setPrefs({ speak: true });
  fireEvent.click(await screen.findByRole('button', { name: 'Konuş' }));
  Recognition.last.hear('bugün kaç gram karbonhidrat yedim');
  await screen.findByText(/Yazılan karbonhidrat 105 gram\. 1 öğünün miktarı yazılmadı\./);
  expect(said).toHaveLength(1);
  expect(said[0]).toMatch(/^yerel: Bugün/);
});

test('ekranlar ve günler sesle açılır', async () => {
  await open();
  await speakCommand('dünü göster');
  await screen.findByText(/22 Aralık 2026/);
  await speakCommand('egzersiz ekle');
  await screen.findByRole('heading', { name: /[Ee]gzersiz/ });
  await screen.findByText(/23 Aralık 2026/);
  fireEvent.click(screen.getByRole('button', { name: 'Kapat' }));
  await speakCommand('raporu aç');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Rapor' }).getAttribute('aria-current')).toBe('page'));
  await speakCommand('ayarları aç');
  await screen.findByRole('heading', { name: 'Ayarlar' });
});

test('paylaşılmayan bölüm ve izinsiz kayıt açılmaz', async () => {
  await open(['glucose']);
  await speakCommand('4 ünite yaptım');
  await screen.findByText('Bu kayıt türünü ekleme izniniz yok.');
  fireEvent.click(await screen.findByRole('button', { name: 'Konuş' }));
  Recognition.last.hear('raporu aç');
  await screen.findByText('Bu bölüm sizinle paylaşılmadı.');
});

test('cihazda tanıma yoksa mikrofon açılmaz, komut yazılır', async () => {
  class Remote { start() { throw new Error('ses dışarı gönderilirdi'); } }
  vi.stubGlobal('SpeechRecognition', Remote);
  await open();
  press('Sesli komut');
  await screen.findByText(/mikrofon kapalı/);
  expect(screen.queryByRole('button', { name: 'Konuş' })).toBeNull();
  fireEvent.change(screen.getByLabelText(/yazılan komut/), { target: { value: '45 gram karbonhidrat makarna yedim' } });
  press('Uygula');
  await screen.findByText(/Öğün, Makarna, 45 gram karbonhidrat/);
});

test('ses paketi yalnız istenince indirilir', async () => {
  Recognition.state = 'downloadable';
  await open();
  press('Sesli komut');
  fireEvent.click(await screen.findByRole('button', { name: 'Ses paketini indir' }));
  await screen.findByText('Dinleniyor…');
});

test('İngilizce seçiliyken komut İngilizce dinlenir ve anlaşılır', async () => {
  await act(() => setLanguage('en'));
  try {
    vi.stubGlobal('fetch', async (url: string) => (url.includes('/session') ? Response.json({ personal: false, accountExists: false, signedIn: true })
      : url.includes('/days/') ? Response.json(expected('day-2026-12-23')) : existing(url.split('/')[3])));
    render(<App />);
    fireEvent.click(await screen.findByRole('button', { name: 'Voice command' }));
    await screen.findByText('Listening…');
    expect(Recognition.last.lang).toBe('en-US');
    Recognition.last.hear('I took 14 units of Lantus 20 minutes ago');
    await screen.findByText(/Long-acting insulin, 14 units, .*Not saved yet/);
  } finally {
    await act(() => setLanguage('tr'));
  }
});

test('gelecek saat yazılmaz, gece yarısını aşan süre önceki güne düşer', () => {
  const now = '2026-12-23T00:10:00+03:00';
  expect(spokenTime({ kind: 'entry', type: 'insulin', time: '14:30' }, now)).toEqual({ date: '2026-12-23', time: '' });
  expect(spokenTime({ kind: 'entry', type: 'insulin', minutesAgo: 30 }, now)).toEqual({ date: '2026-12-22', time: '23:40' });
});

test('erişilebilirlik ayarları uygulanır ve hatırlanır', async () => {
  await open();
  press('Ayarlar');
  fireEvent.click(screen.getByLabelText('Daha büyük'));
  fireEvent.click(screen.getByRole('switch', { name: /Yüksek karşıtlık/ }));
  fireEvent.click(screen.getByRole('switch', { name: /Büyük düğmeler/ }));
  const root = document.documentElement;
  expect(root.style.fontSize).toBe('150%');
  expect(root.hasAttribute('data-contrast') && root.hasAttribute('data-big')).toBe(true);
  expect(JSON.parse(localStorage.getItem('erisilebilirlik')!)).toEqual({ text: 150, contrast: true, big: true, speak: false, forecast: true });
});
