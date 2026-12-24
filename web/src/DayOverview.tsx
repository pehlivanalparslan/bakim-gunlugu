import type { DayView } from './api';
import { formatNumber } from './format';

/** Günün sensör ve öğün özeti. Sunucu hesaplar; burada yorum veya uyarı rengi yoktur. */
export function DayOverview({ overview: o }: { overview: NonNullable<DayView['overview']> }) {
  const unknown = o.mealsWithoutCarbs ?? 0;
  if (o.readings === undefined && o.meals === undefined) return null;
  return (
    <section className="panel overview" aria-label="Günün özeti">
      <h2>Günün özeti</h2>
      <dl className="tiles">
        {o.readings !== undefined && (
          <>
            <Tile name="Ortalama şeker" value={o.averageMgDl} unit="mg/dL" missing="Ölçüm yok" about={o.readings ? `${o.readings} sensör ölçümü` : undefined} />
            <Tile name="En düşük – en yüksek" value={o.readings ? `${o.lowestMgDl}–${o.highestMgDl}` : undefined} unit="mg/dL" missing="Ölçüm yok" />
          </>
        )}
        {o.meals !== undefined && (
          <>
            <Tile name="Karbonhidrat" value={o.carbsG === undefined ? undefined : `${unknown ? 'en az ' : ''}${formatNumber(o.carbsG)}`} unit="g" missing={o.meals ? 'Bilinmiyor' : 'Kayıt yok'}
              about={unknown && o.carbsG !== undefined ? `${unknown} öğünün miktarı yazılmadı` : undefined} />
            <Tile name="Öğün" value={o.meals || undefined} unit="kayıt" missing="Kayıt yok" />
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
