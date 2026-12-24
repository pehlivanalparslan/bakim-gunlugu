import '@fontsource-variable/figtree';
import { useSyncExternalStore } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import { language, onLanguageChange, restoreLanguage } from './i18n';
import './styles.css';

/** Dil değişince ekranlar ve sunucunun yazdığı metinler baştan alınır. */
function Localized() {
  const code = useSyncExternalStore(onLanguageChange, language);
  return <App key={code} />;
}

void restoreLanguage().then(() => createRoot(document.getElementById('root')!).render(<Localized />));
