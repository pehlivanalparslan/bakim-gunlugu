import { createContext, useContext } from 'react';

export type Permission = 'glucose' | 'insulin' | 'meals' | 'history' | 'card' | 'care' | 'health' | 'tasks' | 'write' | 'dose' | 'settings' | 'sharing';
export interface Me { id: string; name: string; roleName: string; owner: boolean; permissions: Permission[]; until?: string }

export const MeContext = createContext<Me | undefined>(undefined);

export const may = (me: Me | undefined, ...needed: Permission[]) => !me || needed.every((p) => me.permissions.includes(p));

/** Yalnız görünüm içindir: yapılamayacak işin düğmesi gösterilmez. Yetkiyi sunucu denetler. */
export function useMay() {
  const me = useContext(MeContext);
  return (...needed: Permission[]) => may(me, ...needed);
}
