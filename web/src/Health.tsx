import { useEffect, useRef, useState, type FormEvent } from 'react';
import { diaryUrl } from './diary';
import { SignedOut } from './api';
import { Panel, Remove, Row, Rows, Sheet, useRun } from './careParts';
import { newId } from './EntryForm';
import { formatDay, formatNumber, parseNumber } from './format';
import { amount, deleteDocument, deleteFile, deleteMeasure, deleteSource, fetchHealth, filePath, GROUPS, MAX_FILE_BYTES, MAX_FILES, NOTICE_DAYS, saveDocument, saveFile, saveMeasure, type Group, type HealthDocument, type HealthView, type Measure, type MeasureInput, type Series, type StoredFile } from './healthApi';
import { useMay } from './me';
import { shrink } from './meal';
import { tr } from './i18n';

const day = (value: string) => formatDay(value).split(',')[0];
const RANGE = () => ({ below: tr('Rapordaki aralığın altında'), inside: tr('Rapordaki aralıkta'), above: tr('Rapordaki aralığın üstünde') });

type Open = { kind: 'document'; document?: HealthDocument } | { kind: 'measure'; measure?: Measure; type?: string } | { kind: 'series'; series: Series } | { kind: 'source'; source: string };

interface Props { personal: boolean; loads: number; onOpen: (open: boolean) => void; onDone: (notice: string) => void; onSignedOut: () => void }

/** Bakım'daki "Tıbbi belgeler" ve "Sağlık verileri" kartları. `loads` artınca yeniden okunur. */
export function HealthPanels({ personal, loads, onOpen, onDone, onSignedOut }: Props) {
  const write = useMay()('write');
  const [view, setView] = useState<HealthView>();
  const [failed, setFailed] = useState(false);
  const [open, setOpen] = useState<Open>();
  const [retries, setRetries] = useState(0);
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;

  useEffect(() => {
    const abort = new AbortController();
    fetchHealth(abort.signal).then(
      (next) => { if (!abort.signal.aborted) { setView(next); setFailed(false); } },
      (e) => {
        if (abort.signal.aborted) return;
        if (e instanceof SignedOut) signedOut.current();
        else setFailed(true);
      },
    );
    return () => abort.abort();
  }, [loads, retries]);

  const show = (next?: Open) => { setOpen(next); onOpen(!!next); };
  // Kapatınca da yenilenir: sonucu doğrulanamayan kayıt sunucuya ulaşmış olabilir.
  const close = () => { show(); setRetries((n) => n + 1); };
  const done = (notice: string) => { show(); onDone(notice); };
  const problem = failed && <p role="alert" className="banner">{tr('Bu bölümün verisi alınamadı.')}{' '}<button onClick={() => setRetries((n) => n + 1)}>{tr('Yeniden dene')}</button></p>;

  return (
    <>
      <Panel title={tr('Tıbbi belgeler')} action={view && tr('Belge ekle')} onAction={() => show({ kind: 'document' })}>
        {problem}
        {view && !view.documents.length && <p className="meta">{tr('ÇÖZGER raporu, ilaç ve sensör raporu, tahlil sonucu gibi belgelerin fotoğrafını veya PDF\'ini ekleyin. Süresi dolmadan önce uyarı çıkar.')}</p>}
        {view && (
          <Rows>
            {view.documents.map((d) => (
              <Row key={d.id} onClick={d.editable || !write ? () => show({ kind: 'document', document: d }) : undefined} title={d.title}
                about={[d.institution, d.issued && day(d.issued), d.files.length ? tr('{0} dosya', d.files.length) : tr('Dosya yok')].filter(Boolean).join(' · ')}
                value={d.validUntil && day(d.validUntil)} status={validity(d)} urgent={d.status === 'expired' || d.status === 'soon'} />
            ))}
          </Rows>
        )}
      </Panel>

      <Panel title={tr('Sağlık verileri')} action={view && tr('Değer ekle')} onAction={() => show({ kind: 'measure' })}>
        {view && !view.series.length && <p className="meta">{tr('Boy, kilo, tansiyon ve tahlil değerlerini ekleyin. Adım, uyku ve hareket, telefon uygulamasındaki Bakım bölümünden aktarılabilir.')}</p>}
        {view && (Object.keys(GROUPS()) as Group[]).map((group) => {
          const list = view.series.filter((s) => s.group === group);
          return list.length > 0 && (
            <div key={group}>
              <h3>{GROUPS()[group]}</h3>
              <Rows>
                {list.map((s) => (
                  <Row key={`${s.type}-${s.name}-${s.unit}`} onClick={() => show({ kind: 'series', series: s })} title={s.name} about={about(s)}
                    value={amount(s.values[0], s.unit)} status={s.range && RANGE()[s.range]} urgent={s.range === 'below' || s.range === 'above'} />
                ))}
              </Rows>
            </div>
          );
        })}
        {view?.series.some((s) => s.range) && <p className="meta">{tr('Aralık, sizin tahlil raporundan yazdığınız aralıktır; değerin ne anlama geldiğini söylemez.')}</p>}
        {personal && write && view?.sources.map((source) => (
          <p key={source} className="meta">{tr('{0} verisi telefondan aktarıldı.', source)}{' '}<button onClick={() => show({ kind: 'source', source })}>{tr('Aktarılanları sil')}</button></p>
        ))}
      </Panel>

      {open && view && (
        <Sheet title={sheetTitle(open)} onClose={close}>
          {!personal && write && open.kind !== 'series' && <p className="banner">{tr('Örnek kip: giriş koruması yok. Gerçek belge veya sağlık verisi eklemeyin.')}</p>}
          {open.kind === 'document' && !write && open.document && <DocumentDetails document={open.document} />}
          {open.kind === 'document' && write && <DocumentForm view={view} document={open.document} onDone={done} />}
          {open.kind === 'measure' && <MeasureForm view={view} measure={open.measure} type={open.type} onDone={done} />}
          {open.kind === 'series' && <History series={open.series} onEdit={write ? (measure) => show({ kind: 'measure', measure }) : undefined}
            onAdd={write && view.measureTypes.some((t) => t.code === open.series.type) ? () => show({ kind: 'measure', type: open.series.type }) : undefined} />}
          {open.kind === 'source' && <SourceRemoval source={open.source} onDone={done} />}
        </Sheet>
      )}
    </>
  );
}

