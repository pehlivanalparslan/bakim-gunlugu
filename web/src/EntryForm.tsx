import { useEffect, useRef, useState, type CSSProperties, type FormEvent } from 'react';
import { deleteEntry, fetchFrequentMeals, saveEntry, type CareEvent, type Entry, type EntryType, type FrequentMeal, type InsulinKind } from './api';
import { Icon } from './Icon';
import { useMay } from './me';
import { MealEstimate } from './MealEstimate';
import { mealNameOf, type Pick, type Total } from './meal';
import { speak } from './speech';
import { understand, type SpokenEntry } from './voice';
import { Dictate } from './VoiceSheet';
import { readBack, refusal, spokenTime } from './voiceText';
import { useWhose } from './diary';
import { When } from './When';
import { Whose } from './Whose';
import { formatNumber, formatTime, parseNumber, turkeyDay } from './format';
import { tr } from './i18n';

const MEAL_TIMES = () => [tr('Kahvaltı'), tr('Öğle yemeği'), tr('Akşam yemeği'), tr('Ara öğün')];
const TYPES = (): [EntryType, string][] => [['meal', tr('Öğün')], ['fingerstick', tr('Şeker')], ['insulin', tr('İnsülin')]];
const INSULIN_KINDS = (): [InsulinKind, string][] => [['bolus', tr('Hızlı etkili')], ['longActing', tr('Uzun etkili')]];

