import { useEffect, useRef, useState } from 'react';
import { language, tr } from './i18n';
import { prefs } from './prefs';

// TypeScript'in DOM tiplerinde cihazda tanıma henüz yok.
interface Options { langs: string[]; processLocally: boolean }
interface Recognition extends EventTarget {
  lang: string; interimResults: boolean; processLocally: boolean;
  onresult: ((e: { results: ArrayLike<ArrayLike<{ transcript: string }> & { isFinal: boolean }> }) => void) | null;
  onerror: ((e: { error: string }) => void) | null;
  onend: (() => void) | null;
  start(): void; stop(): void; abort(): void;
}
interface RecognitionType {
  new (): Recognition;
  available?(options: Options): Promise<'unavailable' | 'downloadable' | 'downloading' | 'available'>;
  install?(options: Options): Promise<boolean>;
}

const lang = () => (language() === 'en' ? 'en-US' : 'tr-TR');
const local = (): Options => ({ langs: [lang()], processLocally: true });

/** Yalnız cihazda tanıyabilen tarayıcı kullanılır; ötekiler sesi üreticinin sunucusuna gönderir. */
function localRecognition(): RecognitionType | undefined {
  const w = window as unknown as { SpeechRecognition?: RecognitionType; webkitSpeechRecognition?: RecognitionType };
  const type = w.SpeechRecognition ?? w.webkitSpeechRecognition;
  return type?.available && type.install && 'processLocally' in type.prototype ? type : undefined;
}

export type SpeechState = 'checking' | 'off' | 'download' | 'downloading' | 'ready' | 'listening';
function problem(code: string): string {
  switch (code) {
    case 'not-allowed': return tr('Mikrofon izni verilmedi. Tarayıcının site ayarlarından izin verin veya yazın.');
    case 'audio-capture': return tr('Mikrofon bulunamadı. Mikrofonu bağlayın veya yazın.');
    case 'no-speech': return tr('Ses duyulmadı. Yeniden deneyin.');
    default: return tr('Ses tanınamadı. Yeniden deneyin veya yazın.');
  }
}

/** Cihazda konuşma tanıma. Ses kaydedilmez ve cihazdan çıkmaz. */
export function useSpeech(onText: (text: string) => void) {
  const [state, setState] = useState<SpeechState>('checking');
  const [heard, setHeard] = useState('');
  const [error, setError] = useState<string>();
  const recognition = useRef<Recognition>(undefined);
  const latest = useRef(onText);
  latest.current = onText;

  useEffect(() => {
    let left = false;
    const type = localRecognition();
    if (!type) setState('off');
    else type.available!(local()).then(
      (a) => { if (!left) setState(a === 'available' ? 'ready' : a === 'unavailable' ? 'off' : 'download'); },
      () => { if (!left) setState('off'); },
    );
    return () => { left = true; recognition.current?.abort(); };
  }, []);

  const download = () => {
    setError(undefined);
    setState('downloading');
    localRecognition()!.install!(local()).catch(() => false).then((done) => {
      setState(done ? 'ready' : 'download');
      if (!done) setError(tr('Ses paketi indirilemedi. Yeniden deneyin veya yazın.'));
    });
  };

  const start = () => {
    quiet();
    const r = new (localRecognition()!)();
    recognition.current = r;
    r.lang = lang();
    r.interimResults = true;
    r.processLocally = true;
    let final = '';
    r.onresult = ({ results }) => {
      const all = Array.from(results);
      setHeard(all.map((x) => x[0].transcript).join(' '));
      final = all.filter((x) => x.isFinal).map((x) => x[0].transcript).join(' ').trim();
    };
    r.onerror = ({ error }) => { if (error !== 'aborted') setError(problem(error)); };
    r.onend = () => {
      if (recognition.current !== r) return;
      recognition.current = undefined;
      setState('ready');
      if (final) latest.current(final);
    };
    setError(undefined);
    setHeard('');
    setState('listening');
    try { r.start(); } catch { r.onerror({ error: '' }); r.onend(); }
  };

  return { state, heard, error, download, start, stop: () => recognition.current?.stop() };
}

/** Yanıtı seslendirir. Yalnız cihazdaki sesler kullanılır; çevrimiçi sesler metni dışarı gönderir. */
export function speak(text: string) {
  if (!prefs().speak || typeof speechSynthesis === 'undefined') return;
  const voice = localVoice();
  if (!voice) return;
  quiet();
  const said = new SpeechSynthesisUtterance(text.replace(/ mg\/dL/g, ''));
  said.voice = voice;
  said.lang = voice.lang;
  speechSynthesis.speak(said);
}
export const quiet = () => { if (typeof speechSynthesis !== 'undefined') speechSynthesis.cancel(); };
export const localVoice = () => typeof speechSynthesis === 'undefined' ? undefined : speechSynthesis.getVoices().find((v) => v.localService && v.lang.toLowerCase().startsWith(language()));
