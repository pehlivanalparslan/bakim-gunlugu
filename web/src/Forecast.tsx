import { useEffect, useState } from 'react';
import { fetchForecast, type Forecast } from './api';
import { formatTime } from './format';
import { tr } from './i18n';
import { URGENT } from './limits';
import { setPrefs, usePrefs } from './prefs';

/** version değişince yeniden sorulur; yanıt gelene kadar öncekisi kalır, alınamazsa o da gösterilmez. */
export function useForecast(wanted: boolean, version: string) {
  const [found, setFound] = useState<Forecast>();
  useEffect(() => {
    if (!wanted) return;
    const abort = new AbortController();
    fetchForecast(abort.signal).then(
      (forecast) => { if (!abort.signal.aborted && Array.isArray(forecast?.points)) setFound(forecast); },
      () => { if (!abort.signal.aborted) setFound(undefined); },
    );
    return () => abort.abort();
  }, [wanted, version]);
  return wanted ? found : undefined;
}

/** Tahminin neye dayandığı ve açma kapama düğmesi. */
export function ForecastNote({ forecast }: { forecast?: Forecast }) {
  const { forecast: on } = usePrefs();
  const last = forecast?.points.at(-1);
  const low = forecast?.points.find((p) => p.mgDl < URGENT);
  return (
    <div className="forecast-note">
      <label className="tick"><input type="checkbox" role="switch" checked={on} onChange={(e) => setPrefs({ forecast: e.target.checked })} />{tr('Tahmini seyir')}</label>
      {on && forecast && <>
        {low && <p className="banner">{tr("Tahmin {0} dakika içinde 70'in altına iniyor. Hızlı karbonhidratı hazırlayın ve yeniden ölçün.", low.minutes)}</p>}
        {last && forecast.start
          ? <p className="meta">{tr('{0} ölçümünden sonraki {1} dakika. Kullanılan: {2}.', formatTime(forecast.start.at), last.minutes, forecast.used.join(', '))}</p>
          : <p className="meta">{tr('Şu an çizilmiyor: {0}', forecast.missing.join(' '))}</p>}
        {last && !!forecast.missing.length && <p className="meta">{tr('Yalnız yakın süre çiziliyor: {0}', forecast.missing.join(' '))}</p>}
        {last && <p className="meta">{tr('Bilgi içindir; doz için kullanmayın, düşük uyarısının yerine geçmez. Açık renkli alan, benzetimde on ölçümün sekizinin kaldığı aralıktır.')}</p>}
      </>}
    </div>
  );
}
