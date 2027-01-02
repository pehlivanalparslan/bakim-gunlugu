// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { AppointmentsPanel } from '../src/Appointments';
import type { Appointment, OpenView } from '../src/appointmentsApi';

const doctor = { id: 'ornek-doktor-a', kind: 'doctor', kindName: 'Doktor', name: 'Örnek Doktor A', specialty: 'Çocuk endokrinolojisi', minutes: 30, languages: ['tr'], visits: ['online'] };
const nurse = { ...doctor, id: 'ornek-hemsire-a', kind: 'nurse', kindName: 'Hemşire', name: 'Örnek Hemşire A', specialty: 'Diyabet eğitimi' };
const appointment = (more: Partial<Appointment> = {}): Appointment => ({
  id: 'r1', professional: doctor, visit: 'online', startsAt: '2026-12-30T14:00:00+03:00', endsAt: '2026-12-30T14:30:00+03:00', state: 'upcoming', joinFrom: '2026-12-30T13:50:00+03:00', bookedBy: 'Deniz', ...more,
});
const view = (more: Partial<OpenView> = {}): OpenView => ({
  enabled: true, sample: true, now: '2026-12-28T10:00:00+03:00', mayBook: true, needsPlan: false, emergency: 'Bu bölüm acil durumlar için değildir.', notice: { version: 'v1', lines: ['Yüz yüze muayenenin yerini tutmaz.'], inPerson: ['Muayene kurumda yapılır.'] },
  kinds: [{ code: 'doctor', name: 'Doktor' }, { code: 'nurse', name: 'Hemşire' }], days: [7, 14], keeps: [{ code: 'visit', name: 'Görüşme bitince kapansın' }, { code: 'week', name: '7 gün' }],
  parts: [{ code: 'summary', name: 'Randevu özeti', description: 'Özet', allowed: true }, { code: 'health', name: 'Tahliller', description: 'Tahlil', allowed: false }], appointments: [], ...more,
});

const hospital = { ...doctor, id: 'ornek-doktor-c', name: 'Örnek Doktor C', visits: ['inPerson'], institution: { name: 'Örnek Özel Hastane', address: 'Uydurma adres', phone: '0000 000 00 00' } };

const sent: { url: string; method: string; body?: any }[] = [];
function serve(first: unknown, answer: (url: string, method: string) => Response | undefined = () => undefined) {
  sent.length = 0;
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    const method = init?.method ?? 'GET';
    sent.push({ url, method, body: init?.body ? JSON.parse(String(init.body)) : undefined });
    const special = answer(url, method);
    if (special) return special;
    if (url === '/api/v1/appointments') return Response.json(first);
    if (url.endsWith('type=inPerson')) return Response.json([{ ...hospital, slots: ['2026-12-31T10:00:00+03:00'] }]);
    if (url.includes('/professionals')) return Response.json([{ ...doctor, about: 'Uydurma profil.', slots: ['2026-12-30T14:00:00+03:00', '2026-12-31T09:00:00+03:00'] }, { ...nurse, slots: [] }]);
    if (url.endsWith('/preview')) return Response.json({ open: false, sections: [{ title: 'Özet', lines: ['Aralıkta %70'] }] });
    return new Response(null, { status: 204 });
  });
}
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const draw = () => render(<AppointmentsPanel loads={0} onOpen={() => {}} onSignedOut={() => {}} />);
const click = (name: RegExp | string) => fireEvent.click(screen.getByRole('button', { name }));
const writes = () => sent.filter((s) => s.method !== 'GET');

test('kapalıyken, eski sunucuda ve yanıt gelmeyince hiçbir şey görünmez', async () => {
  for (const response of [() => Response.json({ enabled: false }), () => new Response(null, { status: 404 }), () => new Response(null, { status: 500 })]) {
    serve({}, response);
    const { container, unmount } = draw();
    await waitFor(() => expect(sent.length).toBe(1));
    await new Promise((r) => setTimeout(r));
    expect(container.textContent).toBe('');
    unmount();
  }
});

