// contract/openapi.yaml ile aynı tipler: birden çok günlüklü sunucuda hesap, günlükler ve davetler.
import { send } from './api';
import { tr } from './i18n';
import type { LinkedWay } from './signInApi';

/** person: günlüğün kime ait olduğu. */
export interface DiaryChoice { id: string; person: string; role: string; owner: boolean }
/** login: kullanıcı adı; yoksa e-posta. password false ise hesap yalnız bağlı girişlerle açılır. */
export interface Account { login: string; name: string; mayCreate: boolean; operator: boolean; diaries: DiaryChoice[]; password?: boolean; signIns?: LinkedWay[] }
export interface InviteInfo { newFamily: boolean; owner?: boolean; person?: string; name?: string; validUntil: string }
export interface InviteCode { code: string; validUntil: string }
export interface FamilyInvite { id: string; note: string; validUntil: string }
export interface NewPerson { code: string; login: string; name: string; password: string; notice?: string }

const OFFLINE = () => tr('Sunucuya ulaşılamadı. Çalıştığını kontrol edip yeniden deneyin.');
const UNSURE = () => tr('Kaydedildiği doğrulanamadı. Yeniden deneyin.');
const json = async <T>(path: string, method: string, body: unknown, failure: string): Promise<T> => (await send(path, method, body, failure)).json();
const code = async (path: string, method: string, body: unknown) => (await json<{ recoveryCode: string }>(path, method, body, OFFLINE())).recoveryCode;

/** Üçü de yeni kurtarma kodunu verir; kod bir daha gösterilmez. */
export const signUp = (person: NewPerson) => code('people', 'POST', person);
export const recover = (login: string, recoveryCode: string, password: string) => code('people/recovery', 'POST', { login, recoveryCode, password });
export const changePassword = (oldPassword: string | undefined, password: string) => code('account/password', 'PUT', { oldPassword, password });

export const lookAtInvite = (invite: string) => json<InviteInfo>('people/invite', 'POST', { code: invite }, OFFLINE());
export const joinDiary = (invite: string) => json<DiaryChoice>('account/join', 'POST', { code: invite }, OFFLINE());

export const fetchAccount = () => json<Account>('account', 'GET', undefined, OFFLINE());
export const createDiary = (name: string) => json<DiaryChoice>('account/diaries', 'POST', { name }, tr('Kurulduğu doğrulanamadı. Yeniden denemeden önce günlük listesine bakın.'));
export const renameDiary = (id: string, name: string) => send(`account/diaries/${id}`, 'PUT', { name }, UNSURE());
export const deleteDiary = (id: string, password?: string) => send(`account/diaries/${id}/deletion`, 'POST', { password }, tr('Silindiği doğrulanamadı. Yeniden deneyin.'));
export const leaveDiary = (id: string) => send(`account/diaries/${id}/leave`, 'POST', undefined, tr('Ayrıldığınız doğrulanamadı. Yeniden deneyin.'));
export const deleteAccount = (password?: string) => send('account/deletion', 'POST', { password }, tr('Silindiği doğrulanamadı. Yeniden deneyin.'));

export const fetchFamilyInvites = () => json<FamilyInvite[]>('account/family-invites', 'GET', undefined, OFFLINE());
export const inviteFamily = (note: string) => json<InviteCode>('account/family-invites', 'POST', { note }, tr('Kod alınamadı. Yeniden deneyin.'));
export const cancelFamilyInvite = (id: string) => send(`account/family-invites/${id}`, 'DELETE', undefined, tr('İptal edildiği doğrulanamadı. Yeniden deneyin.'));
