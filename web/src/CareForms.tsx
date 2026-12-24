import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { checkExercise, DEFAULT_DAYS, deleteCare, ITEMS, saveCard, saveCare, SITES, TESTS, type Advice, type Card, type CareInput, type CareRecord, type CareView, type Item, type Kind } from './careApi';
import { newId } from './EntryForm';
import { formatNumber, formatTime, parseNumber, turkeyDay } from './format';
import { Icon } from './Icon';

export type FormRequest = { kind: Kind; record?: CareRecord; item?: Item; test?: string } | { kind: 'card' } | { kind: 'check' };

const TITLES: Record<FormRequest['kind'], string> = {
  change: 'Değişim kaydet', ketone: 'Keton ölçümü', exercise: 'Egzersiz kaydet', checkup: 'Kontrol kaydet', supply: 'Malzeme', card: 'Acil durum kartı', check: 'Egzersiz öncesi kontrol',
};

export function Sheet({ title, onClose, children }: { title: string; onClose: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null);
  // jsdom showModal'ı desteklemez.
  useEffect(() => {
    const dialog = ref.current!;
    if (dialog.showModal) dialog.showModal();
    else dialog.setAttribute('open', '');
  }, []);
  return (
    <dialog ref={ref} onClose={onClose} aria-labelledby="care-form-title">
      <div className="sheet-top">
        <button type="button" className="square" aria-label="Kapat" onClick={onClose}><Icon name="close" /></button>
        <h2 id="care-form-title">{title}</h2>
      </div>
      {children}
    </dialog>
  );
}

interface FormProps { view: CareView; personal: boolean; onClose: () => void; onDone: (notice: string) => void }

export function CareForm({ request, ...props }: FormProps & { request: FormRequest }) {
  const title = 'record' in request && request.record && request.kind !== 'supply' ? 'Kaydı düzelt' : TITLES[request.kind];
  return (
    <Sheet title={title} onClose={props.onClose}>
      {!props.personal && request.kind !== 'check' && <p className="banner">Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.</p>}
      {request.kind === 'card' ? <CardForm {...props} /> : request.kind === 'check' ? <Check /> : <RecordForm {...props} request={request} />}
    </Sheet>
  );
}

/** Kaydetme, hata ve bekleme durumu. */
export function useRun() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const run = (action: Promise<unknown>, done: () => void) => {
    setBusy(true);
    setError(undefined);
    action.then(done, (e: Error) => { setBusy(false); setError(e.message); });
  };
  return { busy, error, setError, run };
}