test('randevu: uzman, saat, 112 ve onaylar; hiçbir kayıt kendiliğinden seçili gelmez', async () => {
  serve(view());
  draw();
  fireEvent.click(await screen.findByRole('button', { name: 'Randevu al' }));
  const sheet = within(screen.getByRole('dialog'));
  expect(sheet.getByText(/uzmanlar ve saatler uydurmadır/)).toBeTruthy();
  expect(sheet.getByRole('link', { name: "112'yi ara" }).getAttribute('href')).toBe('tel:112');
  await sheet.findByRole('button', { name: /Örnek Doktor A/ });
  click('Hemşire');
  expect(sheet.queryByRole('button', { name: /Örnek Doktor A/ })).toBeNull();
  expect(sheet.getByText('Boş saat yok')).toBeTruthy();
  click('Hepsi');
  click(/Örnek Doktor A/);
  expect(sheet.queryByRole('button', { name: '09:00' })).toBeNull();
  click(/31 Aralık/);
  click('09:00');
  expect(sheet.getByText('Acil durumda önce 112.')).toBeTruthy();
  expect(sheet.getAllByRole('checkbox').every((c) => !(c as HTMLInputElement).checked)).toBe(true);
  expect((sheet.getByRole('checkbox', { name: /Tahliller/ }) as HTMLInputElement).disabled).toBe(true);
  fireEvent.click(sheet.getByLabelText('Durum acil değil'));
  fireEvent.click(sheet.getByLabelText(/Bilgilendirmeyi okudum/));
  click('Randevuyu al');
  await screen.findByText(/Randevu alındı: Örnek Doktor A, 31 Aralık 09:00/);
  expect(writes()).toHaveLength(1);
  expect(writes()[0].body).toEqual({ professional: 'ornek-doktor-a', visit: 'online', startsAt: '2026-12-31T09:00:00+03:00', informed: true, notEmergency: true, version: 'v1' });
});

test('kayıt paylaşmak ayrı açık rıza ister; seçim değişince rıza düşer', async () => {
  serve(view({ appointments: [appointment()] }));
  draw();
  fireEvent.click(await screen.findByRole('button', { name: /Örnek Doktor A/ }));
  click('Kayıt paylaş');
  fireEvent.click(screen.getByRole('checkbox', { name: /Randevu özeti/ }));
  click('Paylaşımı kaydet');
  expect(screen.getByRole('alert').textContent).toMatch(/onaylayın/);
  expect(writes()).toHaveLength(0);
  click('Uzmanın göreceğine bak');
  expect(await screen.findByText('Aralıkta %70')).toBeTruthy();
  const consent = () => screen.getByRole('checkbox', { name: /açık rıza veriyorum/ }) as HTMLInputElement;
  fireEvent.click(consent());
  fireEvent.change(screen.getByLabelText('Ne zaman kapansın?'), { target: { value: 'week' } });
  expect(consent().checked).toBe(false);
  expect(screen.queryByText('Aralıkta %70')).toBeNull();
  fireEvent.click(consent());
  click('Paylaşımı kaydet');
  await screen.findByText('Paylaşım kaydedildi.');
  expect(writes().at(-1)).toEqual({ url: '/api/v1/appointments/r1/sharing', method: 'PUT', body: { parts: ['summary'], days: 7, keep: 'week', consent: true } });
});

test('paylaşım durdurulur; durduğu doğrulanamazsa açıkça söylenir', async () => {
  const sharing = { parts: ['summary'], names: ['Randevu özeti'], days: 7, keep: 'week', opensAt: '2026-12-29T14:00:00+03:00', until: '2027-01-06T14:30:00+03:00', open: true, ended: false, givenBy: 'Deniz' };
  let fail = true;
  serve(view({ appointments: [appointment({ sharing })] }), (_, method) => (method === 'DELETE' && fail ? new Response(null, { status: 502 }) : undefined));
  draw();
  fireEvent.click(await screen.findByRole('button', { name: /Örnek Doktor A/ }));
  expect(screen.getByText(/Uzman şu anda görebilir, 6 Ocak 14:30/)).toBeTruthy();
  click('Paylaşımı durdur');
  expect((await screen.findByRole('alert')).textContent).toMatch(/görüyor olabilir/);
  fail = false;
  click('Paylaşımı durdur');
  expect(await screen.findByText('Paylaşım durdu.')).toBeTruthy();
});

test('katılmadan önce acil değil denir; örnek görüşme karşıda kimse olmadığını söyler', async () => {
  serve(view({ appointments: [appointment({ state: 'joinable' })] }), (url) => (url.endsWith('/join') ? Response.json({ sample: true, endsAt: '2099-12-30T14:30:00+03:00' }) : undefined));
  draw();
  fireEvent.click(await screen.findByRole('button', { name: /Örnek Doktor A.*Katılabilirsiniz/ }));
  click('Görüşmeye katıl');
  expect(writes()).toHaveLength(0);
  click('Acil değil, katıl');
  expect(await screen.findByText('Örnek görüşme: karşıda kimse yok, bağlantı kurulmadı.')).toBeTruthy();
  click('Görüşmeden ayrıl');
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
});