function sheetTitle(open: Open) {
  if (open.kind === 'series') return open.series.name;
  if (open.kind === 'source') return open.source;
  if (open.kind === 'document') return open.document ? open.document.title : tr('Belge ekle');
  return open.measure ? tr('Değeri düzelt') : tr('Değer ekle');
}

function validity(d: HealthDocument) {
  if (d.status === 'expired') return tr('Süresi doldu');
  if (d.status === 'soon') return d.daysLeft === 0 ? tr('Bugün doluyor') : tr('{0} gün kaldı', d.daysLeft!);
  if (d.status === 'replaced') return tr('Yenisi var');
  return d.status === 'ok' ? tr('Geçerli') : undefined;
}

function about(s: Series) {
  if (s.average7 !== undefined) return tr('{0} · 7 günlük ortalama {1} {2}', day(s.values[0].day), formatNumber(s.average7), s.unit);
  const previous = s.values[1];
  return `${day(s.values[0].day)}${previous ? tr(' · önceki {0} ({1})', amount(previous, s.unit), day(previous.day)) : ''}`;
}

function FileLink({ document, file, number }: { document: string; file: StoredFile; number: number }) {
  const url = diaryUrl(filePath(document, file.id));
  return (
    <a href={url} target="_blank" rel="noopener noreferrer">
      {file.type === 'image/jpeg' ? <img src={url} alt="" loading="lazy" /> : <span className="pdf" aria-hidden="true">PDF</span>}
      {tr('{0}. dosyayı aç', number)}
    </a>
  );
}

