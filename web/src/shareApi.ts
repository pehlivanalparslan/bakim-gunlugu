// contract/openapi.yaml ile aynı tipler: kişiler, izinler ve bakım devri.
import { send } from './api';
import type { Permission } from './me';
import { tr } from './i18n';

export interface RoleInfo { code: string; name: string; days: number; maxDays: number; permissions: Permission[] }
export interface PermissionInfo { code: Permission; name: string; description: string; action: boolean; needs: Permission[] }
export interface MemberInput { name: string; role: string; permissions: Permission[]; until: string }
export interface Member extends MemberInput {
  id: string; roleName: string; invitedUntil?: string; editable: boolean;
  status: 'new' | 'invited' | 'active' | 'ending' | 'ended' | 'withdrawn';
}
export interface MembersView { now: string; ownerName: string; roles: RoleInfo[]; permissions: PermissionInfo[]; members: Member[] }
export interface Preview { text: string; lines: { shared: boolean; title: string; answer: string; text: string }[] }
export interface Line { at: string; person: string; text: string }
export interface Invite { code: string; validUntil: string }

const UNSURE = () => tr('Kaydedildiği doğrulanamadı. Yeniden deneyin.');
const LOAD = () => tr('Veri alınamadı. Yeniden deneyin.');
export const fetchMembers = async (): Promise<MembersView> => (await send('members', 'GET', undefined, LOAD())).json();
export const saveMember = (id: string, input: MemberInput) => send(`members/${id}`, 'PUT', input, UNSURE(), tr('Kaydedilmedi: '));
export const inviteMember = async (id: string): Promise<Invite> => (await send(`members/${id}/invite`, 'POST', undefined, tr('Kod alınamadı. Yeniden deneyin.'))).json();
export const withdrawMember = (id: string) => send(`members/${id}`, 'DELETE', undefined, tr('Bitirildiği doğrulanamadı, erişim sürüyor olabilir. Yeniden deneyin.'));
export const previewMember = async (input: MemberInput): Promise<Preview> => (await send('members/preview', 'POST', input, LOAD())).json();
export const fetchLog = async (): Promise<{ days: number; lines: Line[] }> => (await send('members/log', 'GET', undefined, LOAD())).json();
export const nameOwner = (name: string) => send('members/owner', 'PUT', { name }, UNSURE(), tr('Kaydedilmedi: '));

export type TaskAction = 'take' | 'release' | 'report' | 'cancel' | 'link' | 'unlink' | 'record';
export type TaskKind = 'insulin' | 'longInsulin' | 'glucose' | 'meal' | 'other';
export interface TaskInput { kind: TaskKind; title: string; note?: string; dueAt?: string; plannedUnits?: number; audience: string[] }
export interface Task {
  id: string; version: number; kind: TaskKind; title: string; note?: string; dueAt?: string; plannedUnits?: number; createdBy: string; createdAt: string;
  audience: string[]; status: 'waiting' | 'taken' | 'reported' | 'review' | 'confirmed' | 'recorded' | 'notDone' | 'cancelled'; statusText: string;
  late: boolean; closed: boolean;
  stages: { code: string; name: string; state: 'done' | 'waiting' | 'review' | 'off'; text: string }[];
  actions: TaskAction[];
  candidates: { eventId: string; at: string; units: number; source: string; device: boolean }[];
  history: Line[];
}
export interface TasksView { now: string; people: { id: string; name: string }[]; tasks: Task[] }
export interface ActionInput {
  action: TaskAction; version: number; note?: string; outcome?: 'done' | 'partial' | 'notDone'; givenAt?: string; units?: number; reason?: string;
  eventId?: string; replace?: boolean; separate?: boolean;
}

export const fetchTasks = async (): Promise<TasksView> => (await send('tasks', 'GET', undefined, LOAD())).json();
export const createTask = (id: string, input: TaskInput) => send(`tasks/${id}`, 'PUT', input, tr('Kaydedildiği doğrulanamadı. Yeniden Kaydet\'e basın; görev iki kez eklenmez.'), tr('Kaydedilmedi: '));
export const readTask = (id: string) => send(`tasks/${id}/read`, 'PUT', undefined, tr('Okundu bilgisi gönderilemedi.'));
/** `request` aynı işlemin yeniden denenmesinde değişmez; sunucu ikinci işlem oluşturmaz. */
export const actOnTask = (id: string, request: string, input: ActionInput) =>
  send(`tasks/${id}/actions/${request}`, 'PUT', input, tr('Yanıt alınamadı; işlem kaydedilmiş olabilir. Yeniden basın, ikinci işlem oluşmaz.'));
