import { send, SignedOut } from './api';
import { requestHeaders } from './diary';
import { tr } from './i18n';

/** contract/openapi.yaml'daki LoopView. Metinler sunucudan istenen dilde gelir. */
export type LoopApp = 'loop' | 'trio';
export interface LoopStep {
  code: string; title: string; lines: string[]; links: { name: string; url: string }[];
  status: 'done' | 'next' | 'open' | 'running' | 'failed'; by?: 'github' | 'self'; message?: string;
}
export interface LoopView {
  warnings: string[]; accepted: boolean; note: string;
  apps: { code: LoopApp; name: string; about: string }[];
  devices: { title: string; items: { name: string; loop: string; trio: string; note: string }[] }[];
  app?: LoopApp; github?: string; done: string[]; steps: LoopStep[]; checkedAt?: string; builtOn?: string;
  build?: { builtOn: string; expiresOn: string; daysLeft: number; status: 'ok' | 'soon' | 'urgent' | 'expired'; by: 'github' | 'self' };
}
export interface LoopInput { accepted: boolean; app?: LoopApp; github?: string; done: string[]; builtOn?: string }

export async function fetchLoop(signal?: AbortSignal): Promise<LoopView> {
  const response = await fetch('/api/v1/loop-setup', { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

export const saveLoop = async (input: LoopInput): Promise<LoopView> =>
  (await send('loop-setup', 'PUT', input, tr('Kaydedildiği doğrulanamadı. Yeniden deneyin.'), tr('Kaydedilmedi: '))).json();
export const checkLoop = async (): Promise<LoopView> =>
  (await send('loop-setup/check', 'POST', undefined, tr('GitHub\'a ulaşılamadı veya şu an yanıt vermiyor. Biraz sonra yeniden deneyin.'))).json();
export const deleteLoop = () => send('loop-setup', 'DELETE', undefined, tr('Silindiği doğrulanamadı. Yeniden deneyin.'));

export const inputOf = ({ accepted, app, github, done, builtOn }: LoopView): LoopInput => ({ accepted, app, github, done, builtOn });
