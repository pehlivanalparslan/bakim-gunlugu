import { useEffect, useState } from 'react';
import { Sheet } from './careParts';
import { formatDay } from './format';
import { language, tr } from './i18n';
import { deleteImport, fetchImports, previewImport, saveImport, type DateOrder, type Imported, type ImportResult } from './importApi';

const count = (n: number) => n.toLocaleString(language());
const period = (from: string, to: string) => (from === to ? formatDay(from) : `${formatDay(from)} – ${formatDay(to)}`);

/** Bekleme ve hata durumu. Pencere işlemden sonra da açık kaldığı için bitince yeniden kullanılabilir olur. */
function useWork() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const work = async <T,>(action: Promise<T>, done: (result: T) => void) => {
    setBusy(true);
    setError(undefined);
    try {
      done(await action);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  };
  return { busy, error, work };
}

/** Üreticilerin sitesinden indirilen dosyaların aktarılması ve aktarılanların silinmesi. */
export function FileImport({ onChanged }: { onChanged: () => void }) {
  const [list, setList] = useState<Imported[]>();
  const [open, setOpen] = useState(false);
  const [asking, setAsking] = useState<string>();
  const { busy, error, work } = useWork();
  const load = () => { work(fetchImports(), setList); };
  useEffect(load, []);
  const changed = () => { load(); onChanged(); };
  return (
    <section className="panel sources no-print" aria-label={tr('Dosyadan aktarma')}>
      <div className="panel-top"><h2>{tr('Dosyadan aktarma')}</h2><button onClick={() => setOpen(true)}>{tr('Dosya aktar')}</button></div>
      <p className="meta">{tr('Dexcom Clarity, LibreView veya Medtronic CareLink sitesinden indirdiğiniz CSV dosyasıyla geçmiş kayıtları günlüğe ekleyin.')}</p>
      <ul>
        {list?.map((i) => (
          <li key={i.source}>
            <span>{i.source}<span className="meta">{' '}{tr('· {0} ölçüm, {1} öğün, doz ve parmak ucu kaydı', count(i.readings), count(i.records))}<br />{period(i.from, i.to)}</span></span>
            <button onClick={() => setAsking(i.source)}>{tr('Sil')}</button>
          </li>
        ))}
      </ul>
      {asking && (
        <div className="banner" role="group" aria-label={tr('Silme onayı')}>
          <p>{tr('{0} dosyalarından aktarılmış bütün kayıtlar silinir. Elle girdikleriniz ve canlı ölçümler kalır. Dosyayı yeniden aktarabilirsiniz.', asking)}</p>
          <button disabled={busy} onClick={() => work(deleteImport(asking), () => { setAsking(undefined); changed(); })}>{tr('Evet, sil')}</button>
          <button disabled={busy} onClick={() => setAsking(undefined)}>{tr('Hayır, kalsın')}</button>
        </div>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
      {open && <ImportSheet onClose={() => setOpen(false)} onSaved={changed} />}
    </section>
  );
}

function ImportSheet({ onClose, onSaved }: { onClose: () => void; onSaved: () => void }) {
  const [file, setFile] = useState<File>();
  const [order, setOrder] = useState<DateOrder>();
  const [preview, setPreview] = useState<ImportResult>();
  const [saved, setSaved] = useState<ImportResult>();
  const { busy, error, work } = useWork();

  const read = (next: File, chosen?: DateOrder) => {
    setFile(next);
    setOrder(chosen);
    setPreview(undefined);
    work(previewImport(next, chosen), setPreview);
  };
  const save = () => work(saveImport(file!, order), setSaved);

  // Kayıtlar eklendiyse rapor, pencere kapanınca yenilenir.
  const close = () => { onClose(); if (saved) onSaved(); };
  if (saved) {
    return (
      <Sheet title={tr('Dosya aktarıldı')} onClose={close}>
        <p role="status" className="banner">{tr('{0} dosyasından {1} yeni kayıt eklendi.', saved.source!, count(saved.added))}</p>
        {!!saved.possibleDuplicates && <p className="banner">{tr('{0} doz, yakın saatteki başka bir dozun kopyası olabileceği için toplama katılmadı. Ayrı dozsa Günlük\'te o günü açıp onaylayın.', count(saved.possibleDuplicates))}</p>}
        <p>{tr('Rapor en çok son 3 ayı gösterir. Daha eski kayıtları Günlük\'te gün gün görebilirsiniz.')}</p>
        <button className="primary" onClick={close}>{tr('Tamam')}</button>
      </Sheet>
    );
  }
  return (
    <Sheet title={tr('Dosya aktar')} onClose={close}>
      <p>{tr('CSV dosyasını üreticinin sitesinden indirin: Dexcom Clarity, LibreView veya CareLink. Önce ne ekleneceği gösterilir; siz onaylamadan hiçbir kayıt eklenmez. Dosyanın kendisi saklanmaz.')}</p>
      <label className="photo secondary">{file ? tr('Başka dosya seç') : tr('CSV dosyası seç')}
        <input type="file" accept=".csv,.tsv,.txt,text/csv" disabled={busy} onChange={(e) => { const next = e.target.files![0]; e.target.value = ''; if (next) read(next); }} />
      </label>
      {file && <p className="meta">{file.name}</p>}
      {busy && <p role="status">{preview ? tr('Kaydediliyor…') : tr('Dosya okunuyor…')}</p>}
      {error && <p role="alert" className="banner">{error}</p>}
      {preview?.dateChoices && (
        <div className="banner" role="group" aria-label={tr('Tarih sırası')}>
          <p>{tr('Dosyadaki tarihlerde önce günün mü ayın mı yazdığı anlaşılamıyor. Kayıtlar hangi günlere ait?')}</p>
          {preview.dateChoices.map((c) => <button key={c.order} disabled={busy} onClick={() => read(file!, c.order)}>{period(c.from, c.to)}</button>)}
        </div>
      )}
      {preview && !preview.dateChoices && <Preview result={preview} busy={busy} save={save} />}
    </Sheet>
  );
}

function Preview({ result, busy, save }: { result: ImportResult; busy: boolean; save: () => void }) {
  const outside = result.low + result.high;
  return (
    <section className="import-preview" aria-label={tr('Ön izleme')}>
      <h3>{result.source}</h3>
      {result.person && <p>{tr('Dosyadaki ad: {0}. Bu günlüğün sahibine ait olduğundan emin olun.', result.person)}</p>}
      {result.from && <p className="meta">{period(result.from, result.to!)}. {tr('Dosyadaki saatler Türkiye saati sayılır.')}</p>}
      {!!result.lines.length && (
        <table className="plain">
          <thead><tr className="meta"><th scope="col">{tr('Kayıt')}</th><th scope="col">{tr('Dosyada')}</th><th scope="col">{tr('Eklenecek')}</th><th scope="col">{tr('Zaten var')}</th></tr></thead>
          <tbody>{result.lines.map((l) => <tr key={l.title}><th scope="row">{l.title}</th><td>{count(l.found)}</td><td><strong>{count(l.added)}</strong></td><td>{count(l.known)}</td></tr>)}</tbody>
        </table>
      )}
      {outside > 0 && <p>{tr('{0} ölçümde sayı yerine "Low", {1} ölçümde "High" yazıyor. Bunlar "40 mg/dL altı" ve "400 mg/dL üstü" olarak alınır.', count(result.low), count(result.high))}</p>}
      {result.lines.some((l) => l.known > 0) && <p className="meta">{tr('Zaten var: aynı ölçüm sensörden gelmiş ya da aynı doz, öğün veya ölçüm 15 dakika içinde günlüğe yazılmış. Bunlar ikinci kez sayılmaz.')}</p>}
      {!!result.skipped.length && (
        <div className="banner">
          <strong>{tr('Alınmayan satırlar')}</strong>
          <ul>{result.skipped.map((s) => <li key={s.text}>{count(s.count)}: {s.text}</li>)}</ul>
        </div>
      )}
      {result.added > 0 ? <button className="primary" disabled={busy} onClick={save}>{tr('{0} kaydı günlüğe ekle', count(result.added))}</button>
        : <p role="status">{tr('Eklenecek yeni kayıt yok.')}</p>}
    </section>
  );
}
