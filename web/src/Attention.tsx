import { useEffect, useRef, useState } from 'react';
import { send } from './api';
import { formatTime } from './format';
import { tr } from './i18n';
import { newest } from './newest';

type Kind = 'handling' | 'help';
/** contract/openapi.yaml: AttentionView. Şeker verildiği anlamına gelmez, kimsenin uyarısını susturmaz. */
interface Signal { id: string; kind: Kind; person: string; mine: boolean; at: string; until: string }

const REFRESH_MS = 30_000;
const LABELS = () => ({ handling: tr('Ben ilgileniyorum'), help: tr('Bakabilir misiniz?') });

function title({ kind, mine, person }: Signal): string {
  if (mine) return kind === 'handling' ? tr('İlgilendiğinizi haber verdiniz') : tr('Yardım istediniz');
  return kind === 'handling' ? tr('{0} ilgileniyor', person) : tr('{0} bakmanızı istiyor', person);
}

/** Şeker düştüğünde kimin ilgilendiği. Oturumun bittiğini günün kendi yenilemesi fark eder. */
export function AttentionCard() {
  const [signal, setSignal] = useState<Signal>();
  const [problem, setProblem] = useState<string>();
  const [busy, setBusy] = useState(false);
  const start = useRef(newest());

  const load = async () => {
    const fresh = start.current();
    try {
      const response = await send('attention', 'GET', undefined, tr('Haberler alınamadı.'));
      const view: { signal?: Signal } = await response.json();
      if (!fresh()) return;
      setSignal(view.signal);
      setProblem(undefined);
    } catch {
      if (!fresh()) return;
      // Son haber güncel sanılmasın.
      setSignal(undefined);
      setProblem(tr('Haberler alınamadı.'));
    }
  };

  useEffect(() => {
    load();
    const timer = setInterval(() => { if (document.visibilityState !== 'hidden') load(); }, REFRESH_MS);
    return () => { clearInterval(timer); start.current(); };
  }, []);

  const change = async (kind?: Kind) => {
    setBusy(true);
    let failure: string | undefined;
    try {
      if (kind) await send('attention', 'PUT', { kind }, tr('Haber verildiği doğrulanamadı. Yeniden deneyin.'));
      else await send('attention', 'DELETE', undefined, tr('Geri alındığı doğrulanamadı. Yeniden deneyin.'));
    } catch (e) {
      failure = (e as Error).message;
    }
    await load();
    setBusy(false);
    if (failure) setProblem(failure);
  };

  return (
    <section className="panel attention" aria-label={tr('Kim ilgileniyor?')}>
      <h2>{tr('Kim ilgileniyor?')}</h2>
      <div role="status">
        {signal ? <><strong>{title(signal)}</strong><p className="meta">{signal.kind === 'handling'
          ? tr('Saat {0}. Şeker verildiği anlamına gelmez; şekeri izlemeyi sürdürün.', formatTime(signal.at))
          : tr('Saat {0}. Bakabilecekseniz "Ben ilgileniyorum" deyin.', formatTime(signal.at))}</p></>
          : <p className="meta">{tr('Şeker düştüğünde ilgilendiğinizi buradan yazın; şekeri izleyen diğer kişiler görür. Haber 30 dakika kalır ve kimsenin uyarısını susturmaz.')}</p>}
      </div>
      {problem && <p role="alert" className="banner">{problem}</p>}
      <div className="buttons">
        {(['handling', 'help'] as const).filter((kind) => !(signal?.mine && signal.kind === kind)).map((kind) =>
          <button key={kind} disabled={busy} onClick={() => change(kind)}>{LABELS()[kind]}</button>)}
        {signal?.mine && <button disabled={busy} onClick={() => change()}>{tr('Haberi geri al')}</button>}
      </div>
    </section>
  );
}
