import '@fontsource-variable/figtree';
import { createRoot } from 'react-dom/client';
import type { Call } from './appointmentsApi';
import { setLanguage, tr } from './i18n';
import { startPrefs } from './prefs';
import './styles.css';
import { VideoCall } from './VideoCall';

/**
 * Telefon uygulamalarının içinde açılan görüşme ekranı. Oturumu ve günlüğü yoktur; belgeyi uygulama verir.
 * Belge ve sunucu adresi bilerek adresten okunmaz: dışarıdan gelen bir bağlantı kamerayı başka sunucuya açtıramaz.
 */
interface Start { call: Call; who: string; language?: string }
interface Host {
  bakimGorusme?: (start: Start) => void;
  webkit?: { messageHandlers?: { gorusme?: { postMessage: (text: string) => void } } };
  BakimUygulamasi?: { ayrildi: (text: string) => void };
}
const host = window as unknown as Host;
const root = createRoot(document.getElementById('root')!);
const leave = (notice = '') => {
  root.render(<p role="status" className="banner">{notice || tr('Görüşmeden ayrıldınız.')}</p>);
  if (host.webkit?.messageHandlers?.gorusme) host.webkit.messageHandlers.gorusme.postMessage(notice);
  else host.BakimUygulamasi?.ayrildi(notice);
};

startPrefs();
host.bakimGorusme = ({ call, who, language }) => {
  // Aynı sayfada ikinci görüşme başlatılamaz.
  delete host.bakimGorusme;
  void (language ? setLanguage(language).catch(() => undefined) : Promise.resolve()).then(() => root.render(<VideoCall call={call} who={who} onLeft={leave} />));
};
