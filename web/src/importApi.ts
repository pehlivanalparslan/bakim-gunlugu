import { send } from './api';
import { tr } from './i18n';

export type DateOrder = 'dayFirst' | 'monthFirst';
/** dateChoices doluysa gün ve ayın sırasını kişi seçmelidir; başka hiçbir alan okunmamıştır. */
export interface ImportResult {
  source?: string;
  person?: string;
  from?: string;
  to?: string;
  dateChoices?: { order: DateOrder; from: string; to: string }[];
  /** found = added + known; known günlükte zaten vardır. */
  lines: { title: string; found: number; added: number; known: number }[];
  added: number;
  /** Sayı yerine "Low" veya "High" yazan ölçümler. */
  low: number;
  high: number;
  skipped: { text: string; count: number }[];
  possibleDuplicates?: number;
}
export interface Imported { source: string; readings: number; records: number; from: string; to: string }

const body = (file: Blob) => new Blob([file], { type: 'application/octet-stream' });
const query = (order?: DateOrder) => (order ? `?dateOrder=${order}` : '');

export const fetchImports = async (): Promise<Imported[]> => (await send('imports', 'GET', undefined, tr('Aktarılan dosyaların listesi alınamadı.'))).json();
/** Hiçbir şey saklamaz. */
export const previewImport = async (file: Blob, order?: DateOrder): Promise<ImportResult> =>
  (await send(`imports/preview${query(order)}`, 'POST', body(file), tr('Dosya okunamadı. Yeniden deneyin.'))).json();
export const saveImport = async (file: Blob, order?: DateOrder): Promise<ImportResult> =>
  (await send(`imports${query(order)}`, 'PUT', body(file), tr('Kaydedildiği doğrulanamadı. Yeniden basın; aynı kayıt iki kez eklenmez.'), tr('Kaydedilmedi: '))).json();
export const deleteImport = (source: string) =>
  send(`imports?source=${encodeURIComponent(source)}`, 'DELETE', undefined, tr('Silindiği doğrulanamadı. Yeniden deneyin.'), tr('Silinmedi: '));
