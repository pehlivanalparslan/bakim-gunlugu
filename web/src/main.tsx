import '@fontsource-variable/figtree';
import { useSyncExternalStore } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import { language, onLanguageChange, restoreLanguage } from './i18n';
import { startPrefs } from './prefs';
import './styles.css';

/** Dil değişince ekranlar ve sunucunun yazdığı metinler baştan alınır. */
function Localized() {
  const code = useSyncExternalStore(onLanguageChange, language);
  return <App key={code} />;
}

startPrefs();
void restoreLanguage().then(() => createRoot(document.getElementById('root')!).render(<Localized />));