/** Kayıt ekleme izni olmayan kişi belgeyi yalnız okur. */
function DocumentDetails({ document: d }: { document: HealthDocument }) {
  const fields = [[tr('Belge tarihi'), d.issued && day(d.issued)], [tr('Geçerlilik bitişi'), d.validUntil && day(d.validUntil)], [tr('Kurum'), d.institution], [tr('Not'), d.notes]] as const;
  return (
    <>
      <ul className="files">{d.files.map((f, i) => <li key={f.id}><FileLink document={d.id} file={f} number={i + 1} /></li>)}</ul>
      <dl className="fields">{fields.map(([label, value]) => value && <div key={label}><dt className="meta">{label}</dt><dd>{value}</dd></div>)}</dl>
    </>
  );
}

function DocumentForm({ view, document, onDone }: { view: HealthView; document?: HealthDocument; onDone: (notice: string) => void }) {
  const [id] = useState(() => document?.id ?? newId());
  const [type, setType] = useState(document?.type ?? view.documentTypes[0].code);
  const [stored, setStored] = useState<StoredFile[]>(document?.files ?? []);
  const [added, setAdded] = useState<{ id: string; name: string; blob: Blob }[]>([]);
  const [notice, setNotice] = useState(document?.noticeDays);
  const { busy, error, setError, run } = useRun();
  const kind = view.documentTypes.find((t) => t.code === type)!;
  const notices = [...new Set([...NOTICE_DAYS, ...(notice ? [notice] : [])])].filter((days) => days !== kind.noticeDays).sort((a, b) => a - b);
  const typeName = view.documentTypes.find((t) => t.code === document?.type)?.name;

  const pick = async (files: File[]) => {
    setError(undefined);
    if (stored.length + added.length + files.length > MAX_FILES) return setError(tr('Bir belgeye en çok {0} dosya eklenebilir.', MAX_FILES));
    for (const file of files) {
      const pdf = file.type === 'application/pdf';
      // Belgedeki küçük yazı okunabilsin diye öğün fotoğrafından büyük tutulur.
      const blob = pdf ? file : await shrink(file, 2400).catch(() => undefined);
      if (!blob) return setError(tr('{0} açılamadı. PDF veya fotoğraf seçin.', file.name));
      if (blob.size > MAX_FILE_BYTES) return setError(tr('{0} 15 MB\'tan büyük.', file.name));
      setAdded((list) => [...list, { id: newId(), name: file.name, blob }]);
    }
  };

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const text = (key: string) => String(data.get(key) ?? '').trim() || undefined;
    const input = { type, title: text('title'), issued: text('issued'), validUntil: text('validUntil'), institution: text('institution'), notes: text('notes'), noticeDays: notice };
    if (input.issued && input.validUntil && input.validUntil < input.issued) return setError(tr('Bitiş tarihi belge tarihinden önce olamaz.'));
    run((async () => {
      await saveDocument(id, input);
      // Kimlikler sabittir: yarıda kalan yükleme yinelenince aynı dosya iki kez eklenmez.
      for (const file of added) {
        await saveFile(id, file.id, file.blob);
        setAdded((list) => list.filter((f) => f.id !== file.id));
        setStored((list) => [...list, { id: file.id, type: file.blob.type as StoredFile['type'], bytes: file.blob.size }]);
      }
    })(), () => onDone(tr('Belge kaydedildi.')));
  };

  return (
    <>
      {stored.length > 0 && (
        <ul className="files">
          {stored.map((f, i) => (
            <li key={f.id}>
              <FileLink document={id} file={f} number={i + 1} />
              <FileRemoval busy={busy} label={tr('{0}. dosyayı sil', i + 1)} remove={() => run(deleteFile(id, f.id).then(() => setStored((list) => list.filter((x) => x.id !== f.id))), () => onDone(tr('Dosya silindi.')))} />
            </li>
          ))}
        </ul>
      )}
      <form onSubmit={submit}>
        <label>{tr('Belge türü')}
          <select value={type} onChange={(e) => setType(e.target.value)}>{view.documentTypes.map((t) => <option key={t.code} value={t.code}>{t.name}</option>)}</select>
        </label>
        {kind.hint && <p className="meta">{kind.hint}</p>}
        <label className="photo secondary">{tr('Fotoğraf veya PDF ekle')}
          <input type="file" accept="image/*,application/pdf" multiple disabled={busy} onChange={(e) => { const files = [...e.target.files!]; e.target.value = ''; pick(files); }} />
        </label>
        {added.length > 0 && (
          <ul className="files">
            {added.map((f) => <li key={f.id}><span>{f.name}</span><button type="button" disabled={busy} onClick={() => setAdded((list) => list.filter((x) => x.id !== f.id))}>{tr('Çıkar')}</button></li>)}
          </ul>
        )}
        <label>{tr('Adı, farklıysa')}<input name="title" maxLength={100} placeholder={kind.name} defaultValue={document?.title === typeName ? '' : document?.title} /></label>
        <div className="when">
          <label>{tr('Belge tarihi')}<input type="date" name="issued" max={view.today} defaultValue={document?.issued} /></label>
          <label>{tr('Geçerlilik bitişi')}<input type="date" name="validUntil" defaultValue={document?.validUntil} aria-describedby="until-hint" /></label>
        </div>
        <p id="until-hint" className="meta">{tr('Süresiz belgede bitişi boş bırakın.')}</p>
        <label>{tr('Ne zaman hatırlatılsın?')}
          <select value={notice === kind.noticeDays ? '' : notice ?? ''} onChange={(e) => setNotice(Number(e.target.value) || undefined)} aria-describedby="notice-hint">
            <option value="">{kind.noticeDays ? tr('{0} gün önce (önerilen)', kind.noticeDays) : tr('Hatırlatma yok')}</option>
            {notices.map((days) => <option key={days} value={days}>{tr('{0} gün önce', days)}</option>)}
          </select>
        </label>
        <p id="notice-hint" className="meta">{tr('Bildirim, telefon hatırlatmaları açıksa gelir; 30 ve 7 gün kala ve son gün yinelenir.')}</p>
        <label>{tr('Kurum')}<input name="institution" maxLength={100} defaultValue={document?.institution} /></label>
        <label>{tr('Not')}<input name="notes" maxLength={500} defaultValue={document?.notes} /></label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{busy ? tr('Gönderiliyor…') : tr('Kaydet')}</button>
      </form>
      {document && <Remove busy={busy} remove={() => run(deleteDocument(id), () => onDone(tr('Belge ve dosyaları silindi.')))} />}
    </>
  );
}

