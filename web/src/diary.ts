import { createContext, useContext } from 'react';
import { languageHeader } from './i18n';

/** Birden çok günlüklü sunucuda açık olan günlük; tek günlüklü sunucuda yoktur. */
let current: string | undefined;

export const openDiary = (id: string | undefined) => { current = id; };

/** Her istek hangi günlük için olduğunu kendisi söyler: iki sekmede iki çocuğun günlüğü açıkken kayıt ötekine gitmesin. */
export const requestHeaders = (): Record<string, string> => ({ ...languageHeader(), ...(current && { 'Diary-Id': current }) });

/** Belgeyi veya indirmeyi tarayıcı kendisi açar, başlık gönderemez; günlük adreste yazar. */
export const diaryUrl = (path: string, id = current) => `/api/v1/${path}${id ? `?diary=${encodeURIComponent(id)}` : ''}`;

const CHOSEN = 'gunluk';
/** Seçim sekmeye özgüdür: yeni sekmede birden çok günlük varsa hangisi olduğu yeniden sorulur. */
export const chosenDiary = () => { try { return sessionStorage.getItem(CHOSEN) ?? undefined; } catch { return undefined; } };
export const keepChoice = (id?: string) => { try { if (id) sessionStorage.setItem(CHOSEN, id); else sessionStorage.removeItem(CHOSEN); } catch { /* Saklanamazsa yenileyince yeniden sorulur. */ } };

/** Açık günlüğün kime ait olduğu. */
export const WhoseContext = createContext<string | undefined>(undefined);
export const useWhose = () => useContext(WhoseContext);
