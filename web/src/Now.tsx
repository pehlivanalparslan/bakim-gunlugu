import { useEffect, useRef, useState, type CSSProperties, type FormEvent } from 'react';
import { AiPanel, useAi } from './Ai';
import { askAiNow, askNow, fetchDoseSettings, saveDoseSettings, type DoseEstimate, type DoseSettings, type NowAdvice, type NowQuestion } from './api';
import { Estimate } from './Estimate';
import { Icon } from './Icon';
import { useMay } from './me';
import { formatAge, formatNumber, formatTime, formatUnits, parseNumber } from './format';
import { tr } from './i18n';
import { Whose } from './Whose';

const COLOR: Record<NowAdvice['level'], string> = {
  UNKNOWN: '', VERY_LOW: 'very-low', LOW: 'low', FALLING: 'low', IN_RANGE: 'in-range', HIGH: 'high', VERY_HIGH: 'very-high',
};
/** "Bütün dozlar günlükte" onayı bu kadar sonra düşer. */
const CONFIRMED_FOR = 5 * 60_000;
/** Gösterilen rakamın dayandığı kayıtlar bu aralıkla yeniden sorulur; bundan geç gelen yanıtın rakamı gösterilmez. */
const CHECK_EVERY = 30_000;
/** Denetim yanıtı bu kadar gecikirse rakam kalkar. */
const CHECK_WAIT = 10_000;
/** Bunun üstünde keton sorulur. */
const ASK_KETONES = 250;
const basisOf = (a: NowAdvice) => JSON.stringify([a.basis, a.glucose?.at, a.glucose?.mgDl, a.activeDoses.map((d) => [d.at, d.units])]);
const late = () => tr('Yanıt geç geldiği için doz rakamı gösterilmedi. Yeniden hesaplayın.');
const KETONES = (): [NonNullable<NowQuestion['ketones']>, string][] => [['none', tr('Yok')], ['present', tr('Var')], ['unknown', tr('Ölçmedim')]];

const trendText = (perMinute?: number) =>
  perMinute === undefined ? tr('yönü bilinmiyor') : perMinute <= -2 ? tr('hızlı düşüyor') : perMinute <= -1 ? tr('düşüyor') : perMinute < 1 ? tr('dengeli') : perMinute < 2 ? tr('yükseliyor') : tr('hızlı yükseliyor');

