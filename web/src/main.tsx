import '@fontsource-variable/figtree';
import { createRoot } from 'react-dom/client';
import { LocalizedApp } from './App';
import { restoreLanguage } from './i18n';
import './styles.css';

void restoreLanguage().then(() => createRoot(document.getElementById('root')!).render(<LocalizedApp />));
