import { useState, type FormEvent } from 'react';
import { checkExercise, DEFAULT_DAYS, deleteCare, ITEMS, moveSupply, PLACES, ROLES, saveCard, saveCare, SITES, TESTS, type Advice, type Card, type CareInput, type CareRecord, type CareView, type Item, type Kind, type Place, type Role } from './careApi';
import { Remove, Sheet, useRun } from './careParts';
import { TextForm, TripForm } from './DailyForms';
import { newId } from './EntryForm';
import { When } from './When';
import { formatNumber, formatTime, parseNumber, turkeyDay } from './format';
import { language, tr } from './i18n';

export type FormRequest = { kind: Kind; record?: CareRecord; item?: Item; test?: string } | { kind: 'card' } | { kind: 'check' };

const TITLES = (): Record<FormRequest['kind'], string> => ({
  change: tr('Değişim kaydet'), ketone: tr('Keton ölçümü'), exercise: tr('Egzersiz kaydet'), checkup: tr('Kontrol kaydet'), supply: tr('Malzeme'), card: tr('Acil durum kartı'), sleep: tr('Uyku kaydet'), note: tr('Beni zorlayan'), question: tr('Doktora sorum'), trip: tr('Seyahat'), medicine: tr('İlaç kaydet'), hypo: tr('Düşük şeker belirtisi'), check: tr('Egzersiz öncesi kontrol'),
});

export interface FormProps { view: CareView; personal: boolean; onClose: () => void; onDone: (notice: string) => void }

