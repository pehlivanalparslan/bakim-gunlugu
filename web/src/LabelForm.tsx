import { useState, type ChangeEvent } from 'react';
import { saveFood, type Food } from './api';
import { formatNumber, parseNumber } from './format';
import { Icon } from './Icon';
import { doubts, draftOf, emptyLabel, per100, withBasis, type Basis, type Doubt, type LabelReading } from './label';
import { tr } from './i18n';

const DOUBTS = (): Record<Doubt, string> => ({
  unit: tr('Sayının yanındaki "g" okunamadı. Sondaki 9, g harfi olabilir.'),
  sugar: tr('Etiketteki şeker bu sayıdan fazla; karbonhidrat şekerden az olamaz.'),
  energy: tr('Bu sayı etiketteki enerji, yağ ve proteinle tutmuyor. Virgül okunmamış olabilir.'),
  columns: tr('100 g ve porsiyon değerleri birbirini tutmuyor.'),
  fibre: tr('ABD biçimi etiket: toplam karbonhidrat lifi de içerir. Türkiye ve Avrupa etiketlerinde lif ayrıdır.'),
  prepared: tr('Etikette hazırlanmış ürünün değeri de olabilir. Yediğiniz hâlin sütununu seçin.'),
});

/** Etiketten okunanı gösterir; kişi karşılaştırıp onaylamadan hiçbir sayı kullanılmaz. */
export function LabelForm({ margin, onAdd, onClose }: { margin: number; onAdd: (food: Food) => void; onClose: () => void }) {
  const [draft, setDraft] = useState(emptyLabel);
  const [reading, setReading] = useState<LabelReading>();
  const [picture, setPicture] = useState<string>();
  const [keep, setKeep] = useState(true);
  const [busy, setBusy] = useState<'reading' | 'saving'>();
  const [message, setMessage] = useState<string>();
  const [id] = useState(() => crypto.randomUUID());

  const read = async (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setBusy('reading');
    setMessage(undefined);
    // Önceki fotoğrafın sayısı yenisinin yanında kalmaz.
    setReading(undefined);
    setPicture(undefined);
    setDraft((old) => ({ ...emptyLabel(), name: old.name }));
    try {
      const { readLabelPhoto, strip } = await import('./labelPhoto');
      const photo = await readLabelPhoto(file);
      setPicture(strip(photo));
      setReading(photo.reading);
      if (photo.reading) setDraft((old) => ({ ...draftOf(photo.reading!, formatNumber), name: old.name }));
      if (!photo.reading || !Object.keys(photo.reading.carbs).length) {
        setMessage(tr('Karbonhidrat sayısı okunamadı. Etikete bakıp yazın veya daha yakından, düz ve aydınlık bir fotoğraf çekin.'));
      }
    } catch {
      setMessage(tr('Fotoğraf okunamadı. Başka bir fotoğraf deneyin veya değerleri etikete bakıp yazın.'));
    } finally {
      setBusy(undefined);
    }
  };

  const carbs = per100(draft);
  const warnings = doubts(draft, reading);
  const unit = draft.measure;
  const add = async () => {
    const name = draft.name.trim();
    if (!name) return setMessage(tr('Besinin adını yazın.'));
    if (!draft.basis) return setMessage(tr('Sayının 100 {0} için mi, bir porsiyon için mi yazıldığını seçin.', unit));
    if (carbs === undefined) {
      return setMessage(draft.basis === 'portion' && Number.isNaN(parseNumber(draft.portion)) ? tr('Bir porsiyonun kaç {0} olduğunu yazın.', unit)
        : tr('Bu değerler olanaksız: karbonhidrat, besinin kendisinden ağır olamaz. Etikete bakıp düzeltin.'));
    }
    const portion = draft.portion.trim() ? parseNumber(draft.portion) : undefined;
    const value = Math.round(carbs * 100) / 100;
    if (keep) {
      setBusy('saving');
      setMessage(undefined);
      try {
        await saveFood(id, { name, carbsPer100g: value, portion, measure: unit });
      } catch (error) {
        setBusy(undefined);
        return setMessage((error as Error).message);
      }
    }
    onAdd({ id, name, carbsPer100g: value, margin, portions: portion ? [{ label: tr('porsiyon'), grams: portion }] : [], measure: unit, own: keep || undefined });
  };

  return (
    <section className="label-form" aria-label={tr('Besin etiketi')}>
      <div className="sheet-top">
        <h3>{tr('Besin etiketi')}</h3>
        <button type="button" className="square" aria-label={tr('Etiketi kapat')} onClick={onClose}><Icon name="close" /></button>
      </div>
      <label className="photo">
        <Icon name="camera" /> {busy === 'reading' ? tr('Etiket okunuyor…') : tr('Etiketin fotoğrafını çek veya seç')}
        <input type="file" accept="image/*" capture="environment" disabled={!!busy} onChange={read} />
      </label>
      <p className="meta">{tr('Fotoğraf bu cihazda okunur; hiçbir yere gönderilmez ve saklanmaz. Besin değerleri tablosunu düz ve yakından çekin. İsterseniz fotoğraf çekmeden yazabilirsiniz.')}</p>
      {picture && <img className="strip" src={picture} alt={reading ? tr('Etiketin karbonhidrat satırı') : tr('Çekilen etiket')} />}
      {reading && <p className="meta">{tr('Okunan satır: "{0}"', reading.line)}</p>}
      <label>{tr('Besinin adı')}<input value={draft.name} maxLength={100} autoComplete="off" onChange={(e) => setDraft({ ...draft, name: e.target.value })} /></label>
      <label>{tr('Etiketteki karbonhidrat (g)')}<input value={draft.carbs} inputMode="decimal" autoComplete="off" onChange={(e) => setDraft({ ...draft, carbs: e.target.value })} /></label>
      <div className="segments" role="group" aria-label={tr('Bu sayı ne kadarı için?')}>
        {([['per100', tr('100 {0} için', unit)], ['portion', tr('Bir porsiyon için')]] as [Basis, string][]).map(([basis, label]) => (
          <button key={basis} type="button" aria-pressed={draft.basis === basis} onClick={() => setDraft(withBasis(draft, basis, reading, formatNumber))}>{label}</button>
        ))}
      </div>
      <div className="pair">
        <label>{draft.basis === 'portion' ? tr('Bir porsiyon ({0})', unit) : tr('Bir porsiyon ({0}), varsa', unit)}
          <input value={draft.portion} inputMode="decimal" autoComplete="off" onChange={(e) => setDraft({ ...draft, portion: e.target.value })} /></label>
        <label>{tr('Ölçü')}
          <select value={unit} onChange={(e) => setDraft({ ...draft, measure: e.target.value === 'ml' ? 'ml' : 'g' })}>
            <option value="g">{tr('gram')}</option>
            <option value="ml">{tr('mililitre')}</option>
          </select>
        </label>
      </div>
      {warnings.map((w) => <p key={w} className="banner" role="status">{DOUBTS()[w]}</p>)}
      {carbs !== undefined && draft.basis === 'portion' && <p className="meta">{tr('100 {0} içinde {1} g karbonhidrat eder.', unit, formatNumber(Math.round(carbs * 10) / 10))}</p>}
      <label className="check"><input type="checkbox" checked={keep} onChange={(e) => setKeep(e.target.checked)} /><span>{tr('Besinlerime kaydet; bir daha fotoğraf çekmeden listeden seçeyim')}</span></label>
      {message && <p role="alert" className="banner">{message}</p>}
      <p className="meta">{tr('Okuma yanlış olabilir. Sayıyı, sütununu ve porsiyonu etiketle karşılaştırın.')}</p>
      <button type="button" className="primary" disabled={!!busy} onClick={add}>{tr('Etiketle karşılaştırdım, ekle')}</button>
    </section>
  );
}
