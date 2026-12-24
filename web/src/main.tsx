import '@fontsource-variable/figtree';
import { createRoot } from 'react-dom/client';
import { LocalizedApp } from './App';
import { restoreLanguage } from './i18n';
import { startPrefs } from './prefs';
import './styles.css';

startPrefs();
void restoreLanguage().then(() => createRoot(document.getElementById('root')!).render(<LocalizedApp />));
