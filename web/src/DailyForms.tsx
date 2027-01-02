import { useEffect, useState, type FormEvent } from 'react';
import { deleteCare, fetchCountries, saveCare, type CareRecord, type Country } from './careApi';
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
  const [country, setCountry] = useState(record?.plan?.country ?? '');
  const [zone, setZone] = useState(record?.plan?.zone ?? '');
  const [flight, setFlight] = useState(record?.plan?.flight ?? false);
  const [insulin, setInsulin] = useState(String(record?.plan?.insulinPerDay ?? ''));
  const [countries, setCountries] = useState<Country[]>();
  const [unlisted, setUnlisted] = useState(false);
  useEffect(() => {
    const stop = new AbortController();
    fetchCountries(stop.signal).then(setCountries, () => { if (!stop.signal.aborted) setUnlisted(true); });
    return () => stop.abort();
  }, []);
  const zones = countries?.find((c) => c.code === country)?.zones ?? [];
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (endsOn < startsOn) return setError(tr('Dönüş günü gidiş gününden önce olamaz.'));
    const at = record?.at ?? (personal ? new Date().toISOString() : view.now);
    run(saveCare(id, { kind: 'trip', at, name, startsOn, endsOn, done: record?.done, plan: { country: country || undefined, zone: zone || undefined, flight, insulinPerDay: insulin ? Number(insulin) : undefined } }), () => onDone(tr('Seyahat kaydedildi. Hazırlık listesi aşağıda.')));
  };
  return (
    <>
      <form onSubmit={submit}>
        <label>{tr('Seyahatin adı')}<input value={name} maxLength={100} required onChange={(e) => setName(e.target.value)} /></label>
        <div className="when">
          <label>{tr('Gidiş')}<input type="date" value={startsOn} required onChange={(e) => setStartsOn(e.target.value)} /></label>
          <label>{tr('Dönüş')}<input type="date" value={endsOn} min={startsOn} required onChange={(e) => setEndsOn(e.target.value)} /></label>
        </div>
        <label>{tr('Nereye?')}
          <select value={country} onChange={(e) => { setCountry(e.target.value); setZone(''); }}>
            <option value="">{tr('Türkiye içi')}</option>
            {/* Liste gelmeden de kayıtlı ülke korunur. */}
            {country && !countries && <option value={country}>{view.trips.find((t) => t.recordId === id)?.countryName ?? country}</option>}
            {countries?.map((c) => <option key={c.code} value={c.code}>{c.name}</option>)}
          </select>
        </label>
        {unlisted && <p className="meta">{tr('Ülke listesi alınamadı. Seyahati şimdi kaydedip ülkeyi sonra seçebilirsiniz.')}</p>}
        {zones.length > 1 && <label>{tr('Saati hangi yerle aynı?')}
          <select value={zone} onChange={(e) => setZone(e.target.value)}>
            <option value="">{tr('Bilmiyorum')}</option>
            {zones.map((z) => <option key={z.id} value={z.id}>{z.name}</option>)}
          </select>
        </label>}
        <label className="tick"><input type="checkbox" checked={flight} onChange={(e) => setFlight(e.target.checked)} /><span>{tr('Uçakla gidiyoruz')}</span></label>
        <label>{tr('Günde toplam kaç ünite insülin? (isteğe bağlı)')}<input inputMode="numeric" type="number" min={1} max={300} step={1} value={insulin} onChange={(e) => setInsulin(e.target.value)} /></label>
        <p className="meta">{tr('Yalnız yanınıza kaç kalem alacağınızı saymak içindir; doz önerisi değildir.')}</p>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
      </form>
      {record && <Remove busy={busy} remove={() => run(deleteCare(id), () => onDone(tr('Kayıt silindi.')))} />}
    </>
  );
}
