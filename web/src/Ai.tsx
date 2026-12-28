import { useEffect, useRef, useState } from 'react';
import { fetchAi, saveAi, type AiAnswer, type AiView } from './api';
import { Icon } from './Icon';
import { tr } from './i18n';

interface Comment { answer: AiAnswer; state: unknown }

/**
 * İsteğe bağlı yorum. Ekranın kendi sonucu bunu beklemez.
 * state: yorumun ait olduğu durum (yükleniyorsa undefined); değişince yorum kalkar, ücretli olduğu için kendiliğinden yeniden istenmez.
 * never: bu durumda yapay zekaya sorulmaz.
 */
export function useAi(ask: (again: boolean) => Promise<AiAnswer>, state: unknown, basis?: string, never = false) {
  const [view, setView] = useState<AiView>();
  const [comment, setComment] = useState<Comment>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const turn = useRef(0);
  const asked = useRef(false);

  const run = (again = false) => {
    const mine = ++turn.current;
    asked.current = true;
    setBusy(true);
    setComment(undefined);
    ask(again).catch((): AiAnswer => ({ by: 'rules', test: false, note: tr('Yapay zekaya ulaşılamadı. Ekrandaki sonuç uygulamanın kendi hesabıdır.'), points: [], proposals: [], retry: true, basis }))
      .then((answer) => { if (mine === turn.current) { setComment({ answer, state }); setBusy(false); } });
  };
  useEffect(() => {
    let alive = true;
    // Eski sunucuda bu adres yoktur; bölüm görünmez, ekran bugünkü gibi çalışır.
    fetchAi().then((v) => { if (alive) setView(v); }, () => {});
    return () => { alive = false; turn.current++; };
  }, []);
  useEffect(() => { if (view?.on && state !== undefined && !asked.current) run(); }, [view, state]);

  const turnOn = (on: boolean) => {
    setError(undefined);
    saveAi(on).then((next) => {
      turn.current++;
      asked.current = false;
      setBusy(false);
      setComment(undefined);
      setView(next);
    }, (e: Error) => setError(e.message));
  };
  const stale = !!comment && (comment.state !== state || (comment.answer.basis !== undefined && comment.answer.basis !== basis));
  return { view, busy, error, stale, answer: comment && !stale ? comment.answer : undefined, again: !busy && !never && (stale || !!comment && (comment.answer.by === 'ai' || comment.answer.retry)), run, turnOn };
}

/** quiet: düşük şekerde açma önerisi gösterilmez. */
export function AiPanel({ ai, quiet = false }: { ai: ReturnType<typeof useAi>; quiet?: boolean }) {
  const { view, busy, error, stale, answer, again, run, turnOn } = ai;
  if (!view || view.service === 'none' || (!view.on && (quiet || !view.mayChange))) return null;
  const consent = <ul className="notes">{view.consent.map((c) => <li key={c}>{c}</li>)}</ul>;
  const failed = error && <p role="alert" className="banner">{error}</p>;
  if (!view.on) {
    return (
      <details className="panel">
        <summary><Icon name="next" />{' '}{tr('Yapay zeka yorumu ekle (isteğe bağlı)')}</summary>
        {consent}
        {failed}
        <button type="button" onClick={() => turnOn(true)}>{tr('Kabul ediyorum, aç')}</button>
      </details>
    );
  }
  return (
    <section className="panel" aria-label={tr('Yapay zeka yorumu')}>
      <h3>{tr('Yapay zeka yorumu')}</h3>
      <div aria-live="polite">
        {busy && <p>{tr('Yapay zeka yorumluyor… Ekrandaki sonuç bunu beklemez.')}</p>}
        {stale && <p>{tr('Ölçüm veya kayıtlar değiştiği için önceki yorum kaldırıldı.')}</p>}
        {answer?.by === 'rules' && <p>{answer.note}</p>}
        {answer?.by === 'ai' && (
          <>
            {answer.test && <p className="banner">{tr('Test verisi: bu yorum uydurmadır, kayıtlarınıza bakılmadı.')}</p>}
            <p>{answer.summary}</p>
            {answer.points.length > 0 && <ul className="notes">{answer.points.map((p) => <li key={p}>{p}</li>)}</ul>}
            <p className="meta">{tr('Bunu yapay zeka yazdı ve yanılabilir. Bu bölümün dışındaki sonuçlar uygulamanın kendi hesabıdır.')}</p>
          </>
        )}
      </div>
      {failed}
      {again && <button type="button" onClick={() => run(true)}>{tr('Yeniden yorumla')}</button>}
      {view.mayChange && (
        <details>
          <summary><Icon name="next" />{' '}{tr('Ne gönderiliyor, nasıl kapatılır?')}</summary>
          {consent}
          <button type="button" onClick={() => turnOn(false)}>{tr('Yapay zekayı kapat')}</button>
        </details>
      )}
    </section>
  );
}
