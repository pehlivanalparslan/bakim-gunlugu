import { useEffect, useState } from 'react';
import { Sheet } from './careParts';
import { setPrefs, TEXT_SIZES, usePrefs, type Prefs } from './prefs';
import { localVoice } from './speech';

const SIZES: Record<Prefs['text'], string> = { 100: 'Normal', 125: 'Büyük', 150: 'Daha büyük', 175: 'En büyük' };

/** Bu tarayıcıya özgü ayarlar; giriş yapmadan da açılır. */
export function Settings({ onClose }: { onClose: () => void }) {
  return (
    <Sheet title="Ayarlar" onClose={onClose}>
      <Accessibility />
    </Sheet>
  );
}

function Accessibility() {
  const prefs = usePrefs();
  const [voice, setVoice] = useState(() => !!localVoice());
  // Tarayıcı ses listesini sonradan doldurur.
  useEffect(() => {
    if (typeof speechSynthesis === 'undefined') return;
    const check = () => setVoice(!!localVoice());
    speechSynthesis.addEventListener('voiceschanged', check);
    return () => speechSynthesis.removeEventListener('voiceschanged', check);
  }, []);
  return (
    <section className="panel settings" aria-labelledby="accessibility">
      <h3 id="accessibility">Erişilebilirlik</h3>
      <fieldset>
        <legend>Yazı boyutu</legend>
        <div className="sizes">
          {TEXT_SIZES.map((size) => (
            <label key={size} className="tick"><input type="radio" name="text-size" checked={prefs.text === size} onChange={() => setPrefs({ text: size })} />{SIZES[size]}</label>
          ))}
        </div>
      </fieldset>
      <Switch label="Yüksek karşıtlık" about="Yazı ve çizgiler koyulaşır. Cihazınızda bu ayar açıksa kendiliğinden uygulanır." on={prefs.contrast} turn={(contrast) => setPrefs({ contrast })} />
      <Switch label="Büyük düğmeler" about="Düğmeler ve alanlar büyür, daha kolay basılır." on={prefs.big} turn={(big) => setPrefs({ big })} />
      <Switch label="Yanıtları sesli oku" on={prefs.speak} turn={(speak) => setPrefs({ speak })}
        about={voice ? 'Sesli komutun yanıtı ve anlaşılan kayıt okunur. Yakınınızdakiler değerlerinizi duyabilir.' : 'Bu cihazda Türkçe ses bulunamadı. Cihazın ayarlarından Türkçe ses ekleyince çalışır.'} />
    </section>
  );
}

function Switch({ label, about, on, turn }: { label: string; about: string; on: boolean; turn: (on: boolean) => void }) {
  return (
    <label className="tick"><input type="checkbox" role="switch" checked={on} onChange={(e) => turn(e.target.checked)} />
      <span>{label}<span className="meta">{about}</span></span></label>
  );
}
