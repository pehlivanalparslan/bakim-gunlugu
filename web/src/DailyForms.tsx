import { useState, type FormEvent } from 'react';
import { deleteCare, saveCare, type CareRecord } from './careApi';
import type { FormProps } from './CareForms';
import { Remove, useRun } from './careParts';
import { newId } from './EntryForm';
import { tr } from './i18n';
import { append, Dictate } from './VoiceSheet';

/** Günün zorluğu veya doktora sorulacak soru. Seçilmedikçe randevu özetine girmez; puanlanmaz. */
export function TextForm({ kind, record, view, personal, onDone }: FormProps & { kind: 'note' | 'question'; record?: CareRecord }) {
  const [id] = useState(() => record?.id ?? newId());
  const [text, setText] = useState(record?.text ?? '');
  const [share, setShare] = useState(record?.share ?? false);
  const { busy, error, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const at = record?.at ?? (personal ? new Date().toISOString() : view.now);
    run(saveCare(id, { kind, at, text, share: share || undefined }), () => onDone(kind === 'note' ? tr('Not kaydedildi.') : tr('Soru kaydedildi.')));
  };
  return (
    <>
      <form onSubmit={submit}>
        <label>{kind === 'note' ? tr('Bugün beni zorlayan neydi?') : tr('Ne sormak istiyorsunuz?')}<textarea rows={4} maxLength={500} required value={text} onChange={(e) => setText(e.target.value)} /></label>
        <Dictate onText={(said) => setText((old) => append(old, said, 500))} />
        <label className="tick"><input type="checkbox" checked={share} onChange={(e) => setShare(e.target.checked)} />{tr('Randevu özetine ekle')}</label>
        <p className="meta">{tr('{0} Uygulama hiçbir yere göndermez.', kind === 'note' ? tr('Seçmezseniz not özete girmez.') : tr('Özete en çok 3 soru girer.'))}</p>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
      </form>
      {record && <Remove busy={busy} remove={() => run(deleteCare(id), () => onDone(tr('Kayıt silindi.')))} />}
    </>
  );
}

export function TripForm({ record, view, personal, onDone }: FormProps & { record?: CareRecord }) {
  const [id] = useState(() => record?.id ?? newId());
  const [name, setName] = useState(record?.name ?? '');
  const [startsOn, setStartsOn] = useState(record?.startsOn ?? '');
  const [endsOn, setEndsOn] = useState(record?.endsOn ?? '');
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (endsOn < startsOn) return setError(tr('Dönüş günü gidiş gününden önce olamaz.'));
    const at = record?.at ?? (personal ? new Date().toISOString() : view.now);
    run(saveCare(id, { kind: 'trip', at, name, startsOn, endsOn, done: record?.done }), () => onDone(tr('Seyahat kaydedildi. Hazırlık listesi aşağıda.')));
  };
  return (
    <>
      <form onSubmit={submit}>
        <label>{tr('Seyahatin adı')}<input value={name} maxLength={100} required onChange={(e) => setName(e.target.value)} /></label>
        <div className="when">
          <label>{tr('Gidiş')}<input type="date" value={startsOn} required onChange={(e) => setStartsOn(e.target.value)} /></label>
          <label>{tr('Dönüş')}<input type="date" value={endsOn} min={startsOn} required onChange={(e) => setEndsOn(e.target.value)} /></label>
        </div>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
      </form>
      {record && <Remove busy={busy} remove={() => run(deleteCare(id), () => onDone(tr('Kayıt silindi.')))} />}
    </>
  );
}
