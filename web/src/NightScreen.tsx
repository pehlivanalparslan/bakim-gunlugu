import { newest } from './newest';
import { useEffect, useRef, useState } from 'react';
import { SignedOut } from './api';
import { formatAge, formatTime } from './format';
import { tr } from './i18n';
import { BREAK_MS, depth, levelOf, levelText, limitsNote, limitsOf, outside, TICKS, URGENT, type Limits } from './limits';
import { fetchScreen, leaveScreen, type ScreenView, type Trend } from './screenApi';

const REFRESH_MS = 30_000;
const TICK_MS = 10_000;
const MINUTE = 60_000;
const STALE_MS = 15 * MINUTE;
const HISTORY_MS = 3 * 60 * MINUTE;
const DIM_KEY = 'gece-ekrani-los';

const TRENDS = (): Record<Trend, [angle: number, double: boolean, text: string]> => ({
  doubleUp: [-90, true, tr('çok hızlı yükseliyor')], up: [-90, false, tr('hızlı yükseliyor')], slightUp: [-45, false, tr('yükseliyor')], flat: [0, false, tr('sabit')],
  slightDown: [45, false, tr('düşüyor')], down: [90, false, tr('hızlı düşüyor')], doubleDown: [90, true, tr('çok hızlı düşüyor')],
});

const valueText = (mgDl: number): [string, string] => mgDl < 40 ? [tr('DÜŞÜK'), tr('40 altı')] : mgDl > 400 ? [tr('YÜKSEK'), tr('400 üstü')] : [String(mgDl), 'mg/dL'];

/** Ekranı açık tutar. Tarayıcı desteklemiyorsa veya reddederse false; sekme geri gelince yeniden istenir. */
function useAwake() {
  const [awake, setAwake] = useState(true);
  useEffect(() => {
    let lock: WakeLockSentinel | undefined;
    let ended = false;
    const ask = async () => {
      if (document.visibilityState === 'hidden') return;
      try {
        lock = await navigator.wakeLock.request('screen');
        if (ended) void lock.release();
        else setAwake(true);
      } catch { if (!ended) setAwake(false); }
    };
    void ask();
    document.addEventListener('visibilitychange', ask);
    return () => { ended = true; document.removeEventListener('visibilitychange', ask); void lock?.release(); };
  }, []);
  return awake;
}

/** Gece ve televizyon ekranı: uzaktan okunan değer, yönü, saati ve son 3 saat. Eşlenmiş cihazda giriş ekranının yerine açılır. */
export function NightScreen({ onLeft }: { onLeft: () => void }) {
  const [got, setGot] = useState<{ view: ScreenView; at: number }>();
  const [offline, setOffline] = useState(false);
  const [clock, setClock] = useState(() => performance.now());
  const [dim, setDim] = useState(() => localStorage.getItem(DIM_KEY) === '1');
  const [leaving, setLeaving] = useState(false);
  const [error, setError] = useState<string>();
  const awake = useAwake();
  const left = useRef(onLeft);
  left.current = onLeft;

  useEffect(() => {
    let ended = false;
    const start = newest();
    const load = () => {
      const fresh = start();
      // Yanıt yolda beklediyse ölçüm o kadar daha eskidir; süre istekten sayılır.
      const at = performance.now();
      return fetchScreen().then(
        (view) => { if (!ended && fresh()) { setGot({ view, at }); setClock(performance.now()); setOffline(false); } },
        (e) => { if (ended || !fresh()) return; if (e instanceof SignedOut) left.current(); else setOffline(true); },
      );
    };
    void load();
    const refresh = setInterval(load, REFRESH_MS);
    // Sunucuya ulaşılamasa da ölçümün yaşı ilerler.
    const tick = setInterval(() => setClock(performance.now()), TICK_MS);
    return () => { ended = true; clearInterval(refresh); clearInterval(tick); };
  }, []);

  // Televizyonun saati yanlış olabilir: sunucunun saati, üstüne burada geçen süre.
  const now = got && Date.parse(got.view.now) + Math.max(0, clock - got.at);
  const last = got?.view.readings.at(-1);
  const age = last && now !== undefined ? Math.floor((now - Date.parse(last.at)) / MINUTE) : 0;
  const stale = !!last && now !== undefined && now - Date.parse(last.at) > STALE_MS;
  const trend = got?.view.trend && !stale ? TRENDS()[got.view.trend] : undefined;
  const [value, unit] = last ? valueText(last.mgDl) : ['', ''];
  const limits = limitsOf(got?.view.target);
  // Aynı yerde duran parlak rakam televizyonda iz bırakabilir; içerik birkaç dakikada bir biraz kayar.
  const step = now === undefined ? 0 : Math.floor(now / (5 * MINUTE)) % 4;

  return (
    <main className={dim ? 'night dim' : 'night'}>
      <h1 className="hidden-text">{tr('Gece ekranı')}</h1>
      <div className="night-body" style={{ transform: `translate(${[0, 1, 1, 0][step]}vmin, ${[0, 0, 1, 1][step]}vmin)` }}>
        {!got && <p className="night-note" role="status">{offline ? tr('Sunucuya ulaşılamadı. Yeniden deneniyor.') : tr('Yükleniyor…')}</p>}
        {got && !last && <p className="night-note">{tr('Son 3 saatte ölçüm yok. Şeker için sensörün kendi uygulamasına bakın.')}</p>}
        {got && last && now !== undefined && (
          <>
            <div className={stale ? 'night-value stale' : 'night-value'}>
              <strong>{value}</strong>
              {trend && <Arrow angle={trend[0]} double={trend[1]} />}
              <span>{[unit, trend?.[2], !stale && unit === 'mg/dL' && levelText(levelOf(last.mgDl, limits))].filter(Boolean).join(', ')}</span>
            </div>
            <p className="night-time">{stale ? <><b>{tr('Güncel değil')}</b> · {formatTime(last.at)} · {formatAge(age)}</> : <>{formatAge(Math.max(0, age))} · {tr('Ölçüm {0}', formatTime(last.at))}</>}</p>
            {stale && <p className="night-warning" role="alert">{tr('Yeni ölçüm gelmiyor. Şu anki değer için sensörün kendi uygulamasına bakın.')}</p>}
            {offline && <p className="night-warning" role="alert">{tr('Sunucuya ulaşılamadı. Yeniden deneniyor.')}</p>}
            <Chart readings={got.view.readings} now={now} limits={limits} />
          </>
        )}
      </div>
      <footer className="night-foot">
        <p>{now !== undefined && <b>{formatTime(new Date(now).toISOString())}</b>} {tr('Bu ekran alarm vermez; sensörün kendi uygulamasını açık tutun.')}
          {!awake && ` ${tr('Tarayıcı ekranı açık tutamıyor; cihazın uyku ayarını kapatın.')}`}</p>
        {error && <p role="alert">{error}</p>}
        {leaving ? (
          <span>{tr('Yeniden açmak için yeni kod gerekir.')}{' '}
            <button onClick={() => leaveScreen().then(onLeft, (e: Error) => { setLeaving(false); if (e instanceof SignedOut) onLeft(); else setError(e.message); })}>{tr('Evet, kapat')}</button>{' '}
            <button onClick={() => setLeaving(false)}>{tr('Vazgeç')}</button></span>
        ) : (
          <span><button aria-pressed={dim} onClick={() => { setDim(!dim); try { localStorage.setItem(DIM_KEY, dim ? '0' : '1'); } catch { /* Saklanamazsa bu açılışta geçerlidir. */ } }}>{tr('Loş')}</button>{' '}
            <button onClick={() => { setError(undefined); setLeaving(true); }}>{tr('Ekranı kapat')}</button></span>
        )}
      </footer>
    </main>
  );
}

