import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Icon } from './Icon';
import { useMay } from './me';
import { tr } from './i18n';
import { Whose } from './Whose';

export function Panel({ title, action, onAction, children }: { title: string; action?: string; onAction: () => void; children: ReactNode }) {
  const write = useMay()('write');
  return (
    <section className="panel care-panel" aria-label={title}>
      <div className="panel-top"><h2>{title}</h2>{action && write && <button onClick={onAction}>{action}</button>}</div>
      {children}
    </section>
  );
}

export const Rows = ({ children }: { children: ReactNode }) => <ul className="care-rows">{children}</ul>;

export function Row({ title, about, value, status, urgent, onClick }: {
  title: string; about?: string; value?: string; status?: string; urgent?: boolean; onClick?: () => void;
}) {
  const content = (
    <>
      <span><strong>{title}</strong><span className="meta">{about}</span></span>{' '}
      <span className="end">{value && <strong>{value}</strong>}{status && <span className={urgent ? 'tag' : 'meta'}>{status}</span>}</span>
    </>
  );
  return <li>{onClick ? <button className="care-row" onClick={onClick}>{content}</button> : <div className="care-row">{content}</div>}</li>;
}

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
        <button type="button" className="square" aria-label={tr('Kapat')} onClick={onClose}><Icon name="close" /></button>
        <h2 id="care-form-title">{title}</h2>
      </div>
      <Whose />
      {children}
    </dialog>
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

export function Remove({ busy, remove }: { busy: boolean; remove: () => void }) {
  const [asking, setAsking] = useState(false);
  if (!asking) return <button disabled={busy} onClick={() => setAsking(true)}>{tr('Kaydı sil')}</button>;
  return (
    <section className="banner" aria-label={tr('Silme onayı')}>
      <p>{tr('Bu kayıt kalıcı olarak silinir ve geri alınamaz.')}</p>
      <button disabled={busy} onClick={remove}>{tr('Evet, sil')}</button>
      <button disabled={busy} onClick={() => setAsking(false)}>{tr('Hayır, kalsın')}</button>
    </section>
  );
}
