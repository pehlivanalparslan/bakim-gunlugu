// contract/openapi.yaml ile aynı tipler; uzman randevuları. Bilgilendirme, bölüm ve süre adları sunucudan gelir.
import { send, SignedOut } from './api';
import { requestHeaders } from './diary';
import { tr } from './i18n';

export type Visit = 'online' | 'inPerson';
export interface Option { code: string; name: string }
export interface Professional {
  id: string; kind: string; kindName: string; name: string; specialty: string; about?: string; languages: string[]; visits: string[]; minutes: number;
  institution?: { name: string; address: string; phone: string }; slots?: string[];
}
export interface SharingInput { parts: string[]; days: number; keep: string; consent: boolean }
export interface SharingView { parts: string[]; names: string[]; days: number; keep: string; opensAt: string; until: string; open: boolean; ended: boolean; givenBy: string }
export interface Appointment {
  id: string; professional: Professional; visit: Visit; startsAt: string; endsAt: string; state: 'upcoming' | 'joinable' | 'past' | 'cancelled';
  joinFrom?: string; reason?: string; bookedBy: string; sharing?: SharingView;
}
export interface OpenView {
  enabled: true; sample: boolean; now: string; mayBook: boolean; needsPlan: boolean; emergency: string; notice: { version: string; lines: string[]; inPerson: string[] };
  kinds: Option[]; parts: (Option & { description: string; allowed: boolean })[]; days: number[]; keeps: Option[]; appointments: Appointment[];
}
export type AppointmentsView = OpenView | { enabled: false };
export interface Booking { professional: string; visit: Visit; startsAt: string; reason?: string; informed: boolean; notEmergency: boolean; version: string; sharing?: SharingInput }
export interface Shared { open: boolean; sections: { title: string; lines: string[] }[] }
export interface Call { sample: boolean; url?: string; ticket?: string; endsAt: string }

export async function fetchAppointments(signal?: AbortSignal): Promise<AppointmentsView> {
  const response = await fetch('/api/v1/appointments', { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  // Bu bölümü bilmeyen eski sunucu.
  if (response.status === 404) return { enabled: false };
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

const LOAD = () => tr('Yüklenemedi. Yeniden deneyin.');
export const fetchProfessionals = async (visit: Visit): Promise<Professional[]> => (await send(`appointments/professionals?type=${visit}`, 'GET', undefined, LOAD())).json();
/** Kimlik aynı kaldıkça yinelenen istek ikinci randevu oluşturmaz. */
export const book = (id: string, input: Booking) => send(`appointments/${id}`, 'PUT', input, tr('Randevunun alındığı doğrulanamadı. Yeniden basın; ikinci randevu oluşmaz.'), tr('Randevu alınmadı: '));
export const cancelAppointment = (id: string) => send(`appointments/${id}`, 'DELETE', undefined, tr('İptal edildiği doğrulanamadı. Yeniden deneyin.'), tr('İptal edilmedi: '));
export const share = (id: string, input: SharingInput) => send(`appointments/${id}/sharing`, 'PUT', input, tr('Paylaşımın değiştiği doğrulanamadı. Yeniden deneyin.'), tr('Paylaşım değişmedi: '));
export const stopSharing = (id: string) => send(`appointments/${id}/sharing`, 'DELETE', undefined, tr('Paylaşımın durduğu doğrulanamadı, uzman kayıtları görüyor olabilir. Yeniden deneyin.'));
export const fetchShared = async (id: string): Promise<Shared> => (await send(`appointments/${id}/shared`, 'GET', undefined, LOAD())).json();
export const previewSharing = async (input: SharingInput): Promise<Shared> => (await send('appointments/preview', 'POST', input, LOAD())).json();
export const joinCall = async (id: string): Promise<Call> => (await send(`appointments/${id}/join`, 'POST', undefined, tr('Görüşmeye katılınamadı. Yeniden deneyin.'))).json();
