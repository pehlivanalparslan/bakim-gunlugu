import { tr } from '../i18n';

export const Rules = () => (
  <ul className="notes">
    <li>{tr('Saygılı olun. Hakaret, taciz, tehdit ve ayrımcılık yasaktır.')}</li>
    <li>{tr('Başkasına insülin dozu söylemeyin. Kendi deneyiminizi anlatın, tedavi kararını sağlık ekibine bırakın.')}</li>
    <li>{tr('Kendinizin veya başkasının gerçek adını, okulunu, adresini, telefonunu ve hesabını yazmayın.')}</li>
    <li>{tr('İlaç, insülin, sensör ve malzeme satmayın, istemeyin.')}</li>
    <li>{tr('Çocuklara yönelik cinsel içerik ve çocuklarla özelden görüşme girişimi kesinlikle yasaktır; hesap kapatılır ve yetkililere bildirilir.')}</li>
    <li>{tr('Kurala uymayan yazı kaldırılır, üye askıya alınabilir. Nedenini görür ve itiraz edebilirsiniz.')}</li>
  </ul>
);