/** Yeni kayıt ekleme veya kullanıcının kendi girdiği kaydı düzeltme ve silme. `pick`: tariflerden gelen, miktarı onaylanacak yiyecek. */
export function EntryForm({ personal, event, type: chosen, spoken, pick, day, today: viewToday, now: viewNow, onClose, onSaved, onDeleted }: {
  personal: boolean; event?: CareEvent; type?: EntryType; spoken?: { entry: SpokenEntry; text: string }; pick?: Pick; day: string; today: string; now: string;
  onClose: () => void; onSaved: (id: string, day: string) => void; onDeleted: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  // Ekran açıldığından beri zaman geçmiş olabilir; örnek kipte saat sabittir.
  const now = personal ? new Date().toISOString() : viewNow;
  const today = personal ? turkeyDay(now) : viewToday;
  // Kimlik form açılınca bir kez üretilir: yanıt kaybolup yeniden kaydedilirse ikinci kayıt oluşmaz.
  const [id] = useState(() => event?.id ?? newId());
  const may = useMay();
  const whose = useWhose();
  const types = TYPES().filter(([key]) => may(key === 'meal' ? 'meals' : key === 'insulin' ? 'insulin' : 'glucose'));
  const [type, setType] = useState<EntryType>(event ? (event.type as EntryType) : chosen ?? types[0]?.[0] ?? 'meal');
  const [frequent, setFrequent] = useState<FrequentMeal[]>([]);
  const suggests = !event && type === 'meal' && may('history');
  const [date, setDate] = useState(day);
  // Geçmiş gün için saat tahmin edilmez, kullanıcı yazar.
  const [time, setTime] = useState(event ? formatTime(event.effectiveAt) : day === today ? formatTime(now) : '');
  const [mealName, setMealName] = useState(event?.name ?? '');
  const [estimating, setEstimating] = useState(!!pick);
  const [estimated, setEstimated] = useState<Total & { test: boolean }>();
  /** Tahminde seçilenler; tahmin yeniden açılınca düzeltilebilsin. */
  const [picks, setPicks] = useState<Pick[]>(pick ? [pick] : []);
  const [carbs, setCarbs] = useState(event?.consumedCarbsG === undefined ? '' : formatNumber(event.consumedCarbsG));
  const [glucose, setGlucose] = useState(event?.value === undefined ? '' : String(event.value));
  const [units, setUnits] = useState(event?.deliveredUnits === undefined ? '' : formatNumber(event.deliveredUnits));
  const [delivery, setDelivery] = useState<InsulinKind>(event?.delivery === 'longActing' ? 'longActing' : 'bolus');
  const [busy, setBusy] = useState(false);
  const [asking, setAsking] = useState(false);
  const [error, setError] = useState<string>();
  /** Söylenen söz ve ondan anlaşılan; elle bir şey değişince kalkar. */
  const [heard, setHeard] = useState<{ text: string; read: string }>();

  useEffect(() => {
    const dialog = ref.current!;
    if (dialog.showModal) dialog.showModal();
    else dialog.setAttribute('open', '');
  }, []);

  // Öneri gelmezse form onsuz da tamdır; hata gösterilmez.
  useEffect(() => {
    if (!suggests) return;
    const abort = new AbortController();
    fetchFrequentMeals(abort.signal).then((list) => { if (!abort.signal.aborted) setFrequent(list); }, () => {});
    return () => abort.abort();
  }, [suggests]);

  /** Söylenenle formu doldurur. Emin olunmayan alan boş kalır; kaydı kişi ekranda onaylar. */
  const fill = (entry: SpokenEntry, text: string) => {
    if (!types.some(([key]) => key === entry.type)) return setError(tr('Bu kayıt türünü ekleme izniniz yok.'));
    const at = spokenTime(entry, now);
    const amount = entry.amount === undefined ? '' : formatNumber(entry.amount);
    const read = readBack(entry, now);
    setType(entry.type);
    setDate(at.date);
    setTime(at.time);
    setMealName(entry.name ?? '');
    setCarbs(entry.type === 'meal' ? amount : '');
    setGlucose(entry.type === 'fingerstick' ? amount : '');
    setUnits(entry.type === 'insulin' ? amount : '');
    // Formda önceden seçili kalan tür söylenen doza geçmez.
    setDelivery(entry.delivery ?? 'bolus');
    setEstimated(undefined);
    setPicks([]);
    setEstimating(false);
    setError(undefined);
    setHeard({ text, read });
    speak(read);
  };
  useEffect(() => { if (spoken) fill(spoken.entry, spoken.text); }, []);
  const dictated = (text: string) => {
    const command = understand(text);
    if (command.kind === 'entry') return fill(command, text);
    setHeard(undefined);
    setError(command.kind === 'refused' ? refusal(command) : tr('"{0}" kayıt olarak anlaşılamadı.', text));
  };

  const run = (action: Promise<unknown>, done: () => void) => {
    setBusy(true);
    setError(undefined);
    action.then(done, (e: Error) => { setBusy(false); setError(e.message); });
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const effectiveAt = `${date}T${time}:00+03:00`;
    let entry: Entry;
    if (type === 'meal') {
      if (estimating) return setError(tr('Önce tahmini forma yazın veya tahmini kapatın.'));
      const amount = carbs.trim() ? parseNumber(carbs) : undefined;
      if (!mealName.trim()) return setError(tr('Ne yendiğini yazın.'));
      if (Number.isNaN(amount)) return setError(tr('Karbonhidratı sayı olarak yazın, örneğin 45 veya 12,5. Bilmiyorsanız boş bırakın.'));
      entry = { type, effectiveAt, mealName, carbsG: amount };
    } else if (type === 'fingerstick') {
      const amount = parseNumber(glucose);
      if (Number.isNaN(amount)) return setError(tr('Şekeri sayı olarak yazın, örneğin 112.'));
      entry = { type, effectiveAt, glucoseMgDl: amount };
    } else {
      const amount = parseNumber(units);
      if (Number.isNaN(amount)) return setError(tr('Dozu sayı olarak yazın, örneğin 2,5.'));
      entry = { type, effectiveAt, units: amount, delivery: delivery === 'bolus' ? undefined : delivery };
    }
    if (Date.parse(effectiveAt) > Date.parse(now)) return setError(tr('Kayıt zamanı {0} ({1}) sonra olamaz.', personal ? tr('şu andan') : tr('örnek saatten'), formatTime(now)));
    run(saveEntry(id, entry), () => onSaved(id, date));
  };

  return (
    <dialog ref={ref} onClose={onClose} aria-labelledby="entry-title">
      <div className="sheet-top">
        <button type="button" className="square" aria-label={tr('Vazgeç')} onClick={onClose}><Icon name="close" /></button>
        <h2 id="entry-title">{event ? tr('Kaydı düzelt') : tr('Kayıt ekle')}</h2>
      </div>
      <Whose />
      {!personal && <p className="banner">{tr('Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.')}</p>}
      {heard && (
        <div role="status" className="banner heard-note">
          <p>{tr('Söylenen: "{0}"', heard.text)}</p>
          <p><strong>{heard.read}</strong></p>
        </div>
      )}
      {!event && <Dictate label={tr('Sesle doldur')} onText={dictated} />}
      <form onSubmit={submit} onChange={() => setHeard(undefined)}>
        {!event && (
          <div className="segments" role="group" aria-label={tr('Eklenecek kayıt')}>
            {types.map(([key, label]) => (
              <button key={key} type="button" aria-pressed={type === key} onClick={() => { setType(key); setError(undefined); setHeard(undefined); }}>
                {label}
              </button>
            ))}
          </div>
        )}
        {type === 'meal' && (
          <>
            <div className="amount" style={{ '--mark': 'var(--meal)' } as CSSProperties}>
              <label>{tr('Karbonhidrat (g)')}<input value={carbs} inputMode="decimal" autoComplete="off" aria-describedby="carbs-hint" onChange={(e) => {
                setCarbs(e.target.value);
                if (!estimated?.test) setEstimated(undefined);
              }} /></label>
              <p id="carbs-hint" className="meta">{tr('Bilmiyorsanız boş bırakın; sıfır değil "bilinmiyor" yazılır.')}</p>
              {estimated && (
                <p className="banner" role="status">
                  {estimated.test && <strong>{tr('Test verisi, gerçek öğün değil.')}{' '}</strong>}
                  {tr('Tahmin yazıldı: {0}–{1} g arası olabilir. Kaydetmeden önce kontrol edip düzeltin.', estimated.low, estimated.high)}
                </p>
              )}
            </div>
            {estimating
              ? <MealEstimate chosen={picks} frequent={frequent} onClose={() => setEstimating(false)} onUse={(total, next, test) => {
                  setCarbs(String(total.carbs));
                  if (!mealName.trim() || mealName.trim() === mealNameOf(picks)) setMealName(mealNameOf(next));
                  setPicks(next);
                  setEstimated({ ...total, test });
                  setEstimating(false);
                }} />
              : <button type="button" className="with-icon" onClick={() => setEstimating(true)}><Icon name="camera" />{' '}{picks.length ? tr('Seçilen yiyecekleri düzelt') : tr('Yiyecek seç, karbonhidratı hesapla')}</button>}
            <label>{tr('Ne yendi?')}<input value={mealName} maxLength={100} required onChange={(e) => setMealName(e.target.value)} /></label>
            {!event && (
              <div className="chips" role="group" aria-label={tr('Öğün adı')}>
                {MEAL_TIMES().map((name) => <button key={name} type="button" aria-pressed={mealName === name} onClick={() => setMealName(name)}>{name}</button>)}
              </div>
            )}
            {suggests && frequent.length > 0 && (
              <div className="frequent">
                <h3>{tr('Sık yenenler')}</h3>
                <p className="meta">{tr('Dokununca adı ve en son yazdığınız karbonhidrat dolar. Bugünkü miktar farklıysa düzeltin.')}</p>
                <div className="chips">
                  {frequent.map((m) => (
                    <button key={m.name} type="button" aria-pressed={mealName === m.name} onClick={() => {
                      setMealName(m.name);
                      setCarbs(m.carbsG === undefined ? '' : formatNumber(m.carbsG));
                      setEstimated(undefined);
                      setPicks([]);
                      setEstimating(false);
                    }}>{m.name} <span className="meta">{m.carbsG === undefined ? tr('miktar yok') : `${formatNumber(m.carbsG)} g`}</span></button>
                  ))}
                </div>
              </div>
            )}
          </>
        )}
        {type === 'fingerstick' && (
          <div className="amount" style={{ '--mark': 'var(--glucose)' } as CSSProperties}>
            <label>{tr('Parmak ucu şekeri (mg/dL)')}<input value={glucose} inputMode="numeric" autoComplete="off" required onChange={(e) => setGlucose(e.target.value)} /></label>
          </div>
        )}
        {type === 'insulin' && (
          <>
          <div className="segments" role="group" aria-label={tr('İnsülin türü')}>
            {INSULIN_KINDS().map(([key, label]) => <button key={key} type="button" aria-pressed={delivery === key} onClick={() => setDelivery(key)}>{label}</button>)}
          </div>
          <div className="amount" style={{ '--mark': delivery === 'bolus' ? 'var(--insulin)' : 'var(--insulin-basal)' } as CSSProperties}>
            <label>{tr('Verilen doz (ünite)')}<input value={units} inputMode="decimal" autoComplete="off" required aria-describedby="units-hint" onChange={(e) => setUnits(e.target.value)} /></label>
            <p id="units-hint" className="meta">
              {delivery === 'bolus' ? tr('Öğün veya düzeltme için kalemle ya da enjektörle verilen doz. Pompanın verdiği dozu yazmayın.')
                : tr('Günde bir veya iki kez yapılan bazal insülin. Günün toplamına girer; doz hesabında etkisi süren insülin sayılmaz.')}
            </p>
          </div>
          </>
        )}
        <When date={date} time={time} now={now} onChange={(d, t) => { setDate(d); setTime(t); }} />
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{whose === undefined ? tr('Kaydet') : tr('{0} için kaydet', whose)}</button>
      </form>
      {event && (asking ? (
        <section className="banner" aria-label={tr('Silme onayı')}>
          <p>{tr('Bu kayıt kalıcı olarak silinir ve geri alınamaz.')}</p>
          <button disabled={busy} onClick={() => run(deleteEntry(id), onDeleted)}>{tr('Evet, sil')}</button>{' '}
          <button disabled={busy} onClick={() => setAsking(false)}>{tr('Hayır, kalsın')}</button>
        </section>
      ) : <button disabled={busy} onClick={() => setAsking(true)}>{tr('Kaydı sil')}</button>)}
    </dialog>
  );
}

/** crypto.randomUUID yalnız https ve localhost'ta vardır; aynı biçim elle kurulur. */
export function newId() {
  const b = crypto.getRandomValues(new Uint8Array(16));
  b[6] = (b[6] & 0x0f) | 0x40;
  b[8] = (b[8] & 0x3f) | 0x80;
  return [...b].map((n) => n.toString(16).padStart(2, '0')).join('').replace(/^(.{8})(.{4})(.{4})(.{4})/, '$1-$2-$3-$4-');
}
