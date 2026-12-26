import { useState } from 'react';
import { tr } from '../i18n';
import { consent } from './api';
import { Consents, Privacy } from './Privacy';
import { Rules } from './Rules';

/** Metinler değişince gösterilir. Onaylamayan üye okuyabilir, verisini indirebilir ve hesabını silebilir ama yazamaz. */
export function Consent({ contact, onDone }: { contact: string; onDone: () => void }) {
  const [rules, setRules] = useState(false);
  const [health, setHealth] = useState(false);
  const [error, setError] = useState<string>();
  return (
    <form className="panel" onSubmit={(e) => { e.preventDefault(); consent().then(onDone, (e: Error) => setError(e.message)); }}>
      <h2>{tr('Metinler değişti')}</h2>
      <p>{tr('Yeniden yazabilmek için güncel metinleri onaylayın. Onaylamak istemezseniz Hesabım bölümünden verilerinizi indirebilir ve hesabınızı silebilirsiniz.')}</p>
      <details><summary>{tr('Kurallar')}</summary><Rules /></details>
      <details><summary>{tr('Aydınlatma metni')}</summary><Privacy contact={contact} /></details>
      <Consents rules={rules} health={health} onRules={setRules} onHealth={setHealth} />
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary">{tr('Onayla')}</button>
    </form>
  );
}