function FileRemoval({ busy, label, remove }: { busy: boolean; label: string; remove: () => void }) {
  const [asking, setAsking] = useState(false);
  return asking
    ? <span><button type="button" disabled={busy} onClick={remove}>{tr('Kalıcı olarak sil')}</button> <button type="button" disabled={busy} onClick={() => setAsking(false)}>{tr('Kalsın')}</button></span>
    : <button type="button" disabled={busy} aria-label={label} onClick={() => setAsking(true)}>{tr('Sil')}</button>;
}

export function MeasureForm({ view, measure, type: first = 'weight', onDone }: { view: HealthView; measure?: Measure; type?: string; onDone: (notice: string) => void }) {
  const [id] = useState(() => measure?.id ?? newId());
  const [type, setType] = useState(measure?.type ?? first);
  const { busy, error, setError, run } = useRun();
  const kind = view.measureTypes.find((t) => t.code === type)!;
  const pressure = type === 'bloodPressure';
  const other = type === 'otherLab';
  const shown = (n?: number) => (n === undefined ? '' : formatNumber(n));

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const text = (key: string) => String(data.get(key) ?? '').trim() || undefined;
    const number = (key: string) => { const value = text(key); return value === undefined ? undefined : parseNumber(value, kind.max > 1000 ? 2 : Math.max(2, kind.decimals)); };
    const input: MeasureInput = {
      type, day: text('day')!, value: number('value') ?? NaN, value2: number('value2'), name: text('name'), unit: text('unit'), low: number('low'), high: number('high'),
    };
    if (Object.values(input).some((v) => Number.isNaN(v))) return setError(tr('Sayıları rakamla yazın, örneğin 27,5.'));
    run(saveMeasure(id, input), () => onDone(tr('{0} kaydedildi.', input.name ?? kind.name)));
  };

  return (
    <>
      <form onSubmit={submit}>
        <label>{tr('Ne ölçüldü?')}
          <select value={type} onChange={(e) => { setType(e.target.value); setError(undefined); }}>
            {(Object.keys(GROUPS()) as Group[]).map((group) => (
              <optgroup key={group} label={GROUPS()[group]}>{view.measureTypes.filter((t) => t.group === group).map((t) => <option key={t.code} value={t.code}>{t.name}</option>)}</optgroup>
            ))}
          </select>
        </label>
        {kind.group === 'lab' && <p className="meta">{tr('HbA1c sonucunu “Düzenli kontroller” bölümünden ekleyin.')}{' '}{!other && tr('Raporunuzdaki birim farklıysa “Diğer tahlil” seçin.')}</p>}
        {other && (
          <div className="when">
            <label>{tr('Tahlilin adı')}<input name="name" maxLength={100} required defaultValue={measure?.name} /></label>
            <label>{tr('Birimi')}<input name="unit" maxLength={20} required defaultValue={measure?.unit} /></label>
          </div>
        )}
        <div className="when">
          <label>{pressure ? tr('Büyük tansiyon (mmHg)') : kind.unit ? tr('Değer ({0})', kind.unit) : tr('Değer')}<input name="value" inputMode="decimal" autoComplete="off" required defaultValue={shown(measure?.value)} /></label>
          {pressure && <label>{tr('Küçük tansiyon (mmHg)')}<input name="value2" inputMode="numeric" autoComplete="off" required defaultValue={shown(measure?.value2)} /></label>}
        </div>
        {kind.group === 'lab' && (
          <>
            <div className="when">
              <label>{tr('Aralığın altı')}<input name="low" inputMode="decimal" autoComplete="off" defaultValue={shown(measure?.low)} /></label>
              <label>{tr('Aralığın üstü')}<input name="high" inputMode="decimal" autoComplete="off" defaultValue={shown(measure?.high)} /></label>
            </div>
            <p className="meta">{tr('Referans aralığı laboratuvara ve yaşa göre değişir; raporunuzda yazanı girin veya boş bırakın.')}</p>
          </>
        )}
        <label>{tr('Tarih')}<input type="date" name="day" max={view.today} required defaultValue={measure?.day ?? view.today} /></label>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary" disabled={busy}>{tr('Kaydet')}</button>
      </form>
      {measure && <Remove busy={busy} remove={() => run(deleteMeasure(id), () => onDone(tr('Kayıt silindi.')))} />}
    </>
  );
}