test('iptal onayla olur; başlamış randevu iptal edilemez; izni olmayan yalnız görür', async () => {
  serve(view({ appointments: [appointment()] }));
  draw();
  fireEvent.click(await screen.findByRole('button', { name: /Örnek Doktor A/ }));
  click('Randevuyu iptal et');
  click('Evet, iptal et');
  await screen.findByText('Randevu iptal edildi.');
  expect(writes()[0]).toMatchObject({ url: '/api/v1/appointments/r1', method: 'DELETE' });
  cleanup();
  serve(view({ now: '2026-12-30T14:05:00+03:00', appointments: [appointment({ state: 'joinable' })] }));
  draw();
  fireEvent.click(await screen.findByRole('button', { name: /Örnek Doktor A/ }));
  expect(screen.queryByRole('button', { name: 'Randevuyu iptal et' })).toBeNull();
  cleanup();
  serve(view({ mayBook: false, appointments: [appointment()] }));
  draw();
  fireEvent.click(await screen.findByRole('button', { name: /Örnek Doktor A/ }));
  for (const name of ['Randevu al', 'Kayıt paylaş', 'Randevuyu iptal et']) expect(screen.queryByRole('button', { name })).toBeNull();
});

test('yüz yüze: kurum, adres ve kendi bilgilendirmesi; devlet hastanesi için MHRS', async () => {
  serve(view());
  draw();
  fireEvent.click(await screen.findByRole('button', { name: 'Randevu al' }));
  const sheet = within(screen.getByRole('dialog'));
  await sheet.findByRole('button', { name: /Örnek Doktor A/ });
  click('Yüz yüze');
  fireEvent.click(await sheet.findByRole('button', { name: /Örnek Doktor C.*Örnek Özel Hastane/ }));
  expect(sheet.queryByRole('button', { name: /Örnek Doktor A/ })).toBeNull();
  expect(sheet.getByText('Yüz yüze, 30 dakika')).toBeTruthy();
  expect(sheet.getByText('Uydurma adres')).toBeTruthy();
  // Örnek numara aranabilir görünmez.
  expect(sheet.getByText('0000 000 00 00').closest('a')).toBeNull();
  click('Başka uzman seç');
  expect(sheet.getByRole('link', { name: "MHRS'yi aç" }).getAttribute('href')).toBe('https://www.mhrs.gov.tr/');
  click(/Örnek Doktor C/);
  click('10:00');
  expect(sheet.getByText('Örnek Özel Hastane, Uydurma adres')).toBeTruthy();
  expect(sheet.getByText('Muayene kurumda yapılır.')).toBeTruthy();
  expect(sheet.queryByText('Yüz yüze muayenenin yerini tutmaz.')).toBeNull();
  fireEvent.click(sheet.getByLabelText('Durum acil değil'));
  fireEvent.click(sheet.getByLabelText('Bilgilendirmeyi okudum'));
  click('Randevuyu al');
  await screen.findByText(/Randevu alındı: Örnek Doktor C/);
  expect(writes()[0].body).toMatchObject({ professional: 'ornek-doktor-c', visit: 'inPerson', startsAt: '2026-12-31T10:00:00+03:00' });
});

test('paket yetmezse yalnız görüntülü randevu kapanır; yüz yüze alınır, eskisi durur', async () => {
  serve(view({ needsPlan: true, appointments: [appointment()] }));
  draw();
  expect(await screen.findByText(/bireysel ve aile paketindedir/)).toBeTruthy();
  expect(screen.getByRole('button', { name: /Örnek Doktor A/ })).toBeTruthy();
  click('Randevu al');
  const sheet = within(screen.getByRole('dialog'));
  await sheet.findByRole('button', { name: /Örnek Doktor C/ });
  click('Görüntülü görüşme');
  expect(sheet.getByText(/bireysel ve aile paketindedir/)).toBeTruthy();
  expect(sheet.queryByRole('button', { name: /Örnek Doktor/ })).toBeNull();
  expect(sent.some((s) => s.url.endsWith('type=online'))).toBe(false);
});
