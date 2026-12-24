import '@fontsource-variable/figtree';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import { startPrefs } from './prefs';
import './styles.css';

startPrefs();
createRoot(document.getElementById('root')!).render(<App />);
