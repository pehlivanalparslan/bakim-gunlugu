import { useEffect, useRef } from 'react';
import { signOut } from './api';

const REFRESH_MS = 60_000;
const IDLE_MS = 30 * 60_000;

/**
 * Gerçek saatte açık kalan ekran eski değeri yeni gibi göstermemelidir. Açık pencere varken yenileme yapılmaz.
 * Yenileme oturumu açık tuttuğu için uzun süre dokunulmayan ekranda çıkış yapılır.
 */
export function useAutoRefresh(enabled: boolean, busy: boolean, load: () => void, onSignedOut: () => void) {
  const latest = useRef({ busy, load, onSignedOut });
  latest.current = { busy, load, onSignedOut };

  useEffect(() => {
    if (!enabled) return;
    let lastActivity = Date.now();
    const active = () => { lastActivity = Date.now(); };
    const refresh = () => {
      if (document.visibilityState === 'hidden') return;
      if (Date.now() - lastActivity > IDLE_MS) signOut().catch(() => {}).then(() => latest.current.onSignedOut());
      else if (!latest.current.busy) latest.current.load();
    };
    const timer = setInterval(refresh, REFRESH_MS);
    document.addEventListener('visibilitychange', refresh);
    document.addEventListener('pointerdown', active);
    document.addEventListener('keydown', active);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', refresh);
      document.removeEventListener('pointerdown', active);
      document.removeEventListener('keydown', active);
    };
  }, [enabled]);
}
