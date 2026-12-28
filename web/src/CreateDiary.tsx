import { useState, type FormEvent } from 'react';
import { useRun } from './careParts';
import { tr } from './i18n';
import { createDiary, type DiaryChoice } from './peopleApi';

export function CreateDiary({ onCreated }: { onCreated: (diary: DiaryChoice) => void }) {
  const [name, setName] = useState('');
  const { busy, error, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    let made: DiaryChoice;
    run(createDiary(name).then((d) => { made = d; }), () => onCreated(made));
  };
  return (
    <form onSubmit={submit}>
      <label>{tr('Günlük kimin için?')}<input value={name} required maxLength={40} autoComplete="off" aria-describedby="person-hint" onChange={(e) => setName(e.target.value)} />
        <span id="person-hint" className="meta">{tr('Örneğin Ece. Davet ettiğiniz kişiler ve kayıt ekranları bu adı gösterir.')}</span></label>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Günlüğü kur')}</button>
    </form>
  );
}
