import type { DayView } from './api';
import { formatNumber } from './format';
import { tr } from './i18n';

/** Günün sensör ve öğün özeti. Sunucu hesaplar; burada yorum veya uyarı rengi yoktur. */
export function DayOverview({ overview: o }: { overview: NonNullable<DayView['overview']> }) {
  const unknown = o.mealsWithoutCarbs ?? 0;
  if (o.readings === undefined && o.meals === undefined) return null;
  return (
    <section className="panel overview" aria-label={tr('Günün özeti')}>
      <h2>{tr('Günün özeti')}</h2>
      <dl className="tiles">
        {o.readings !== undefined && (
          <>
            <Tile name={tr('Ortalama şeker')} value={o.averageMgDl} unit="mg/dL" missing={tr('Ölçüm yok')} about={o.readings ? tr('{0} sensör ölçümü', o.readings) : undefined} />
            <Tile name={tr('En düşük – en yüksek')} value={o.readings ? `${o.lowestMgDl}–${o.highestMgDl}` : undefined} unit="mg/dL" missing={tr('Ölçüm yok')} />
          </>
        )}
        {o.meals !== undefined && (
          <>
            <Tile name={tr('Karbonhidrat')} value={o.carbsG === undefined ? undefined : `${unknown ? tr('en az ') : ''}${formatNumber(o.carbsG)}`} unit="g" missing={o.meals ? tr('Bilinmiyor') : tr('Kayıt yok')}
              about={unknown && o.carbsG !== undefined ? tr('{0} öğünün miktarı yazılmadı', unknown) : undefined} />
            <Tile name={tr('Öğün')} value={o.meals || undefined} unit={tr('kayıt')} missing={tr('Kayıt yok')} />
          </>
        )}
      </dl>
    </section>
  );
}

function Tile({ name, value, unit, missing, about }: { name: string; value?: number | string; unit: string; missing: string; about?: string }) {
  return (
    <div>
      <dt className="meta">{name}</dt>
      <dd>{value === undefined ? <small>{missing}</small> : <>{value} <small>{unit}</small></>}{about && <span className="meta">{about}</span>}</dd>
    </div>
  );
}