export function CareForm({ request, ...props }: FormProps & { request: FormRequest }) {
  const title = 'record' in request && request.record && request.kind !== 'supply' ? tr('Kaydı düzelt') : TITLES()[request.kind];
  return (
    <Sheet title={title} onClose={props.onClose}>
      {!props.personal && request.kind !== 'check' && <p className="banner">{tr('Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.')}</p>}
      {request.kind === 'card' ? <CardForm {...props} /> : request.kind === 'check' ? <Check />
        : request.kind === 'note' || request.kind === 'question' ? <TextForm {...props} kind={request.kind} record={request.record} />
        : request.kind === 'trip' ? <TripForm {...props} record={request.record} /> : <RecordForm {...props} request={request} />}
    </Sheet>
  );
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
  const [text, setText] = useState(record?.text ?? '');
  const [severe, setSevere] = useState(record?.severe ?? false);
  const [minutes, setMinutes] = useState(String(record?.minutes ?? ''));
  const [test, setTest] = useState(firstTest);
  const [months, setMonths] = useState(String(record?.everyMonths ?? every(firstTest)));
  const [value, setValue] = useState(record?.valuePercent === undefined ? '' : formatNumber(record.valuePercent));
  // Stok düzenlenince sayım bugünden başlar; bu yüzden eski sayı değil kalan adet gösterilir.
  const [count, setCount] = useState(String(view.supplies.find((s) => s.recordId === record?.id)?.remaining ?? ''));
  const [expires, setExpires] = useState(record?.expires ?? '');
  const [place, setPlace] = useState<Place | ''>(record?.place ?? (kind === 'supply' ? 'home' : ''));
  const at = kind === 'supply' ? now : record?.at ?? now;
  const [date, setDate] = useState(turkeyDay(at));
  const [time, setTime] = useState(formatTime(at));
  const { busy, error, setError, run } = useRun();
  const medicines = [...new Set(view.records.filter((r) => r.kind === 'medicine').map((r) => r.name!))].slice(0, 4);
  const onBody = item === 'sensor' || item === 'set';

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const base = { kind, at: kind === 'supply' ? now : `${date}T${time}:00+03:00` };
    if (Date.parse(base.at) > Date.parse(now)) return setError(tr('Kayıt zamanı gelecekte olamaz.'));
    let input: CareInput;
    let notice: string;
    if (kind === 'change') {
      input = { ...base, item: item as Item, lastsDays: parseNumber(days), site: onBody && site ? site : undefined, place: place || undefined };
      notice = tr('{0} değişimi kaydedildi.', ITEMS()[item as Item]);
    } else if (kind === 'ketone') {
      input = { ...base, ketoneMmolL: parseNumber(ketone), vomiting: vomiting || undefined };
      notice = tr('Keton kaydedildi. Yapılacaklar aşağıda.');
    } else if (kind === 'exercise') {
      input = { ...base, name, minutes: parseNumber(minutes) };
      notice = tr('Egzersiz kaydedildi.');
    } else if (kind === 'medicine') {
      input = { ...base, name, text: text.trim() || undefined };
      notice = tr('İlaç kaydedildi.');
    } else if (kind === 'hypo') {
      input = { ...base, severe: severe || undefined, text: text.trim() || undefined };
      notice = tr('Düşük şeker belirtisi kaydedildi.');
    } else if (kind === 'checkup') {
      input = { ...base, test, everyMonths: parseNumber(months), valuePercent: test === 'hba1c' && value.trim() ? parseNumber(value) : undefined };
      notice = tr('{0} kontrolü kaydedildi.', TESTS()[test]);
    } else {
      input = { ...base, name, item: item || undefined, count: parseNumber(count), expires: expires || undefined, place: place || undefined };
      notice = tr('Malzeme kaydedildi.');
    }
    if (Object.values(input).some((v) => Number.isNaN(v))) return setError(tr('Sayıları rakamla yazın, örneğin 3 veya 0,8.'));
    run(saveCare(id, input), () => onDone(notice));
  };

  return (
    <>
      <form onSubmit={submit}>
        {(kind === 'change' || kind === 'supply') && (
          <label>{kind === 'change' ? tr('Değişen parça') : tr('Hangi parçanın stoğu?')}
            <select value={item} onChange={(e) => { const next = e.target.value as Item | ''; setItem(next); if (next && kind === 'change') setDays(String(lastDays(next))); }}>
              {kind === 'supply' && <option value="">{tr('Diğer (elle sayılır)')}</option>}
              {Object.entries(ITEMS()).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
            </select>
          </label>
        )}
        {kind === 'change' && (
          <>
            {onBody && (
              <label>{tr('Takıldığı yer')}
                <select value={site} onChange={(e) => setSite(e.target.value)}>
                  <option value="">{tr('Yazılmadı')}</option>
                  {Object.entries(SITES()).map(([key, label]) => <option key={key} value={key}>{label}{key === view.nextSite ? tr(' (en uzun süredir dinlenen)') : ''}</option>)}
                </select>
              </label>
            )}
            <label>{tr('Kaç gün kullanılacak?')}<input value={days} inputMode="numeric" required aria-describedby="days-hint" onChange={(e) => setDays(e.target.value)} /></label>
            <p id="days-hint" className="meta">{tr('Cihazın kılavuzundaki süreyi yazın; model değişirse süre de değişir.')}</p>
            {view.supplies.some((s) => s.item === item) && (
              <label>{tr('Parça nereden alındı?')}
                <select value={place} onChange={(e) => setPlace(e.target.value as Place | '')}>
                  <option value="">{tr('Yazılmadı (önce evdekinden düşer)')}</option>
                  {Object.entries(PLACES()).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
                </select>
              </label>
            )}
          </>
        )}
        {kind === 'ketone' && (
          <>
            <label>{tr('Kandaki keton (mmol/L)')}<input value={ketone} inputMode="decimal" autoComplete="off" required onChange={(e) => setKetone(e.target.value)} /></label>
            <label className="tick"><input type="checkbox" checked={vomiting} onChange={(e) => setVomiting(e.target.checked)} />{tr('Kusma var')}</label>
          </>
        )}
        {kind === 'hypo' && (
          <>
            <p className="banner">{tr('Şeker şu an düşükse kaydı sonraya bırakın, önce düşüğü düzeltin.')}</p>
            <label className="tick"><input type="checkbox" checked={severe} onChange={(e) => setSevere(e.target.checked)} />{tr('Bilinç kaybı veya nöbet oldu ya da başkasının yardımı gerekti')}</label>
          </>
        )}
        {(kind === 'exercise' || kind === 'supply' || kind === 'medicine') && (
          <label>{kind === 'exercise' ? tr('Ne yapıldı?') : kind === 'medicine' ? tr('İlacın adı') : tr('Malzemenin adı')}<input value={name} maxLength={100} required onChange={(e) => setName(e.target.value)} /></label>
        )}
        {kind === 'medicine' && !record && medicines.length > 0 && (
          <div className="chips" role="group" aria-label={tr('Önceki ilaçlar')}>
            {medicines.map((m) => <button key={m} type="button" aria-pressed={name === m} onClick={() => setName(m)}>{m}</button>)}
          </div>
        )}
        {(kind === 'medicine' || kind === 'hypo') && (
          <label>{kind === 'hypo' ? tr('Belirtiler ve yapılanlar (isteğe bağlı)') : tr('Not (isteğe bağlı)')}<input value={text} maxLength={500} onChange={(e) => setText(e.target.value)} /></label>
        )}
        {kind === 'medicine' && <p className="meta">{tr('İnsülini buraya değil İnsülin kaydına yazın; buradaki kayıt doz hesabına katılmaz.')}</p>}
        {kind === 'hypo' && <p className="meta">{tr('Ölçtüğünüz değeri ayrıca Şeker kaydı olarak ekleyin.')}</p>}
        {kind === 'exercise' && <label>{tr('Süre (dakika)')}<input value={minutes} inputMode="numeric" required onChange={(e) => setMinutes(e.target.value)} /></label>}
        {kind === 'checkup' && (
          <>
            <label>{tr('Kontrol')}
              <select value={test} onChange={(e) => { setTest(e.target.value); setMonths(String(every(e.target.value))); }}>
                {Object.entries(TESTS()).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
              </select>
            </label>
            {test === 'hba1c' && <label>{tr('Sonuç (%)')}<input value={value} inputMode="decimal" autoComplete="off" onChange={(e) => setValue(e.target.value)} /></label>}
            <label>{tr('Kaç ayda bir?')}<input value={months} inputMode="numeric" required onChange={(e) => setMonths(e.target.value)} /></label>
          </>
        )}
        {kind === 'supply' && (
          <label>{tr('Nerede duruyor?')}
            <select value={place} onChange={(e) => setPlace(e.target.value as Place)}>
              {Object.entries(PLACES()).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
            </select>
          </label>
        )}
        {kind === 'supply' && (
          <div className="when">
            <label>{tr('Şu an kaç adet var?')}<input value={count} inputMode="numeric" required onChange={(e) => setCount(e.target.value)} /></label>
            <label>{tr('Son kullanma tarihi')}<input type="date" value={expires} onChange={(e) => setExpires(e.target.value)} /></label>
          </div>
        )}
        {kind === 'supply' && item && <p className="meta">{tr('Bundan sonra kaydettiğiniz her {0} değişimi tek bir kutudan bir adet düşer. Ev, okul ve çantadakini ayrı ayrı ekleyin; aynı kutuyu iki yere yazmayın.', ITEMS()[item].toLocaleLowerCase(language()))}</p>}
        {kind !== 'supply' && (
          <When date={date} time={time} now={now} label={kind === 'exercise' ? tr('Başlangıç saati') : tr('Saat')} onChange={(d, t) => { setDate(d); setTime(t); }} />
        )}
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
      </form>
      {record && kind === 'supply' && <MoveForm record={record} left={view.supplies.find((s) => s.recordId === record.id)?.remaining ?? 0} onDone={onDone} />}
      {record && <Remove busy={busy} remove={() => run(deleteCare(id), () => onDone(tr('Kayıt silindi.')))} />}
    </>
  );
}

/** Kutunun bir bölümünü başka yere geçirir; toplam değişmez. */
function MoveForm({ record, left, onDone }: { record: CareRecord; left: number; onDone: (notice: string) => void }) {
  const from = record.place ?? 'home';
  const places = (Object.keys(PLACES()) as Place[]).filter((p) => p !== from);
  const [id] = useState(newId);
  const [to, setTo] = useState(places[0]);
  const [count, setCount] = useState('1');
  const { busy, error, setError, run } = useRun();
  if (left < 1) return null;
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const amount = parseNumber(count);
    if (!Number.isInteger(amount) || amount < 1 || amount > left) return setError(tr('1 ile {0} arasında bir adet yazın.', left));
    run(moveSupply(record.id, id, to, amount), () => onDone(tr('{0} adet taşındı: {1} → {2}.', amount, PLACES()[from], PLACES()[to])));
  };
  return (
    <form onSubmit={submit} aria-label={tr('Başka yere taşı')}>
      <h3>{tr('Başka yere taşı')}</h3>
      <div className="when">
        <label>{tr('Kaç adet?')}<input value={count} inputMode="numeric" required onChange={(e) => setCount(e.target.value)} /></label>
        <label>{tr('Nereye?')}<select value={to} onChange={(e) => setTo(e.target.value as Place)}>{places.map((p) => <option key={p} value={p}>{PLACES()[p]}</option>)}</select></label>
      </div>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" disabled={busy}>{tr('Taşı')}</button>
    </form>
  );
}

const CONTACTS = [0, 1, 2, 3, 4];

function CardForm({ view, onDone }: FormProps) {
  const card = view.card.card ?? {};
  const { busy, error, setError, run } = useRun();
  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const text = (key: string) => String(data.get(key) ?? '').trim() || undefined;
    const weight = text('weight');
    const weightKg = weight === undefined ? undefined : parseNumber(weight);
    if (Number.isNaN(weightKg)) return setError(tr('Kiloyu sayı olarak yazın, örneğin 27,5.'));
    const contacts = CONTACTS.map((i) => ({ name: text(`contact${i}`), phone: text(`phone${i}`), role: text(`role${i}`) as Role | undefined })).filter((c) => c.name || c.phone);
    if (contacts.some((c) => !c.name || !c.phone)) return setError(tr('Aranacak her kişi için hem ad hem telefon yazın.'));
    const next: Card = {
      name: text('name'), weightKg, devices: text('devices'), glucagon: text('glucagon'), notes: text('notes'),
      contacts: contacts as Card['contacts'], supplies: text('supplies'), approvedOn: text('approvedOn'), approvedBy: text('approvedBy'), validUntil: text('validUntil'),
    };
    run(saveCard(next), () => onDone(tr('Acil durum kartı kaydedildi.')));
  };
  return (
    <form onSubmit={submit}>
      <label>{tr('Çocuğun adı')}<input name="name" defaultValue={card.name} maxLength={100} /></label>
      <label>{tr('Kilo (kg)')}<input name="weight" inputMode="decimal" defaultValue={card.weightKg === undefined ? '' : formatNumber(card.weightKg)} aria-describedby="weight-hint" /></label>
      <p id="weight-hint" className="meta">{tr('Düşük şekerde verilecek şeker miktarı buna göre yazılır. Kilo değişince güncelleyin.')}</p>
      <label>{tr('Üzerindeki cihazlar')}<input name="devices" defaultValue={card.devices} maxLength={500} /></label>
      <label>{tr('Glukagon nerede, ne kadar?')}<input name="glucagon" defaultValue={card.glucagon} maxLength={500} /></label>
      <label>{tr('Malzeme nerede?')}<input name="supplies" defaultValue={card.supplies} maxLength={500} /></label>
      {CONTACTS.map((i) => (
        <div key={i} className="when">
          <label>{tr('{0}. aranacak kişi', i + 1)}<input name={`contact${i}`} defaultValue={card.contacts?.[i]?.name} maxLength={100} /></label>
          <label>{tr('Telefonu')}<input name={`phone${i}`} type="tel" defaultValue={card.contacts?.[i]?.phone} maxLength={25} /></label>
          <label>{tr('Görevi')}
            <select name={`role${i}`} defaultValue={card.contacts?.[i]?.role ?? ''}>
              <option value="">{tr('Yazılmadı')}</option>
              {Object.entries(ROLES()).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
            </select>
          </label>
        </div>
      ))}
      <label>{tr('Not')}<input name="notes" defaultValue={card.notes} maxLength={500} aria-describedby="notes-hint" /></label>
      <p id="notes-hint" className="meta">{tr('Kartı okul da görür. Engellilik raporu, sigorta ve aile notları karta kendiliğinden eklenmez; buraya da yazmayın.')}</p>
      <label>{tr('Klinik planını kim onayladı?')}<input name="approvedBy" defaultValue={card.approvedBy} maxLength={100} /></label>
      <div className="when">
        <label>{tr('Onay tarihi')}<input name="approvedOn" type="date" defaultValue={card.approvedOn} max={view.now.slice(0, 10)} /></label>
        <label>{tr('Geçerlilik sonu')}<input name="validUntil" type="date" defaultValue={card.validUntil} /></label>
      </div>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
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
    if (Number.isNaN(glucoseMgDl) || Number.isNaN(ketoneMmolL)) return setError(tr('Değerleri sayı olarak yazın.'));
    setError(undefined);
    setBusy(true);
    checkExercise({ glucoseMgDl, ketoneMmolL, falling: data.has('falling'), severeLow: data.has('severeLow'), loop: data.has('loop') })
      .then(setAdvice, (e: Error) => setError(e.message)).finally(() => setBusy(false));
  };
  return (
    <>
      {/* Değer değişince eski yanıt yeni duruma aitmiş gibi kalmaz. */}
      <form onSubmit={submit} onChange={() => setAdvice(undefined)}>
        <label>{tr('Şu anki şeker (mg/dL)')}<input name="glucose" inputMode="numeric" autoComplete="off" required /></label>
        <label>{tr('Keton (mmol/L), ölçüldüyse')}<input name="ketone" inputMode="decimal" autoComplete="off" /></label>
        <label className="tick"><input type="checkbox" name="falling" />{tr('Şeker düşüyor (ok aşağı)')}</label>
        <label className="tick"><input type="checkbox" name="loop" />{tr('Pompa otomatik modda')}</label>
        <label className="tick"><input type="checkbox" name="severeLow" />{tr('Son 24 saatte ağır düşük şeker oldu')}</label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kontrol et')}</button>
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