const Arrow = ({ angle, double }: { angle: number; double: boolean }) => (
  <svg aria-hidden="true" viewBox="0 0 24 24" className="night-arrow" style={{ transform: `rotate(${angle}deg)` }}>
    <path d={double ? 'M3 12h15M12 6l6 6-6 6M7 6l6 6-6 6' : 'M4 12h16M13 5l7 7-7 7'} />
  </svg>
);

/** Son 3 saat. Ölçüsüz çizilir ve ekrana göre uzar; çizgi kalınlığı değişmez. */
function Chart({ readings, now, limits }: { readings: ScreenView['readings']; now: number; limits: Limits }) {
  const width = 1000, height = 300;
  const values = readings.map((r) => r.mgDl);
  const x = (t: number) => ((t - (now - HISTORY_MS)) / HISTORY_MS) * width;
  const y = (v: number) => depth(v) * height;
  const dots: Record<string, string> = {};
  let path = '', before = 0;
  for (const r of readings) {
    const t = Date.parse(r.at);
    if (t < now - HISTORY_MS) continue;
    path += `${t - before <= BREAK_MS ? 'L' : 'M'}${x(t).toFixed(1)} ${y(r.mgDl).toFixed(1)}`;
    const level = levelOf(r.mgDl, limits);
    dots[level] = `${dots[level] ?? ''}M${x(t).toFixed(1)} ${y(r.mgDl).toFixed(1)}h0`;
    before = t;
  }
  const parts = outside(readings.map((r) => ({ t: Date.parse(r.at), value: r.mgDl })).filter((p) => p.t >= now - HISTORY_MS), limits, x, y);
  // Tam saatler: Türkiye saatiyle UTC'nin dakikaları aynıdır.
  const hours = [0, 1, 2].map((i) => (Math.floor(now / (60 * MINUTE)) - i) * 60 * MINUTE).filter((t) => t > now - HISTORY_MS);
  return (
    <figure className="night-chart">
      <div className="night-plot" role="img" aria-label={tr('Son 3 saat: en düşük {0}, en yüksek {1} mg/dL.', Math.min(...values), Math.max(...values))}>
        <svg viewBox={`0 0 ${width} ${height}`} preserveAspectRatio="none" aria-hidden="true">
          <rect x="0" y={y(limits.high)} width={width} height={y(limits.low) - y(limits.high)} className="band" />
          {hours.map((t) => <path key={t} d={`M${x(t)} 0V${height}`} className="grid" />)}
          <path d={`M0 ${y(URGENT)}H${width}`} className="urgent-line" />
          {parts.map((p) => <path key={p.area} d={p.area} className={`beyond ${p.level}`} />)}
          <path d={path} className="line" />
          {parts.map((p) => <path key={p.line} d={p.line} className={`beyond-line ${p.level}`} />)}
          {Object.entries(dots).map(([level, d]) => <path key={level} d={d} className={`night-dots ${level}`} />)}
        </svg>
        {TICKS.map((v) => <span key={v} aria-hidden="true" className="night-level" style={{ top: `${(y(v) / height) * 100}%` }}>{v}</span>)}
        {hours.map((t) => <span key={t} aria-hidden="true" className="night-hour" style={{ left: `${(x(t) / width) * 100}%` }}>{formatTime(new Date(t).toISOString())}</span>)}
      </div>
      <figcaption>{limitsNote(limits)}</figcaption>
    </figure>
  );
}
