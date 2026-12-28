import { useState, type ReactNode } from 'react';
import { formatDateTime } from './format';
import { tr } from './i18n';
import { appLink, inviteLink, qrPath } from './invite';

/** Davetin ne olduğu, kime verileceği ve nasıl iletileceği. children: bu davetin ne işe yaradığı. */
export function InviteCard({ code, validUntil, children }: { code: string; validUntil: string; children: ReactNode }) {
  const [told, setTold] = useState<string>();
  const link = inviteLink(code);
  const qr = qrPath(link);
  // Kişi paylaşım penceresini kapatırsa hata gösterilmez.
  const share = () => { navigator.share({ title: tr('Bakım Günlüğü daveti'), url: link }).catch(() => {}); };
  const copy = () => { navigator.clipboard.writeText(link).then(() => setTold(tr('Bağlantı kopyalandı.')), () => setTold(tr('Kopyalanamadı; bağlantıyı seçip kendiniz kopyalayın.'))); };
  return (
    <>
      {children}
      <p><strong>{tr('Yalnız davet ettiğiniz kişiye gönderin.')}</strong> {tr('Bağlantı bir kez kullanılır ve {0} zamanına kadar geçerlidir. Bu pencereyi kapatınca bir daha gösterilmez; gerekirse yenisini alırsınız.', formatDateTime(validUntil))}</p>
      <div className="buttons">
        {'share' in navigator && <button type="button" className="primary" onClick={share}>{tr('Bağlantıyı gönder')}</button>}
        {navigator.clipboard && <button type="button" onClick={copy}>{tr('Bağlantıyı kopyala')}</button>}
      </div>
      {told && <p role="status">{told}</p>}
      <p className="link">{link}</p>
      <svg className="qr" role="img" aria-label={tr('Davet bağlantısının kare kodu')} viewBox={`0 0 ${qr.size} ${qr.size}`}><path d={qr.path} /></svg>
      <p className="meta">{tr('Kişi yanınızdaysa telefonunun kamerasını kare koda tutması yeterlidir.')}</p>
      <p>{tr('Bağlantı açılmıyorsa giriş ekranında "Davet kodum var"ı seçip bu kodu yazar:')}</p>
      <p className="big code">{code}</p>
    </>
  );
}

/** Davet telefonda açıldıysa: uygulama yüklüyse orada, değilse bu sayfada sürer. */
export const OpenInApp = ({ code }: { code: string }) => (
  <section className="panel stack" aria-label={tr('Uygulamada aç')}>
    <a className="out button" href={appLink(code)}>{tr('Uygulamada aç')}</a>
    <p className="meta">{tr('Bakım Günlüğü bu telefonda yüklüyse daveti orada kabul edin. Yüklü değilse bu sayfadan devam edin; uygulamayı sizi davet eden kişiden isteyebilirsiniz.')}</p>
  </section>
);
