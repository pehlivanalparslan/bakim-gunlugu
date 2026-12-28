import { useWhose } from './diary';
import { tr } from './i18n';

/** Kayıt pencerelerinin başında: kaydın hangi kişinin günlüğüne gideceği. Tek günlüklü sunucuda görünmez. */
export function Whose() {
  const person = useWhose();
  return person === undefined ? null : <p className="whose">{tr('Günlük:')} <strong>{person}</strong></p>;
}
