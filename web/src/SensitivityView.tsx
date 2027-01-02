import type { Sensitivity, SensitivityGroup } from './api';
import { formatNumber, formatShortDay } from './format';
import { Icon } from './Icon';
import { tr } from './i18n';

const measured = (g: SensitivityGroup) => g.lowMgDl !== undefined && g.highMgDl !== undefined;

/** 1 ünitenin şekeri ne kadar düşürdüğü. Hiçbir ayarı değiştirmez; metinler ve hesap sunucudadır. */
export function SensitivityView({ sensitivity: s, personal }: { sensitivity: Sensitivity; personal: boolean }) {
  // Bütün çubuklar aynı ölçekte çizilir ki karşılaştırılabilsin.
  const all = [...s.hours, ...s.periods, ...s.links.flatMap((l) => l.groups)].filter(measured);
  const scale = Math.max(1, ...all.flatMap((g) => [g.highMgDl!, g.currentMgDl ?? 0])) * 1.05;
  return (
    <>
      <p className="meta full">{tr('{0} – {1}, {2} uygun düzeltme.', formatShortDay(s.from), formatShortDay(s.to), s.records)}{!personal && tr(' Sentetik örnek veri.')}</p>
      {s.blocked ? <p className="banner full">{s.blocked}</p> : (
        <>
          <Groups title={tr('Günün saatlerine göre')} note={tr('1 ünite insülinin 4 saatte düşürdüğü şeker. Büyük değer, daha yüksek duyarlılık demektir.')} groups={s.hours} scale={scale} />
          <Groups title={tr('Zaman içinde')} groups={s.periods} scale={scale} />
          {s.links.map((l) => <Groups key={l.title} title={l.title} note={l.text} groups={l.groups} scale={scale} />)}
          <section className="panel full" aria-label={tr('Bu sonuç nasıl okunur?')}>
            <h2>{tr('Bu sonuç nasıl okunur?')}</h2>
            <ul className="notes">{s.notes.map((n) => <li key={n}>{n}</li>)}</ul>
            {s.skipped.length > 0 && (
              <details>
                <summary><Icon name="next" />{' '}{tr('Kullanılmayan kayıtlar ({0})', s.skipped.reduce((n, k) => n + k.count, 0))}</summary>
                <ul className="notes">{s.skipped.map((k) => <li key={k.text}>{k.text}: {k.count}</li>)}</ul>
              </details>
            )}
          </section>
        </>
      )}
    </>
  );
}

function Groups({ title, note, groups, scale }: { title: string; note?: string; groups: SensitivityGroup[]; scale: number }) {
  const at = (v: number) => `${(100 * v) / scale}%`;
  return (
    <section className="panel" aria-label={title}>
      <h2>{title}</h2>
      {note && <p>{note}</p>}
      <ul className="sensitivity">
        {groups.map((g) => (
          <li key={g.title}>
            <p><strong>{g.title}</strong>{measured(g) && <strong>{tr('{0}–{1} mg/dL', formatNumber(g.lowMgDl!), formatNumber(g.highMgDl!))}</strong>}</p>
            {measured(g) && (
              <div className="span" aria-hidden="true">
                <span style={{ left: at(g.lowMgDl!), width: at(g.highMgDl! - g.lowMgDl!) }} />
                {g.currentMgDl !== undefined && <i style={{ left: at(g.currentMgDl) }} />}
              </div>
            )}
            <p className="meta">{g.text}</p>
          </li>
        ))}
      </ul>
      {groups.some((g) => measured(g) && g.currentMgDl !== undefined) && <p className="meta">{tr('Dikey çizgi, girdiğiniz İDF.')}</p>}
    </section>
  );
}
