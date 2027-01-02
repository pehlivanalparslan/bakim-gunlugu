import { useEffect, useState } from 'react';
import { SignedOut } from './api';
import { Panel, Sheet } from './careParts';
import { formatDateTime, formatDay } from './format';
import { tr } from './i18n';
import { checkLoop, deleteLoop, fetchLoop, inputOf, saveLoop, type LoopInput, type LoopStep, type LoopView } from './loopApi';

const day = (value: string) => formatDay(value).split(',')[0];
const STATUS = (step: LoopStep) => step.status === 'done' ? (step.by === 'github' ? tr('Tamam, GitHub\'da görüldü') : tr('Tamam, siz işaretlediniz'))
  : { next: tr('Sıradaki'), open: '', running: tr('Çalışıyor'), failed: tr('Düzeltilmeli') }[step.status];

/** Bitiş günü, kalan süre ve ne zaman yenileneceği. */
function buildText({ build }: LoopView) {
  if (!build) return undefined;
  return build.status === 'expired' ? tr('Derlemenin süresi {0} günü doldu. Yeniden derleyip kurun.', day(build.expiresOn))
    : tr('Derleme {0} gününe kadar açılır, {1} gün kaldı.', day(build.expiresOn), build.daysLeft);
}

/** Loop veya Trio'yu kişinin kendi hesaplarıyla kurması için adımlar; yalnız günlük sahibine gösterilir. */
export function LoopPanel({ loads, onChanged, onSignedOut }: { loads: number; onChanged: () => void; onSignedOut: () => void }) {
  const [view, setView] = useState<LoopView>();
  const [failed, setFailed] = useState(false);
  const [open, setOpen] = useState(false);
  useEffect(() => {
    // Açık penceredeki yarım yazı yenilemeyle kaybolmasın.
    if (open) return;
    const abort = new AbortController();
    fetchLoop(abort.signal).then((next) => { if (!abort.signal.aborted) { setView(next); setFailed(false); } },
      (e) => { if (abort.signal.aborted) return; if (e instanceof SignedOut) onSignedOut(); else setFailed(true); });
    return () => abort.abort();
  }, [loads, open]);
  const app = view?.apps.find((a) => a.code === view.app);
  const next = view?.steps.find((s) => s.status === 'failed' || s.status === 'next');
  const text = view && buildText(view);
  return (
    <Panel title={tr('Loop veya Trio kurulumu')} onAction={() => {}}>
      {failed && <p role="alert" className="banner">{tr('Kurulum adımları alınamadı.')}</p>}
      {app && view ? (
        <>
          <p><strong>{app.name}</strong>{' · '}{tr('{0}/{1} adım tamam', view.steps.filter((s) => s.status === 'done').length, view.steps.length)}</p>
          {next && <p className="meta">{tr('Sıradaki: {0}', next.title)}</p>}
          {text && <p className={view.build!.status === 'ok' ? 'meta' : 'banner'}>{text}</p>}
        </>
      ) : <p className="meta">{tr('Uyumlu bir pompanız ve iPhone\'unuz varsa Loop veya Trio\'yu kendi Apple ve GitHub hesabınızla, Mac olmadan adım adım kurun.')}</p>}
      {view && <button className="primary" onClick={() => setOpen(true)}>{app ? tr('Adımları aç') : tr('Nasıl kurulur?')}</button>}
      {open && view && (
        <Sheet title={tr('Loop veya Trio kurulumu')} onClose={() => setOpen(false)}>
          <Guide view={view} changed={(next) => { setView(next); onChanged(); }} close={() => { setOpen(false); onChanged(); }} />
        </Sheet>
      )}
    </Panel>
  );
}

