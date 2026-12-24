import { useEffect, useState } from 'react';
import { Sheet } from './careParts';
import { Icon } from './Icon';
import { tr } from './i18n';
import { LanguageSetting } from './LanguageSetting';
import { setPrefs, TEXT_SIZES, usePrefs, type Prefs } from './prefs';
import { localVoice } from './speech';

const sizeName = (size: Prefs['text']) => ({ 100: tr('Normal'), 125: tr('Büyük'), 150: tr('Daha büyük'), 175: tr('En büyük') })[size];

/** Bu tarayıcıya özgü ayarlar; giriş yapmadan da açılır. */
export function Settings({ onClose }: { onClose: () => void }) {
  return (
    <Sheet title={tr('Ayarlar')} onClose={onClose}>
      <LanguageSetting />
      <Accessibility />
    </Sheet>
  );
}

export function SettingsButton() {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button className="with-icon" onClick={() => setOpen(true)}><Icon name="settings" />{tr('Ayarlar')}</button>
      {open && <Settings onClose={() => setOpen(false)} />}
    </>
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
      <h3 id="accessibility">{tr('Erişilebilirlik')}</h3>
      <fieldset>
        <legend>{tr('Yazı boyutu')}</legend>
        <div className="sizes">
          {TEXT_SIZES.map((size) => (
            <label key={size} className="tick"><input type="radio" name="text-size" checked={prefs.text === size} onChange={() => setPrefs({ text: size })} />{sizeName(size)}</label>
          ))}
        </div>
      </fieldset>
      <Switch label={tr('Yüksek karşıtlık')} about={tr('Yazı ve çizgiler belirginleşir. Cihazınızda bu ayar açıksa kendiliğinden uygulanır.')} on={prefs.contrast} turn={(contrast) => setPrefs({ contrast })} />
      <Switch label={tr('Büyük düğmeler')} about={tr('Düğmeler ve alanlar büyür, daha kolay basılır.')} on={prefs.big} turn={(big) => setPrefs({ big })} />
      <Switch label={tr('Yanıtları sesli oku')} on={prefs.speak} turn={(speak) => setPrefs({ speak })}
        about={voice ? tr('Sesli komutun yanıtı ve anlaşılan kayıt okunur. Yakınınızdakiler değerlerinizi duyabilir.') : tr('Bu cihazda uygun ses bulunamadı. Cihazın ayarlarından ses ekleyince çalışır.')} />
    </section>
  );
}

function Switch({ label, about, on, turn }: { label: string; about: string; on: boolean; turn: (on: boolean) => void }) {
  return (
    <label className="tick"><input type="checkbox" role="switch" checked={on} onChange={(e) => turn(e.target.checked)} />
      <span>{label}<span className="meta">{about}</span></span></label>
  );
}
