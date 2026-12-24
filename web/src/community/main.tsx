import '@fontsource-variable/figtree';
import { useSyncExternalStore } from 'react';
import { createRoot } from 'react-dom/client';
import { language, onLanguageChange, restoreLanguage } from '../i18n';
import { startPrefs } from '../prefs';
import '../styles.css';
import './community.css';
import { Community } from './Community';

function Localized() {
  const code = useSyncExternalStore(onLanguageChange, language);
  return <Community key={code} />;
}

startPrefs();
void restoreLanguage().then(() => createRoot(document.getElementById('root')!).render(<Localized />));
