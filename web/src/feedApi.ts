// contract/openapi.yaml ile aynı tipler; aile akışı ve öğün fotoğrafları. Metinler sunucudan hazır gelir.
import { send, SignedOut } from './api';
import { requestHeaders } from './diary';
import { tr } from './i18n';

export interface FeedItem {
  id: string;
  kind: 'glucose' | 'fingerstick' | 'meal' | 'insulin' | 'task' | 'attention' | 'message';
  at: string;
  title: string;
  detail?: string;
  note?: string;
  tone?: 'low' | 'high' | 'help' | 'check';
  by?: string;
  mine: boolean;
  arrivedAt?: string;
  entry?: string;
  photos?: string[];
  values?: number[];
  reply?: { id: string; day: string; title: string; at?: string };
  doseLike?: boolean;
  deletable?: boolean;
}
export interface FeedView {
  day: string;
  today: string;
  now: string;
  live?: { mgDl: number; at: string; stale: boolean };
  readers: string[];
  hidden?: ('glucose' | 'insulin' | 'meals' | 'tasks')[];
  items: FeedItem[];
}
export interface FeedChoice { messages: boolean; records: boolean; tasks: boolean }

export const MAX_MESSAGE = 1000;
export const MAX_PHOTOS = 3;

/** Yalnız yazarken uyarmak içindir; sunucu aynı kuralı gösterirken de uygular. Mesaj hiçbir zaman kayıt oluşturmaz. */
export const doseLike = (text: string) => /\d+(?:[.,]\d+)?\s*(?:ü|u|iu|ünite|unite|units?)(?![\p{L}\d])/iu.test(text);

export async function fetchFeed(day?: string, signal?: AbortSignal): Promise<FeedView> {
  const response = await fetch(`/api/v1/feed${day ? `?day=${day}` : ''}`, { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

export const writeMessage = (id: string, text: string, replyTo?: { id: string; day: string }) =>
  send(`feed/messages/${id}`, 'PUT', { text, replyTo }, tr('Gönderildiği doğrulanamadı. Yeniden Gönder\'e basın; mesaj iki kez yazılmaz.'), tr('Gönderilmedi: '));
export const deleteMessage = (id: string) => send(`feed/messages/${id}`, 'DELETE', undefined, tr('Silindiği doğrulanamadı. Yeniden deneyin.'), tr('Silinmedi: '));

const CHOICE_FAILED = () => tr('Bildirim seçimi alınamadı veya kaydedilemedi. Yeniden deneyin.');
export const fetchChoice = async (): Promise<FeedChoice> => (await send('feed/choice', 'GET', undefined, CHOICE_FAILED())).json();
export const saveChoice = (choice: FeedChoice) => send('feed/choice', 'PUT', choice, CHOICE_FAILED());

export const photoPath = (entry: string, photo: string) => `entries/${entry}/photos/${photo}`;
export const fetchPhotos = async (entry: string): Promise<string[]> =>
  (await send(`entries/${entry}/photos`, 'GET', undefined, tr('Öğünün fotoğrafları alınamadı.'))).json();
export const savePhoto = (entry: string, photo: string, jpeg: Blob) =>
  send(photoPath(entry, photo), 'PUT', jpeg, tr('Öğün kaydedildi ama fotoğrafın yüklendiği doğrulanamadı. Yeniden Kaydet\'e basın.'), tr('Öğün kaydedildi, fotoğraf yüklenemedi: '));
export const deletePhoto = (entry: string, photo: string) =>
  send(photoPath(entry, photo), 'DELETE', undefined, tr('Silindiği doğrulanamadı. Yeniden deneyin.'), tr('Silinmedi: '));
