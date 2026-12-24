import { useEffect, useRef, useState, type FormEvent } from 'react';
import { fetchDay } from './api';
import { Sheet } from './careParts';
import { language, tr } from './i18n';
import { Icon } from './Icon';
import { quiet, speak, useSpeech } from './speech';
import { understand, type Command } from './voice';
import { answer, refusal } from './voiceText';

/** Sözler çevrilmez: komutlar şimdilik yalnız Türkçe anlaşılır. */
const examples = () => [
  [tr('Kayıt'), '"4 ünite insülin yaptım", "Yarım saat önce 45 gram karbonhidrat makarna yedim", "Şekerim 112"'],
  [tr('Soru'), '"Şekerim kaç?", "Bugün ne kadar insülin yaptım?", "Şimdi ne yapmalıyım?"'],
  [tr('Diğer kayıtlar'), '"Egzersiz ekle", "Keton ekle", "İlaç ekle", "Not ekle"'],
  [tr('Gezinme'), '"Raporu aç", "Bakımı aç", "Dünü göster", "Ayarları aç"'],
];

/** Yanıt verilen veya bir ekranı açan komut. [text] söylenen sözdür. */
export interface Spoken { command: Command; text: string }

/** Sesli veya yazılı komut. Hiçbir komut kendiliğinden kayıt oluşturmaz; kayıt formu açılır. */
export function VoiceSheet({ onCommand, onClose }: { onCommand: (spoken: Spoken) => string | undefined; onClose: () => void }) {
  const [text, setText] = useState('');
  const [reply, setReply] = useState<string>();
  const [help, setHelp] = useState(false);
  const turn = useRef(0);
  const say = (message: string) => { setReply(message); speak(message); };

  const run = (spoken: string) => {
    const mine = ++turn.current;
    setText(spoken);
    setReply(undefined);
    const command = understand(spoken);
    if (command.kind === 'help') return setHelp(true);
    if (command.kind === 'refused' || command.kind === 'unknown') {
      if (command.kind === 'unknown') setHelp(true);
      return say(refusal(command));
    }
    if (command.kind === 'ask' && command.what !== 'now') {
      const { what } = command;
      setReply(tr('Günlüğe bakılıyor…'));
      fetchDay('today').then((view) => { if (mine === turn.current) say(answer(what, view)); },
        () => { if (mine === turn.current) say(tr('Günlüğe ulaşılamadı. Bu, kayıt olmadığı anlamına gelmez.')); });
      return;
    }
    const problem = onCommand({ command, text: spoken });
    if (problem) say(problem);
  };
  const speech = useSpeech(run);
  const { state } = speech;

  // Pencere mikrofon düğmesiyle açılır; ikinci bir dokunuş istenmez.
  const started = useRef(false);
  useEffect(() => {
    if (state !== 'ready' || started.current) return;
    started.current = true;
    speech.start();
  }, [state]);
  useEffect(() => () => { turn.current++; quiet(); }, []);

  const submit = (e: FormEvent) => { e.preventDefault(); if (text.trim()) run(text); };
  return (
    <Sheet title={tr('Sesli komut')} onClose={onClose}>
      {language() !== 'tr' && <p className="banner">{tr('Sesli komutlar şimdilik yalnız Türkçe anlaşılır.')}</p>}
      {state === 'listening' ? (
        <>
          <p role="status" className="hearing"><Icon name="mic" size={28} />{tr('Dinleniyor…')}</p>
          <p className="heard">{speech.heard}</p>
          <button type="button" className="primary" onClick={speech.stop}>{tr('Dinlemeyi bitir')}</button>
        </>
      ) : state === 'ready' ? <button type="button" className="primary with-icon" onClick={() => { setReply(undefined); speech.start(); }}><Icon name="mic" />{tr('Konuş')}</button>
        : state === 'download' || state === 'downloading' ? (
          <section className="panel voice-pack">
            <p>{tr('Konuşmanız cihazdan çıkmadan tanınsın diye tarayıcının ses paketi bir kez indirilir.')}</p>
            <button type="button" className="primary" disabled={state === 'downloading'} onClick={speech.download}>{state === 'downloading' ? tr('İndiriliyor…') : tr('Ses paketini indir')}</button>
          </section>
        ) : state === 'off' && (
          <p className="banner">{tr('Bu tarayıcı konuşmayı cihazda tanıyamıyor. Sesiniz başka bir şirkete gönderilmesin diye mikrofon kapalı. Komutu yazabilirsiniz.')}</p>
        )}
      {speech.error && <p role="alert" className="banner">{speech.error}</p>}
      <form onSubmit={submit}>
        <label>{tr('Söylenen veya yazılan komut')}<input value={text} maxLength={200} autoComplete="off" enterKeyHint="go" onChange={(e) => setText(e.target.value)} /></label>
        <button type="submit" disabled={!text.trim() || state === 'listening'}>{tr('Uygula')}</button>
      </form>
      <p role="status" className={reply ? 'panel reply' : undefined}>{reply}</p>
      <details className="data" open={help} onToggle={(e) => setHelp(e.currentTarget.open)}>
        <summary>{tr('Neler söyleyebilirim?')}</summary>
        <dl className="examples">{examples().map(([title, list]) => <div key={title}><dt>{title}</dt><dd className="meta">{list}</dd></div>)}</dl>
      </details>
      <p className="meta">{tr("Kayıt komutu yalnız formu doldurur; siz Kaydet'e basmadan hiçbir şey kaydedilmez.")}</p>
    </Sheet>
  );
}

/** Formdaki alanı sesle doldurur. Tarayıcı konuşmayı cihazda tanıyamıyorsa görünmez. */
export function Dictate({ label = tr('Sesle yaz'), onText }: { label?: string; onText: (text: string) => void }) {
  const { state, heard, error, start, stop } = useSpeech(onText);
  if (state !== 'ready' && state !== 'listening') return null;
  return (
    <div className="dictate">
      <button type="button" className="with-icon" aria-pressed={state === 'listening'} onClick={state === 'listening' ? stop : start}>
        <Icon name="mic" />{state === 'listening' ? tr('Dinlemeyi bitir') : label}
      </button>
      {state === 'listening' && <p role="status" className="meta">{heard || tr('Dinleniyor…')}</p>}
      {error && <p role="alert" className="banner">{error}</p>}
    </div>
  );
}

/** Söyleneni yazının sonuna ekler. */
export const append = (old: string, said: string, max: number) => [old.trim(), said].filter(Boolean).join(' ').slice(0, max);
