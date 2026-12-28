// contract/openapi.yaml ile aynı tipler: gece ve televizyon ekranı.
import { requestHeaders } from './diary';
import { tr } from './i18n';
import { send, SignedOut, type Target } from './api';

export type Trend = 'doubleUp' | 'up' | 'slightUp' | 'flat' | 'slightDown' | 'down' | 'doubleDown';
export interface ScreenView { now: string; readings: { at: string; mgDl: number }[]; trend?: Trend; target?: Target }
export interface PairedScreen { id: string; name: string; paired: boolean; until: string }
export interface ScreenCode { id: string; code: string; validUntil: string }

const LOAD = () => tr('Veri alınamadı. Yeniden deneyin.');
export const fetchScreens = async (): Promise<PairedScreen[]> => (await send('screens', 'GET', undefined, LOAD())).json();
export const addScreen = async (name: string): Promise<ScreenCode> => (await send('screens', 'POST', { name }, tr('Kod alınamadı. Yeniden deneyin.'))).json();
export const removeScreen = (id: string) => send(`screens/${id}`, 'DELETE', undefined, tr('Kaldırıldığı doğrulanamadı, ekran değeri göstermeyi sürdürebilir. Yeniden deneyin.'));
export const pairScreen = (code: string) => send('screen', 'POST', { code }, tr('Bağlanılamadı. Yeniden deneyin.'));
export const leaveScreen = () => send('screen', 'DELETE', undefined, tr('Ekran kapatılamadı. Yeniden deneyin.'));

/** Bağlantı kaldırıldıysa SignedOut, sunucuya ulaşılamadıysa başka bir hata verir. */
export async function fetchScreen(): Promise<ScreenView> {
  const response = await fetch('/api/v1/screen', { headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}