function RecordForm({ request, view, personal, onDone }: FormProps & { request: Extract<FormRequest, { kind: Kind }> }) {
  const { kind, record } = request;
  const now = personal ? new Date().toISOString() : view.now;
  const [id] = useState(() => record?.id ?? newId());
  const lastDays = (item: Item) => view.records.find((r) => r.kind === 'change' && r.item === item)?.lastsDays ?? DEFAULT_DAYS[item];
  const every = (test: string) => view.checkups.find((c) => c.test === test)!.everyMonths;
  const firstItem = record?.item ?? request.item ?? (kind === 'supply' ? '' : 'set');
  const firstTest = record?.test ?? request.test ?? 'hba1c';
  const [item, setItem] = useState<Item | ''>(firstItem);
  const [days, setDays] = useState(String(record?.lastsDays ?? (firstItem ? lastDays(firstItem) : '')));
  const [site, setSite] = useState(record?.site ?? '');
  const [ketone, setKetone] = useState(record?.ketoneMmolL === undefined ? '' : formatNumber(record.ketoneMmolL));
  const [vomiting, setVomiting] = useState(record?.vomiting ?? false);
  const [name, setName] = useState(record?.name ?? '');
  const [minutes, setMinutes] = useState(String(record?.minutes ?? ''));
  const [test, setTest] = useState(firstTest);
  const [months, setMonths] = useState(String(record?.everyMonths ?? every(firstTest)));
  const [value, setValue] = useState(record?.valuePercent === undefined ? '' : formatNumber(record.valuePercent));
  // Stok düzenlenince sayım bugünden başlar; bu yüzden eski sayı değil kalan adet gösterilir.
  const [count, setCount] = useState(String(view.supplies.find((s) => s.recordId === record?.id)?.remaining ?? ''));
  const [expires, setExpires] = useState(record?.expires ?? '');
  const at = kind === 'supply' ? now : record?.at ?? now;
  const [date, setDate] = useState(turkeyDay(at));
  const [time, setTime] = useState(formatTime(at));
  const { busy, error, setError, run } = useRun();
  const onBody = item === 'sensor' || item === 'set';

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const base = { kind, at: kind === 'supply' ? now : `${date}T${time}:00+03:00` };
    if (Date.parse(base.at) > Date.parse(now)) return setError('Kayıt zamanı gelecekte olamaz.');
    let input: CareInput;
    let notice: string;
    if (kind === 'change') {
      input = { ...base, item: item as Item, lastsDays: parseNumber(days), site: onBody && site ? site : undefined };
      notice = `${ITEMS[item as Item]} değişimi kaydedildi.`;
    } else if (kind === 'ketone') {
      input = { ...base, ketoneMmolL: parseNumber(ketone), vomiting: vomiting || undefined };
      notice = 'Keton kaydedildi. Yapılacaklar aşağıda.';
    } else if (kind === 'exercise') {
      input = { ...base, name, minutes: parseNumber(minutes) };
      notice = 'Egzersiz kaydedildi.';
    } else if (kind === 'checkup') {
      input = { ...base, test, everyMonths: parseNumber(months), valuePercent: test === 'hba1c' && value.trim() ? parseNumber(value) : undefined };
      notice = `${TESTS[test]} kontrolü kaydedildi.`;
    } else {
      input = { ...base, name, item: item || undefined, count: parseNumber(count), expires: expires || undefined };
      notice = 'Malzeme kaydedildi.';
    }
    if (Object.values(input).some((v) => Number.isNaN(v))) return setError('Sayıları rakamla yazın, örneğin 3 veya 0,8.');
    run(saveCare(id, input), () => onDone(notice));
  };

  return (
    <>
      <form onSubmit={submit}>
        {(kind === 'change' || kind === 'supply') && (
          <label>{kind === 'change' ? 'Değişen parça' : 'Hangi parçanın stoğu?'}
            <select value={item} onChange={(e) => { const next = e.target.value as Item | ''; setItem(next); if (next && kind === 'change') setDays(String(lastDays(next))); }}>
              {kind === 'supply' && <option value="">Diğer (elle sayılır)</option>}
              {Object.entries(ITEMS).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
            </select>
          </label>
        )}
        {kind === 'change' && (
          <>
            {onBody && (
              <label>Takıldığı yer
                <select value={site} onChange={(e) => setSite(e.target.value)}>
                  <option value="">Yazılmadı</option>
                  {Object.entries(SITES).map(([key, label]) => <option key={key} value={key}>{label}{key === view.nextSite ? ' (en uzun süredir dinlenen)' : ''}</option>)}
                </select>
              </label>
            )}
            <label>Kaç gün kullanılacak?<input value={days} inputMode="numeric" required aria-describedby="days-hint" onChange={(e) => setDays(e.target.value)} /></label>
            <p id="days-hint" className="meta">Cihazın kılavuzundaki süreyi yazın; model değişirse süre de değişir.</p>
          </>
        )}
        {kind === 'ketone' && (
          <>
            <label>Kandaki keton (mmol/L)<input value={ketone} inputMode="decimal" autoComplete="off" required onChange={(e) => setKetone(e.target.value)} /></label>
            <label className="tick"><input type="checkbox" checked={vomiting} onChange={(e) => setVomiting(e.target.checked)} />Kusma var</label>
          </>
        )}
        {(kind === 'exercise' || kind === 'supply') && (
          <label>{kind === 'exercise' ? 'Ne yapıldı?' : 'Malzemenin adı'}<input value={name} maxLength={100} required onChange={(e) => setName(e.target.value)} /></label>
        )}
        {kind === 'exercise' && <label>Süre (dakika)<input value={minutes} inputMode="numeric" required onChange={(e) => setMinutes(e.target.value)} /></label>}
        {kind === 'checkup' && (
          <>
            <label>Kontrol
              <select value={test} onChange={(e) => { setTest(e.target.value); setMonths(String(every(e.target.value))); }}>
                {Object.entries(TESTS).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
              </select>
            </label>
            {test === 'hba1c' && <label>Sonuç (%)<input value={value} inputMode="decimal" autoComplete="off" onChange={(e) => setValue(e.target.value)} /></label>}
            <label>Kaç ayda bir?<input value={months} inputMode="numeric" required onChange={(e) => setMonths(e.target.value)} /></label>
          </>
        )}
        {kind === 'supply' && (
          <div className="when">
            <label>Şu an kaç adet var?<input value={count} inputMode="numeric" required onChange={(e) => setCount(e.target.value)} /></label>
            <label>Son kullanma tarihi<input type="date" value={expires} onChange={(e) => setExpires(e.target.value)} /></label>
          </div>
        )}
        {kind === 'supply' && item && <p className="meta">Bundan sonra kaydettiğiniz her {ITEMS[item].toLocaleLowerCase('tr')} değişimi stoktan bir adet düşer.</p>}
        {kind !== 'supply' && (
          <div className="when">
            <label>Tarih<input type="date" value={date} max={turkeyDay(now)} required onChange={(e) => setDate(e.target.value)} /></label>
            <label>{kind === 'exercise' ? 'Başlangıç saati' : 'Saat'}<input type="time" value={time} required onChange={(e) => setTime(e.target.value)} /></label>
          </div>
        )}
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>Kaydet</button>
      </form>
      {record && <Remove busy={busy} remove={() => run(deleteCare(id), () => onDone('Kayıt silindi.'))} />}
    </>
  );
}

function Remove({ busy, remove }: { busy: boolean; remove: () => void }) {
  const [asking, setAsking] = useState(false);
  if (!asking) return <button disabled={busy} onClick={() => setAsking(true)}>Kaydı sil</button>;
  return (
    <section className="banner" aria-label="Silme onayı">
      <p>Bu kayıt kalıcı olarak silinir ve geri alınamaz.</p>
      <button disabled={busy} onClick={remove}>Evet, sil</button>
      <button disabled={busy} onClick={() => setAsking(false)}>Hayır, kalsın</button>
    </section>
  );
}

const CONTACTS = [0, 1, 2];

function CardForm({ view, onDone }: FormProps) {
  const card = view.card.card ?? {};
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const text = (key: string) => String(data.get(key) ?? '').trim() || undefined;
    const weight = text('weight');
    const weightKg = weight === undefined ? undefined : parseNumber(weight);
    if (Number.isNaN(weightKg)) return setError('Kiloyu sayı olarak yazın, örneğin 27,5.');
    const contacts = CONTACTS.map((i) => ({ name: text(`contact${i}`), phone: text(`phone${i}`) })).filter((c) => c.name || c.phone);
    if (contacts.some((c) => !c.name || !c.phone)) return setError('Aranacak her kişi için hem ad hem telefon yazın.');
    // Bu ekranın göstermediği dördüncü ve beşinci kişi silinmez.
    const others = card.contacts?.slice(CONTACTS.length) ?? [];
    const next: Card = {
      name: text('name'), weightKg, devices: text('devices'), glucagon: text('glucagon'), notes: text('notes'),
      contacts: [...(contacts as { name: string; phone: string }[]), ...others],
    };
    run(saveCard(next), () => onDone('Acil durum kartı kaydedildi.'));
  };
  return (
    <form onSubmit={submit}>
      <label>Çocuğun adı<input name="name" defaultValue={card.name} maxLength={100} /></label>
      <label>Kilo (kg)<input name="weight" inputMode="decimal" defaultValue={card.weightKg === undefined ? '' : formatNumber(card.weightKg)} aria-describedby="weight-hint" /></label>
      <p id="weight-hint" className="meta">Düşük şekerde verilecek şeker miktarı buna göre yazılır. Kilo değişince güncelleyin.</p>
      <label>Üzerindeki cihazlar<input name="devices" defaultValue={card.devices} maxLength={500} /></label>
      <label>Glukagon nerede, ne kadar?<input name="glucagon" defaultValue={card.glucagon} maxLength={500} /></label>
      {CONTACTS.map((i) => (
        <div key={i} className="when">
          <label>{i + 1}. aranacak kişi<input name={`contact${i}`} defaultValue={card.contacts?.[i]?.name} maxLength={100} /></label>
          <label>Telefonu<input name={`phone${i}`} type="tel" defaultValue={card.contacts?.[i]?.phone} maxLength={25} /></label>
        </div>
      ))}
      <label>Not<input name="notes" defaultValue={card.notes} maxLength={500} /></label>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>Kaydet</button>
    </form>
  );
}

