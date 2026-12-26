// community-spring sunucusunun tipleri ve istekleri. Günlük sunucusuna istek atılmaz.
import { languageHeader, tr } from '../i18n';

export type Space = 'adult' | 'youth';
export interface Author { id: string; name: string; moderator: boolean }
export interface Me { id: string; name: string; space: Space; moderator: boolean; suspendedUntil?: string; suspendedReason?: string; consentNeeded: boolean }
export interface State { contact: string; youth: boolean; meetings: boolean; samples: { id: string; name: string; space: Space; moderator: boolean }[]; me?: Me }
/** author yoksa üye ayrılmıştır; title yoksa soru silinmiştir. */
export interface Post { id: string; space: Space; topic?: string; title?: string; body: string; at: string; author?: Author; mine: boolean; urgent: boolean; dose: boolean; answers: number }
export interface NewPost { topic?: string; title?: string; body: string; notUrgent?: boolean }
export interface Removed { id: string; text: string; reason: string; at: string; appealed: boolean }
export type Reason = 'danger' | 'child' | 'abuse' | 'privacy' | 'sale' | 'spam' | 'other';
export interface Item { postId?: string; memberId?: string; memberName?: string; space: Space; text?: string; state?: 'visible' | 'hidden' | 'removed' | 'deleted'; urgent: boolean; reports: { reason: Reason | 'urgent' | 'appeal'; note?: string; at: string }[] }
export interface Queue { onDuty: boolean; items: Item[]; log: { at: string; moderator: string; text: string; reason?: string }[] }
export interface Decision { postId?: string; memberId?: string; remove: boolean; suspendDays: number; reason?: string }
export interface Meeting { id: string; title: string; about: string; startsAt: string; state: 'planned' | 'open' }
export interface Ticket { url: string; token: string; silenced: string[] }

/** Sunucunun reddi. code yoksa yanıt alınamamıştır. */
export class Problem extends Error {
  constructor(message: string, readonly code?: string) { super(message); }
}

async function call(path: string, method = 'GET', body?: unknown): Promise<Response> {
  const token = /(?:^|; )TOPLULUK-XSRF=([^;]*)/.exec(document.cookie)?.[1];
  const response = await fetch(`/api/v1/${path}`, {
    method,
    headers: { ...languageHeader(), ...(token && { 'X-XSRF-TOKEN': decodeURIComponent(token) }), ...(body !== undefined && { 'Content-Type': 'application/json' }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  }).catch(() => undefined);
  if (response?.ok) return response;
  if (response?.status === 401) throw new Problem(tr('Oturum kapandı. Yeniden giriş yapın.'), 'signed-out');
  const problem = await response?.json().catch(() => undefined);
  if (problem?.code) throw new Problem(problem.detail, problem.code);
  throw new Problem(tr('Sunucuya ulaşılamadı. Yeniden deneyin; yazınız iki kez eklenmez.'));
}
const read = async <T>(path: string, method?: string, body?: unknown): Promise<T> => (await call(path, method, body)).json();

export const fetchState = () => read<State>('session');
export const signIn = (name: string, password: string) => call('session', 'POST', { name, password });
export const signInAs = (id: string) => call(`session/sample/${id}`, 'POST');
export const signOut = () => call('session', 'DELETE');
/** Kurtarma kodu yalnız bu yanıtlarda gelir. */
export const join = (input: { name: string; password: string; born: string; rules: boolean; healthConsent: boolean }) => read<{ recoveryCode: string }>('members', 'POST', input);
export const recover = (name: string, code: string, password: string) => read<{ recoveryCode: string }>('session/recovery', 'POST', { name, code, password });
export const consent = () => call('me/consent', 'PUT');
export const leave = (password: string) => call('me', 'DELETE', { password });
export const fetchMyData = () => read<unknown>('me/data');
export const fetchRemoved = () => read<Removed[]>('me/removed');
export const appeal = (id: string, note: string) => call(`posts/${id}/appeal`, 'PUT', { note });

export const fetchQuestions = (space: Space, topic: string, before = '') => read<Post[]>(`questions?${new URLSearchParams({ space, topic, before })}`);
export const fetchQuestion = (id: string) => read<{ question: Post; answers: Post[] }>(`questions/${id}`);
export const ask = (space: Space, id: string, post: NewPost) => call(`questions/${id}?space=${space}`, 'PUT', post);
export const answer = (question: string, id: string, post: NewPost) => call(`questions/${question}/answers/${id}`, 'PUT', post);
export const removePost = (id: string) => call(`posts/${id}`, 'DELETE');
export const fetchChat = (space: Space) => read<{ open: boolean; messages: Post[] }>(`chat?space=${space}`);
export const say = (space: Space, id: string, post: NewPost) => call(`chat/${id}?space=${space}`, 'PUT', post);

export const reportPost = (post: string, id: string, reason: Reason, note: string) => call(`posts/${post}/reports/${id}`, 'PUT', { reason, note });
export const reportMember = (member: string, id: string, reason: Reason, note: string) => call(`members/${member}/reports/${id}`, 'PUT', { reason, note });
export const fetchBlocks = () => read<Author[]>('blocks');
export const block = (id: string) => call(`blocks/${id}`, 'POST');
export const unblock = (id: string) => call(`blocks/${id}`, 'DELETE');

export const fetchQueue = () => read<Queue>('moderation');
export const decide = (decision: Decision) => call('moderation/decisions', 'POST', decision);
export const setDuty = (on: boolean) => call('moderation/duty', on ? 'PUT' : 'DELETE');

export const fetchMeetings = () => read<Meeting[]>('meetings');
export const planMeeting = (id: string, input: { title: string; about: string; startsAt: string }) => call(`meetings/${id}`, 'PUT', input);
export const openMeeting = (id: string) => call(`meetings/${id}/open`, 'POST');
export const endMeeting = (id: string) => call(`meetings/${id}/end`, 'POST');
export const joinMeeting = (id: string) => read<Ticket>(`meetings/${id}/join`, 'POST');
export const removeFromMeeting = (id: string, member: string) => call(`meetings/${id}/people/${member}`, 'DELETE');