function Guide({ view, changed, close }: { view: LoopView; changed: (view: LoopView) => void; close: () => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [read, setRead] = useState(false);
  const [github, setGithub] = useState(view.github ?? '');
  const [builtOn, setBuiltOn] = useState(view.builtOn ?? '');
  const act = (action: () => Promise<unknown>, done: (result: unknown) => void) => {
    setBusy(true);
    setError(undefined);
    action().then(done, (e: Error) => setError(e.message)).finally(() => setBusy(false));
  };
  const show = (next: unknown) => changed(next as LoopView);
  const save = (change: Partial<LoopInput>) => act(() => saveLoop({ ...inputOf(view), ...change }), show);
  const name = view.apps.find((a) => a.code === view.app)?.name;
  const problem = error && <p role="alert" className="banner">{error}</p>;
  const warnings = <ul className="notes">{view.warnings.map((w) => <li key={w}>{w}</li>)}</ul>;

  if (!view.accepted) return (
    <>
      <h3>{tr('Başlamadan önce')}</h3>
      {warnings}
      <label className="tick"><input type="checkbox" checked={read} onChange={(e) => setRead(e.target.checked)} /><span>{tr('Okudum. Kurulumun ve kullanımın sorumluluğu bende.')}</span></label>
      {problem}
      <button className="primary" disabled={!read || busy} onClick={() => save({ accepted: true })}>{tr('Devam et')}</button>
    </>
  );
  return (
    <div className="loop-guide">
      <section aria-label={tr('Hangisini kuracaksınız?')}>
        <h3>{tr('Hangisini kuracaksınız?')}</h3>
        <div className="segments" role="group" aria-label={tr('Uygulama')}>
          {view.apps.map((a) => <button key={a.code} aria-pressed={a.code === view.app} disabled={busy} onClick={() => a.code !== view.app && save({ app: a.code, done: view.done.filter((c) => c === 'apple' || c === 'github'), builtOn: undefined })}>{a.name}</button>)}
        </div>
        {view.apps.map((a) => <p key={a.code} className="meta"><strong>{a.name}:</strong> {a.about}</p>)}
      </section>
      {problem}
      <details open={!view.app}>
        <summary>{tr('Uyumlu pompa ve sensörler')}</summary>
        {view.devices.map((group) => (
          <table key={group.title} className="loop-devices">
            <caption>{group.title}</caption>
            <thead><tr><th scope="col">{tr('Cihaz')}</th><th scope="col">Loop</th><th scope="col">Trio</th></tr></thead>
            <tbody>{group.items.map((d) => <tr key={d.name}><th scope="row">{d.name}<span className="meta">{d.note}</span></th><td>{d.loop}</td><td>{d.trio}</td></tr>)}</tbody>
          </table>
        ))}
      </details>
      <details><summary>{tr('Uyarılar')}</summary>{warnings}</details>
      {name && (
        <>
          <form aria-label={tr('GitHub denetimi')} onSubmit={(e) => { e.preventDefault(); act(async () => { changed(await saveLoop({ ...inputOf(view), github: github.trim() })); return checkLoop(); }, show); }}>
            <h3>{tr('Sonuçları GitHub\'dan denetle')}</h3>
            <label>{tr('GitHub adınız')}<input value={github} maxLength={80} autoComplete="off" autoCapitalize="none" spellCheck={false} onChange={(e) => setGithub(e.target.value)} /></label>
            <p className="meta">{tr('Yalnız hesabınızın herkese açık adını yazın; şifre, anahtar veya jeton yazmayın. Çalışmaların sonucu herkese açık sayfadan okunur.')}</p>
            <button className="primary" disabled={busy || !github.trim()}>{busy ? tr('Bekleyin…') : tr('Denetle')}</button>
            {view.checkedAt && <p className="meta" role="status">{tr('Son denetim: {0}', formatDateTime(view.checkedAt))}</p>}
          </form>
          <h3>{tr('{0} kurulum adımları', name)}</h3>
          <ol className="loop-steps">
            {view.steps.map((s, i) => (
              // Durum değişince sıradaki adım açılır.
              <li key={s.code + s.status} className={s.status}>
                <details open={s.status === 'next' || s.status === 'failed' || s.status === 'running'}>
                  <summary><span>{i + 1}. {s.title}</span>{' '}<span className={s.status === 'failed' ? 'tag' : 'meta'}>{STATUS(s)}</span></summary>
                  {s.message && <p className="banner">{s.message}</p>}
                  <ul className="notes">{s.lines.map((l) => <li key={l}>{l}</li>)}</ul>
                  <p className="loop-links">{s.links.map((l) => <a key={l.url + l.name} href={l.url} target="_blank" rel="noreferrer">{l.name}</a>)}</p>
                  {s.code === 'build' && <BuildDay value={builtOn} saved={view.builtOn} change={setBuiltOn} busy={busy} save={(value) => save({ builtOn: value })} />}
                  {s.by !== 'github' && (
                    <label className="tick"><input type="checkbox" checked={view.done.includes(s.code)} disabled={busy}
                      onChange={() => save({ done: view.done.includes(s.code) ? view.done.filter((c) => c !== s.code) : [...view.done, s.code] })} /><span>{tr('Bu adımı tamamladım')}</span></label>
                  )}
                </details>
              </li>
            ))}
          </ol>
          {view.build && <p className={view.build.status === 'ok' ? 'meta' : 'banner'}>{buildText(view)}</p>}
        </>
      )}
      <p className="meta">{view.note}</p>
      <Forget busy={busy} forget={() => act(deleteLoop, close)} />
    </div>
  );
}

function BuildDay({ value, saved, change, busy, save }: { value: string; saved?: string; change: (value: string) => void; busy: boolean; save: (value?: string) => void }) {
  return (
    <div>
      <label>{tr('Derleme günü (denetim kullanmıyorsanız)')}<input type="date" value={value} onChange={(e) => change(e.target.value)} /></label>
      <p className="meta">{tr('Süre bu günden 90 gün sonra dolar; 30, 7 ve 1 gün kala hatırlatılır.')}</p>
      <button disabled={busy || value === (saved ?? '')} onClick={() => save(value || undefined)}>{tr('Günü kaydet')}</button>
    </div>
  );
}

function Forget({ busy, forget }: { busy: boolean; forget: () => void }) {
  const [asking, setAsking] = useState(false);
  if (!asking) return <button disabled={busy} onClick={() => setAsking(true)}>{tr('Kurulum kaydını sil')}</button>;
  return (
    <section className="banner" aria-label={tr('Silme onayı')}>
      <p>{tr('İşaretleriniz ve GitHub adınız bu günlükten silinir, süre hatırlatması durur. Telefondaki Loop veya Trio\'ya dokunulmaz.')}</p>
      <button disabled={busy} onClick={forget}>{tr('Evet, sil')}</button>
      <button disabled={busy} onClick={() => setAsking(false)}>{tr('Hayır, kalsın')}</button>
    </section>
  );
}
