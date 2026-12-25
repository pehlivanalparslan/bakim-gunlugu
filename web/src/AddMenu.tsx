import { useEffect, useState } from 'react';
import type { EntryType } from './api';
import { fetchCare, type CareView } from './careApi';
import { CareForm, type FormRequest } from './CareForms';
import { Sheet } from './careParts';
import { MeasureForm } from './Health';
import { fetchHealth, type HealthView } from './healthApi';
import { Icon, type IconName } from './Icon';
import { useMay, useOwner, type Permission } from './me';
import { SleepForm } from './SleepAndVisit';
import { tr } from './i18n';
import type { Addable } from './voice';

type Target = { entry: EntryType } | { care: FormRequest } | { measure: string } | { sleep: true };
interface Choice { say?: Addable; title: string; icon: IconName; target: Target; needs: Permission[]; owner?: boolean }

const MAIN = (): Choice[] => [
  { title: tr('Öğün'), icon: 'meal', target: { entry: 'meal' }, needs: ['meals'] },
  { title: tr('Şeker'), icon: 'fingerstick', target: { entry: 'fingerstick' }, needs: ['glucose'] },
  { title: tr('İnsülin'), icon: 'insulin', target: { entry: 'insulin' }, needs: ['insulin'] },
];
const OTHER = (): Choice[] => [
  { say: 'exercise', title: tr('Egzersiz'), icon: 'exercise', target: { care: { kind: 'exercise' } }, needs: ['care'] },
  { say: 'hypo', title: tr('Düşük şeker belirtisi'), icon: 'hypo', target: { care: { kind: 'hypo' } }, needs: ['care'] },
  { say: 'ketone', title: tr('Keton'), icon: 'ketone', target: { care: { kind: 'ketone' } }, needs: ['care'] },
  { say: 'medicine', title: tr('İlaç'), icon: 'medicine', target: { care: { kind: 'medicine' } }, needs: ['care'] },
  { say: 'change', title: tr('Set veya sensör'), icon: 'change', target: { care: { kind: 'change' } }, needs: ['care'] },
  { say: 'sleep', title: tr('Uyku'), icon: 'sleep', target: { sleep: true }, needs: ['care'], owner: true },
  { say: 'weight', title: tr('Kilo'), icon: 'weight', target: { measure: 'weight' }, needs: ['health'] },
  { say: 'pressure', title: tr('Tansiyon'), icon: 'pressure', target: { measure: 'bloodPressure' }, needs: ['health'] },
  { say: 'hba1c', title: 'HbA1c', icon: 'lab', target: { care: { kind: 'checkup', test: 'hba1c' } }, needs: ['care'] },
  { say: 'note', title: tr('Not'), icon: 'note', target: { care: { kind: 'note' } }, needs: ['care'], owner: true },
];

/** Sesle istenen türü kişi ekleyebilir mi? */
export function useAddable() {
  const may = useMay();
  const owner = useOwner();
  return (what: Addable) => OTHER().some((c) => c.say === what && may('write', ...c.needs) && (!c.owner || owner));
}

/** Her kayıt türünü açan tek liste. Öğün, şeker ve insülin günlüğün kendi formunda, ötekiler burada açılır. */
export function AddMenu({ personal, start, onEntry, onClose, onDone }: { personal: boolean; start?: Addable; onEntry: (type: EntryType) => void; onClose: () => void; onDone: (notice: string) => void }) {
  const may = useMay();
  const owner = useOwner();
  const [target, setTarget] = useState<Target | undefined>(() => OTHER().find((c) => start && c.say === start)?.target);
  const allowed = (list: Choice[]) => list.filter((c) => may('write', ...c.needs) && (!c.owner || owner));
  const pick = ({ target }: Choice) => ('entry' in target ? onEntry(target.entry) : setTarget(target));
  if (target) return <Form target={target} personal={personal} onClose={onClose} onDone={onDone} />;
  const main = allowed(MAIN()), other = allowed(OTHER());
  const buttons = (list: Choice[]) => list.map((c) => (
    <button key={c.title} type="button" onClick={() => pick(c)}><span className={`kind ${c.icon}`}><Icon name={c.icon} size={19} /></span>{c.title}</button>
  ));
  return (
    <Sheet title={tr('Ne eklenecek?')} onClose={onClose}>
      {!main.length && !other.length && <p>{tr('Ekleyebileceğiniz kayıt türü sizinle paylaşılmadı.')}</p>}
      {main.length > 0 && <div className="choices main">{buttons(main)}</div>}
      {other.length > 0 && <div className="choices">{buttons(other)}</div>}
    </Sheet>
  );
}

/** Form, bölümünün güncel verisiyle açılır: önceki süreler, stok ve ölçü türleri oradan gelir. */
function Form({ target, personal, onClose, onDone }: { target: Target; personal: boolean; onClose: () => void; onDone: (notice: string) => void }) {
  const [care, setCare] = useState<CareView>();
  const [health, setHealth] = useState<HealthView>();
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const measure = 'measure' in target;
  useEffect(() => {
    const abort = new AbortController();
    setFailed(false);
    (measure ? fetchHealth(abort.signal).then(setHealth) : fetchCare(abort.signal).then(setCare)).catch(() => { if (!abort.signal.aborted) setFailed(true); });
    return () => abort.abort();
  }, [measure, attempt]);

  if ('care' in target && care) return <CareForm request={target.care} view={care} personal={personal} onClose={onClose} onDone={(notice) => onDone(tr('{0} Bakım bölümünde görünür.', notice))} />;
  if ('sleep' in target && care) {
    return <SleepForm now={personal ? new Date().toISOString() : care.now} onClose={onClose} onDone={() => onDone(tr('Uyku kaydedildi. Rapor bölümünde görünür.'))} />;
  }
  return (
    <Sheet title={measure ? tr('Değer ekle') : tr('Kayıt ekle')} onClose={onClose}>
      {'measure' in target && health && (
        <>
          {!personal && <p className="banner">{tr('Örnek kip: giriş koruması yok. Gerçek belge veya sağlık verisi eklemeyin.')}</p>}
          <MeasureForm view={health} type={target.measure} onDone={(notice) => onDone(tr('{0} Bakım bölümünde görünür.', notice))} />
        </>
      )}
      {failed && <p role="alert" className="banner">{tr('Form açılamadı: sunucudan veri alınamadı.')}{' '}<button onClick={() => setAttempt((n) => n + 1)}>{tr('Yeniden dene')}</button></p>}
      {!failed && !health && <p role="status">{tr('Yükleniyor…')}</p>}
    </Sheet>
  );
}