function Check() {
  const [advice, setAdvice] = useState<Advice>();
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const glucoseMgDl = parseNumber(String(data.get('glucose')));
    const ketone = String(data.get('ketone')).trim();
    const ketoneMmolL = ketone ? parseNumber(ketone) : undefined;
    setAdvice(undefined);
    if (Number.isNaN(glucoseMgDl) || Number.isNaN(ketoneMmolL)) return setError('Değerleri sayı olarak yazın.');
    setError(undefined);
    setBusy(true);
    checkExercise({ glucoseMgDl, ketoneMmolL, falling: data.has('falling'), severeLow: data.has('severeLow'), loop: data.has('loop') })
      .then(setAdvice, (e: Error) => setError(e.message)).finally(() => setBusy(false));
  };
  return (
    <>
      {/* Değer değişince eski yanıt yeni duruma aitmiş gibi kalmaz. */}
      <form onSubmit={submit} onChange={() => setAdvice(undefined)}>
        <label>Şu anki şeker (mg/dL)<input name="glucose" inputMode="numeric" autoComplete="off" required /></label>
        <label>Keton (mmol/L), ölçüldüyse<input name="ketone" inputMode="decimal" autoComplete="off" /></label>
        <label className="tick"><input type="checkbox" name="falling" />Şeker düşüyor (ok aşağı)</label>
        <label className="tick"><input type="checkbox" name="loop" />Pompa otomatik modda</label>
        <label className="tick"><input type="checkbox" name="severeLow" />Son 24 saatte ağır düşük şeker oldu</label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>Kontrol et</button>
      </form>
      {advice && <div role="status"><AdviceBox advice={advice} /></div>}
    </>
  );
}

export const AdviceBox = ({ advice }: { advice: Advice }) => (
  <div className={`advice ${advice.level}`}>
    <h3>{advice.title}</h3>
    <ul>{advice.steps.map((step) => <li key={step}>{step}</li>)}</ul>
  </div>
);