function History({ series, onEdit, onAdd }: { series: Series; onEdit?: (measure: Measure) => void; onAdd?: () => void }) {
  return (
    <>
      <Rows>
        {series.values.map((m) => (
          <Row key={m.id} onClick={onEdit && m.editable ? () => onEdit(m) : undefined} title={day(m.day)} value={amount(m, series.unit)}
            about={[m.source, (m.low !== undefined || m.high !== undefined) && tr('Rapordaki aralık {0}{1}{2}', m.low === undefined ? tr('en çok') : formatNumber(m.low), m.low !== undefined && m.high !== undefined ? '–' : m.low === undefined ? ' ' : tr(' ve üstü'), m.high === undefined ? '' : formatNumber(m.high))].filter(Boolean).join(' · ')} />
        ))}
      </Rows>
      {onAdd && <button className="primary" onClick={onAdd}>{tr('Yeni değer ekle')}</button>}
    </>
  );
}

function SourceRemoval({ source, onDone }: { source: string; onDone: (notice: string) => void }) {
  const { busy, error, run } = useRun();
  return (
    <>
      <p>{tr('{0} uygulamasından aktarılan bütün değerler günlükten kalıcı olarak silinir. Telefondaki kayıtlar kalır.', source)}</p>
      {error && <p role="alert" className="banner">{error}</p>}
      <button className="primary" disabled={busy} onClick={() => run(deleteSource(source), () => onDone(tr('Aktarılan veriler silindi.')))}>{tr('Evet, sil')}</button>
    </>
  );
}
