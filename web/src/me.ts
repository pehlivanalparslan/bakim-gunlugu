import { createContext, useContext } from 'react';

export type Permission = 'glucose' | 'insulin' | 'meals' | 'history' | 'card' | 'care' | 'health' | 'tasks' | 'write' | 'dose' | 'settings' | 'feed' | 'sharing';
export interface Me { id: string; name: string; roleName: string; owner: boolean; permissions: Permission[]; until?: string }

export const MeContext = createContext<Me | undefined>(undefined);

export const may = (me: Me | undefined, ...needed: Permission[]) => !me || needed.every((p) => me.permissions.includes(p));

/** Not, soru, uyku, seyahat ve randevu özeti yalnız günlük sahibinindir. */
export const useOwner = () => useContext(MeContext)?.owner ?? true;

/** Yalnız görünüm içindir: yapılamayacak işin düğmesi gösterilmez. Yetkiyi sunucu denetler. */
export function useMay() {
  const me = useContext(MeContext);
  return (...needed: Permission[]) => may(me, ...needed);
}