/** Şu anki duruma göre öneri ve kişinin kendi ayarlarıyla doz hesabı. Hesap kaydedilmez, hiçbir cihaza gönderilmez. */
export function NowDialog({ personal, onClose }: { personal: boolean; onClose: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  /** null: henüz girilmemiş, undefined: yükleniyor. */
  const [settings, setSettings] = useState<DoseSettings | null>();
  const [editing, setEditing] = useState(false);
  const [estimating, setEstimating] = useState(false);
  /** Kayıtlardan çıkan, forma taşınan ama henüz kaydedilmemiş değerler. */
  const [draft, setDraft] = useState<DoseEstimate['draft']>();
  const may = useMay();
  const [advice, setAdvice] = useState<NowAdvice>();
  const [calculated, setCalculated] = useState(false);
  const [carbs, setCarbs] = useState('');
  const [complete, setComplete] = useState(false);
  const [ketones, setKetones] = useState<NowQuestion['ketones']>();
  const [error, setError] = useState<string>();
  /** Rakamın neden kalktığı; yeni hesap veya değişiklikte silinir. */
  const [gone, setGone] = useState<string>();
  const [busy, setBusy] = useState(false);
  // Yalnız son sorunun yanıtı gösterilir; girdi değişince bekleyen yanıt da geçersizdir.
  const latest = useRef(0);
  const calculating = useRef(false);
  /** Son yanıttaki dozlar; değiştiyse onay eskimiştir. */
  const doses = useRef<string>(undefined);

  /** Gösterilen yanıtın sorusu ve sorulduğu an; geçerlilik yanıtın gelişinden değil buradan sayılır. */
  const asked = useRef<{ question: NowQuestion; at: number }>({ question: {}, at: 0 });

  const show = (a: NowAdvice, question: NowQuestion, at: number, dose: boolean) => {
    asked.current = { question, at };
    setAdvice(a);
    setCalculated(dose);
    // Gizlenen yanıt saklanmaz ve gönderilmez. "Var" hesabı durdurduğu için kişi değiştirene kadar görünür kalır.
    if (!((a.glucose?.mgDl ?? 0) > ASK_KETONES)) setKetones((k) => (k === 'present' ? k : undefined));
  };
  const ask = (question: NowQuestion, dose: boolean) => {
    const turn = ++latest.current;
    const at = Date.now();
    // Hesabın yanıtı beklenirken durum yenilendi; geç gelecek rakam gösterilmez.
    if (!dose && calculating.current) setGone(late());
    calculating.current = dose;
    setBusy(true);
    setError(undefined);
    setCalculated(false);
    askNow(question).then((a) => {
      if (turn !== latest.current) return;
      const tooLate = personal && dose && !!a.dose && Date.now() - at >= CHECK_EVERY;
      show(a, question, at, dose && !tooLate);
      if (tooLate) setGone(late());
      const next = JSON.stringify(a.activeDoses.map((d) => [d.at, d.units]));
      // Onay tek bir hesap içindir: hesaptan sonra doz verilmiş olabilir.
      if (dose || (doses.current !== undefined && doses.current !== next)) setComplete(false);
      doses.current = next;
    },
      (e: Error) => { if (turn === latest.current) { setAdvice(undefined); setComplete(false); setError(e.message); } })
      .finally(() => { if (turn === latest.current) { calculating.current = false; setBusy(false); } });
  };
  const load = () => {
    ask({}, false);
    fetchDoseSettings().then((s) => setSettings(s ?? null), (e: Error) => setError(e.message));
  };

  useEffect(() => {
    const dialog = ref.current!;
    if (dialog.showModal) dialog.showModal();
    else dialog.setAttribute('open', '');
    load();
    return () => { latest.current++; };
  }, []);

  // Ölçüm eskiyince rakam ekranda kalmaz. Örnek kipte saat ilerlemez.
  useEffect(() => {
    if (!personal || !advice) return;
    const until = !calculated ? 60_000 : advice.dose ? Date.parse(advice.dose.validUntil) - Date.parse(advice.now) : 5 * 60_000;
    const { question, at } = asked.current;
    let checked = at;
    let pending: number | undefined;
    let ended = false;
    const stop = () => { ended = true; clearInterval(timer); };
    // Gösterilen rakam başkasının girdiği kayıtla veya yeni ölçümle eskiyebilir. Yeni rakam gösterilmez, yalnız eskisi kalkar.
    const check = () => {
      const sent = pending = Date.now();
      askNow(question).then((a) => {
        if (ended) return;
        pending = undefined;
        checked = sent;
        if (a.dose && basisOf(a) === basisOf(advice)) return;
        stop();
        show(a, {}, sent, false);
        setComplete(false);
        setGone(tr('Şeker ölçümü veya günlükteki kayıtlar değişti, önceki rakam kaldırıldı. Yeniden hesaplayın.'));
      }, (e: Error) => {
        if (ended) return;
        stop();
        setAdvice(undefined);
        setComplete(false);
        setError(e.message);
      });
    };
    // Cihaz uyuyunca zamanlayıcı da durur; geçen süre saatten ölçülür ki uyanınca eski rakam kalmasın.
    const timer = setInterval(() => {
      const now = Date.now();
      if (now - at >= until || (pending !== undefined && now - pending >= CHECK_WAIT)) {
        stop();
        ask({}, false);
      } else if (calculated && advice.dose && pending === undefined && now - checked >= CHECK_EVERY) check();
    }, 1000);
    return stop;
  }, [advice, calculated, personal]);

  useEffect(() => {
    if (!complete) return;
    const since = Date.now();
    const timer = setInterval(() => { if (Date.now() - since >= CONFIRMED_FOR) setComplete(false); }, 1000);
    return () => clearInterval(timer);
  }, [complete]);

  /** Girdi değişince eski sonuç ve bekleyen hesap kalkar; durumun kendiliğinden yenilenmesi sürer. */
  const change = (apply: () => void) => {
    apply();
    setCalculated(false);
    setError(undefined);
    setGone(undefined);
    if (busy && calculating.current) { latest.current++; calculating.current = false; setBusy(false); }
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const carbsG = carbs.trim() ? parseNumber(carbs) : undefined;
    if (Number.isNaN(carbsG)) return setError(tr('Karbonhidratı sayı olarak yazın, örneğin 45. Yemeyecekseniz boş bırakın.'));
    setGone(undefined);
    ask({ carbsG, dosesComplete: complete, ketones: asksKetones ? ketones : undefined }, true);
  };

  const ai = useAi(askAiNow, advice && `${advice.level} ${!!advice.rulesOnly}`, advice?.basis, advice?.rulesOnly);
  const glucose = advice?.glucose;
  const asksKetones = (glucose?.mgDl ?? 0) > ASK_KETONES || ketones === 'present';
  const low = advice?.level === 'LOW' || advice?.level === 'VERY_LOW';
  return (
    <dialog ref={ref} onClose={onClose} aria-labelledby="now-title" className="now-sheet">
      <div className="sheet-top">
        <button type="button" className="square" aria-label={tr('Kapat')} onClick={onClose}><Icon name="close" /></button>
        <h2 id="now-title">{editing ? tr('Doz ayarlarım') : estimating ? tr('Kayıtlardan K/İ ve İDF') : tr('Şimdi ne yapmalı?')}</h2>
      </div>
      <Whose />
      {!personal && <p className="banner">{tr('Örnek kip: değerler sentetiktir, gerçek karar için kullanmayın.')}</p>}
      {editing ? (
        <SettingsForm settings={settings ?? undefined} draft={draft} onCancel={() => { setEditing(false); setDraft(undefined); }}
          onSaved={(s) => { setSettings(s); setEditing(false); setDraft(undefined); ask({}, false); }} />
      ) : estimating ? (
        <Estimate onBack={() => { setEstimating(false); ask({}, false); }} onChanged={setSettings}
          onDraft={(d) => { setDraft(d); setEstimating(false); setEditing(true); }} />
      ) : (
        <>
          {!advice && busy && <p role="status">{tr('Yükleniyor…')}</p>}
          {advice && (
            <section className={`panel state ${advice.rulesOnly && advice.level === 'IN_RANGE' ? 'low' : COLOR[advice.level]}`} aria-label={tr('Şu anki durum')}>
              {glucose && (
                <p><span className={advice.level === 'UNKNOWN' ? 'big stale' : 'big'}>{glucose.mgDl} <small>mg/dL</small></span>{' '}
                  <span className="meta">{formatTime(glucose.at)}, {formatAge(Math.floor((Date.parse(advice.now) - Date.parse(glucose.at)) / 60_000))} · {trendText(glucose.changePerMinute)} · {glucose.source}</span></p>
              )}
              <h3>{advice.title}</h3>
              <p>{advice.action}</p>
              <p className="meta">{tr('Etkisi süren insülin: {0}', advice.activeUnits === undefined ? tr('bilinmiyor, belirsiz kayıt var') : tr('{0} (günlükteki kayıtlara göre)', formatUnits(advice.activeUnits)))}</p>
            </section>
          )}
          {advice && <AiPanel ai={ai} quiet={low} />}
          {gone && <p role="alert" className="banner">{gone}</p>}
          {error && <p role="alert" className="banner">{error} {!advice && <button onClick={load}>{tr('Yeniden dene')}</button>}</p>}
          {advice && !low && settings === null && (
            <section className="panel" aria-label={tr('Doz hesabı')}>
              <h3>{tr('Doz hesabı')}</h3>
              <p>{tr('Karbonhidrat oranınızı, düzeltme faktörünüzü, hedefinizi ve insülin etki sürenizi bir kez girin. Uygulama bunları kendiliğinden doldurmaz.')}</p>
              {may('settings') ? <button onClick={() => setEditing(true)}>{tr('Doz ayarlarımı gir')}</button> : <p className="meta">{tr('Bu ayarları değiştirme izniniz yok.')}</p>}
            </section>
          )}
          {advice && !low && settings && (
            <form onSubmit={submit} aria-label={tr('Doz hesabı')}>
              <div className="amount" style={{ '--mark': 'var(--meal)' } as CSSProperties}>
                <label>{tr('Şimdi yiyeceğim karbonhidrat (g)')}<input value={carbs} inputMode="decimal" autoComplete="off" aria-describedby="now-carbs" onChange={(e) => change(() => setCarbs(e.target.value))} /></label>
                <p id="now-carbs" className="meta">{tr('Yemeyecekseniz boş bırakın; yalnız düzeltme hesaplanır.')}</p>
              </div>
              {asksKetones && (
                <div role="group" aria-label={tr('Keton')}>
                  <p className="group-title">{tr('Keton')}</p>
                  <div className="segments">
                    {KETONES().map(([key, label]) => <button key={key} type="button" aria-pressed={ketones === key} onClick={() => change(() => setKetones(key))}>{label}</button>)}
                  </div>
                </div>
              )}
              <label className="check">
                <input type="checkbox" checked={complete} aria-describedby="now-complete" onChange={(e) => change(() => setComplete(e.target.checked))} />
                <span>{tr('Son {0} saatte verilen bütün hızlı etkili dozlar (kalem ve pompa) günlükte', formatNumber(settings.actionHours))}</span>
              </label>
              <p id="now-complete" className="meta">{tr('Her hesaptan önce yeniden işaretleyin.')}</p>
              <button type="submit" className="primary" disabled={busy}>{tr('Hesapla')}</button>
            </form>
          )}
          <div aria-live="polite">
            {advice && calculated && (advice.dose ? (
              <section className="panel" aria-label={tr('Hesabın sonucu')}>
                <h3>{tr('Ayarlarınıza göre hesap')}</h3>
                <p className="big" data-testid="dose">{formatNumber(advice.dose.units)} <small>{tr('ünite')}</small></p>
                <ol className="steps">{advice.dose.steps.map((s) => <li key={s}>{s}</li>)}</ol>
                <ul className="notes">{advice.notes.map((n) => <li key={n}>{n}</li>)}</ul>
                <p className="meta">{tr('{0} saatine kadar geçerli. Karar sizin; hiçbir cihaza gönderilmez ve günlüğe yazılmaz. Dozu verdiyseniz kaydını ekleyin.', formatTime(advice.dose.validUntil))}</p>
              </section>
            ) : (
              <section className="banner" aria-label={tr('Hesabın sonucu')}>
                <strong>{tr('Doz rakamı verilmiyor')}</strong>
                <ul>{advice.noDose.map((n) => <li key={n}>{n}</li>)}</ul>
              </section>
            ))}
          </div>
          {settings !== undefined && may('history') && <button onClick={() => setEstimating(true)}>{tr('K/İ ve İDF\'yi kayıtlardan hesapla')}</button>}
          {settings && may('settings') && <button onClick={() => setEditing(true)}>{tr('Doz ayarlarımı değiştir')}</button>}
        </>
      )}
    </dialog>
  );
}

const text = (n?: number) => (n === undefined ? '' : formatNumber(n));

function SettingsForm({ settings, draft, onSaved, onCancel }: { settings?: DoseSettings; draft?: DoseEstimate['draft']; onSaved: (s: DoseSettings) => void; onCancel: () => void }) {
  const [periods, setPeriods] = useState(() => (settings?.periods ?? draft ?? [undefined]).map((p) => ({ from: p?.from ?? '00:00', grams: text(p?.gramsPerUnit), factor: text(p?.mgDlPerUnit) })));
  const [target, setTarget] = useState(text(settings?.targetMgDl));
  const [hours, setHours] = useState(text(settings?.actionHours));
  const [step, setStep] = useState(settings?.stepUnits);
  const [max, setMax] = useState(text(settings?.maxUnits));
  const [automatic, setAutomatic] = useState(settings?.automatic);
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);

  const edit = (index: number, part: Partial<(typeof periods)[number]>) => setPeriods(periods.map((p, i) => (i === index ? { ...p, ...part } : p)));
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (step === undefined) return setError(tr('Kaleminizin veya pompanızın doz adımını seçin.'));
    if (automatic === undefined) return setError(tr('Otomatik insülin veren bir sistem kullanıp kullanmadığınızı seçin.'));
    const next: DoseSettings = {
      periods: periods.map((p) => ({ from: p.from, gramsPerUnit: parseNumber(p.grams), mgDlPerUnit: parseNumber(p.factor) })).sort((a, b) => a.from.localeCompare(b.from)),
      targetMgDl: parseNumber(target), actionHours: parseNumber(hours), stepUnits: step, maxUnits: parseNumber(max), automatic,
    };
    const numbers = [...next.periods.flatMap((p) => [p.gramsPerUnit, p.mgDlPerUnit]), next.targetMgDl, next.actionHours, next.maxUnits];
    if (numbers.some(Number.isNaN)) return setError(tr('Bütün değerleri sayı olarak yazın, örneğin 10 veya 4,5.'));
    if (!Number.isInteger(next.targetMgDl)) return setError(tr('Hedef şekeri tam sayı olarak yazın.'));
    setBusy(true);
    setError(undefined);
    saveDoseSettings(next).then(() => onSaved(next), (e: Error) => { setBusy(false); setError(e.message); });
  };
  const field = (label: string, value: string, set: (v: string) => void) => (
    <label>{label}<input value={value} inputMode="decimal" autoComplete="off" required onChange={(e) => set(e.target.value)} /></label>
  );
  return (
    <form onSubmit={submit}>
      <p>{tr('Pompanızda, doz hesaplayıcınızda veya tedavi planınızda yazan kendi değerlerinizi girin. Rapordaki örüntüler, oranın hangi saatte gözden geçirileceğini gösterir.')}</p>
      {draft && <p className="banner">{tr('Kayıtlarınızdan çıkan değerler dolduruldu; kaydetmeden kullanılmaz. Boş kalanları kendi planınızdan yazın.')}</p>}
      {periods.map((p, i) => (
        <fieldset key={i} className="panel">
          <legend>{tr('{0} itibarıyla', p.from || '--:--')}</legend>
          <div className="when">
            {i > 0 && <label>{tr('Başlangıç saati')}<input type="time" required value={p.from} onChange={(e) => edit(i, { from: e.target.value })} /></label>}
            {field(tr('1 ünite kaç g karbonhidratı karşılar?'), p.grams, (grams) => edit(i, { grams }))}
            {field(tr('1 ünite şekeri kaç mg/dL düşürür?'), p.factor, (factor) => edit(i, { factor }))}
          </div>
          {i > 0 && <button type="button" onClick={() => setPeriods(periods.filter((_, n) => n !== i))}>{tr('Dilimi kaldır')}</button>}
        </fieldset>
      ))}
      {periods.length < 12 && <button type="button" onClick={() => setPeriods([...periods, { from: '', grams: '', factor: '' }])}>{tr('Saat dilimi ekle')}</button>}
      <div className="when">
        {field(tr('Hedef şeker (mg/dL)'), target, setTarget)}
        {field(tr('İnsülinin etki süresi (saat)'), hours, setHours)}
        {field(tr('Tek seferde en yüksek doz (ünite)'), max, setMax)}
      </div>
      <p className="meta">{tr('Etki süresi en az 4 saat olabilir; kısa girilen süre etkisi süren insülini gizler ve dozların üst üste binmesine yol açar.')}</p>
      <div role="group" aria-label={tr('Doz adımı')}>
        <p className="group-title">{tr('Doz adımı (ünite)')}</p>
        <div className="segments">{[0.05, 0.1, 0.5, 1].map((n) => <button key={n} type="button" aria-pressed={step === n} onClick={() => setStep(n)}>{formatNumber(n)}</button>)}</div>
      </div>
      <div role="group" aria-label={tr('Otomatik insülin sistemi')}>
        <p className="group-title">{tr('İnsülini kendisi ayarlayan bir sistem (Loop, kapalı döngü) kullanıyor musunuz?')}</p>
        <div className="segments">
          <button type="button" aria-pressed={automatic === true} onClick={() => setAutomatic(true)}>{tr('Evet')}</button>
          <button type="button" aria-pressed={automatic === false} onClick={() => setAutomatic(false)}>{tr('Hayır')}</button>
        </div>
        {automatic && <p className="meta">{tr('Bu durumda doz rakamı verilmez: sistemin verdiği ve kıstığı insülin burada tam bilinmez. Durum önerileri çalışır.')}</p>}
      </div>
      {error && <p role="alert" className="banner">{error}</p>}
      <button type="submit" className="primary" disabled={busy}>{tr('Ayarları kaydet')}</button>
      <button type="button" onClick={onCancel}>{tr('Vazgeç')}</button>
    </form>
  );
}
