// contract/openapi.yaml ile aynı tipler; belge ve sağlık verisi istekleri. Tür adları ve birimler sunucudan gelir.
import { send, SignedOut } from './api';
import { formatNumber } from './format';
import { requestHeaders } from './diary';
import { tr } from './i18n';

export interface DocumentInput { type: string; title?: string; issued?: string; validUntil?: string; institution?: string; notes?: string; noticeDays?: number }
export interface StoredFile { id: string; type: 'image/jpeg' | 'application/pdf'; bytes: number }
export interface HealthDocument extends DocumentInput {
  id: string; title: string; files: StoredFile[]; status: 'ok' | 'soon' | 'expired' | 'undated' | 'replaced'; daysLeft?: number; editable?: boolean;
}
export interface MeasureInput { type: string; day: string; value: number; value2?: number; name?: string; unit?: string; low?: number; high?: number }
export interface Measure extends MeasureInput { id: string; source?: string; editable?: boolean }
export interface Series { type: string; name: string; unit: string; group: Group; average7?: number; range?: 'below' | 'inside' | 'above'; values: Measure[] }
export type Group = 'growth' | 'vital' | 'lab' | 'daily';
export interface HealthView {
  today: string;
  documentTypes: { code: string; name: string; noticeDays?: number; hint?: string }[];
  measureTypes: { code: string; name: string; unit: string; group: Group; decimals: number; min: number; max: number }[];
  documents: HealthDocument[];
  series: Series[];
  sources: string[];
}

export const GROUPS = (): Record<Group, string> => ({ growth: tr('Büyüme'), vital: tr('Tansiyon ve nabız'), lab: tr('Tahliller'), daily: tr('Günlük yaşam') });
/** Belge bitmeden kaç gün önce hatırlatılacağı. */
export const NOTICE_DAYS = [7, 14, 30, 60, 90, 120, 180];
export const MAX_FILES = 10;
export const MAX_FILE_BYTES = 15_000_000;

export async function fetchHealth(signal?: AbortSignal): Promise<HealthView> {
  const response = await fetch('/api/v1/health', { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

export const amount = (m: Measure, unit: string) => {
  const value = `${formatNumber(m.value)}${m.value2 === undefined ? '' : `/${formatNumber(m.value2)}`}`;
  return unit === '%' ? tr('%{0}', value) : `${value} ${unit}`;
};

const UNSURE = () => tr('Kaydedildiği doğrulanamadı. Yeniden Kaydet\'e basın; kayıt iki kez eklenmez.');
const NOT_DELETED = () => tr('Silindiği doğrulanamadı. Yeniden deneyin.');
export const filePath = (document: string, file: string) => `health/documents/${document}/files/${file}`;
export const saveDocument = (id: string, input: DocumentInput) => send(`health/documents/${id}`, 'PUT', input, UNSURE(), tr('Kaydedilmedi: '));
export const deleteDocument = (id: string) => send(`health/documents/${id}`, 'DELETE', undefined, NOT_DELETED(), tr('Silinmedi: '));
export const saveFile = (document: string, id: string, file: Blob) =>
  send(filePath(document, id), 'PUT', file, tr('Belge kaydedildi ama dosyanın yüklendiği doğrulanamadı. Yeniden Kaydet\'e basın.'), tr('Belge kaydedildi, dosya yüklenemedi: '));
export const deleteFile = (document: string, id: string) => send(filePath(document, id), 'DELETE', undefined, NOT_DELETED(), tr('Silinmedi: '));
export const saveMeasure = (id: string, input: MeasureInput) => send(`health/measures/${id}`, 'PUT', input, UNSURE(), tr('Kaydedilmedi: '));
export const deleteMeasure = (id: string) => send(`health/measures/${id}`, 'DELETE', undefined, NOT_DELETED(), tr('Silinmedi: '));
export const deleteSource = (source: string) => send(`health/imports?source=${encodeURIComponent(source)}`, 'DELETE', undefined, NOT_DELETED(), tr('Silinmedi: '));
