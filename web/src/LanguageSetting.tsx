import { useState } from 'react';
import { choices, language, setLanguage, tr } from './i18n';

/** Dil seçimi. Dil adları çevrilmez; kişi kendi dilini her durumda tanır. */
export function LanguageSetting() {
  const [failed, setFailed] = useState(false);
  const choose = (code: string) => { setFailed(false); setLanguage(code).catch(() => setFailed(true)); };
  return (
    <fieldset className="panel settings">
      <legend>{tr('Dil')}{language() !== 'en' && ' · Language'}</legend>
      {choices.map((choice) => (
        <label key={choice.code} className="check" lang={choice.code}>
          <input type="radio" name="dil" checked={choice.code === language()} onChange={() => choose(choice.code)} /> {choice.name}
        </label>
      ))}
      {language() !== choices[0].code && <p className="meta">{tr('Çeviriyi bir sağlık uzmanı kontrol etmedi. Emin olmadığınız yerde Türkçesine bakın.')}</p>}
      {failed && <p role="alert">{tr('Dil değiştirilemedi. Bağlantınızı kontrol edip yeniden seçin.')}</p>}
    </fieldset>
  );
}
