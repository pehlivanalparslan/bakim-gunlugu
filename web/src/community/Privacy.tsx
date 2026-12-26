import { tr } from '../i18n';

/** Metin değişince sunucudaki Members.TEXTS da değişmeli; üyelerden yeniden onay istenir. */
export const Privacy = ({ contact }: { contact: string }) => (
  <>
    <p className="banner">{tr('Taslak metin. Bir hukukçu onaylamadan gerçek kişilerden veri alınmaz.')}</p>
    <ul className="notes">
      <li><strong>{tr('Veri sorumlusu')}:</strong> {contact ? tr('Verilerinizden topluluğu işleten kişi sorumludur. Başvuru adresi: {0}', contact) : tr('Topluluğu kimin işleteceği ve başvuru adresi henüz belirlenmedi.')}</li>
      <li><strong>{tr('Ne saklanır')}:</strong> {tr('Takma adınız, şifrenizin ve kurtarma kodunuzun geri çevrilemeyen özeti, yazılarınız, bildirimleriniz, engellediğiniz kişiler, hakkınızdaki denetim kararları ve bu metinleri onayladığınız zaman. 18 yaşından küçükseniz 18 olacağınız gün de saklanır.')}</li>
      <li><strong>{tr('Hangi amaçla')}:</strong> {tr('Yazılarınızı diğer üyelere göstermek, yaş alanlarını ayırmak ve topluluğu güvenli tutmak için. Reklam veya profil çıkarma için kullanılmaz.')}</li>
      <li><strong>{tr('Kim görür')}:</strong> {tr('Yazılarınızı kendi yaş alanınızdaki üyeler ve denetçiler görür. Toplantıda sesinizi katılanlar duyar; uygulama kayıt almaz.')}</li>
      <li><strong>{tr('Ne kadar')}:</strong> {tr('Sohbet iletileri 30 gün, kaldırılan yazılar ve sonuçlanan bildirimler 90 gün saklanır. Soru ve cevaplar siz silene kadar kalır.')}</li>
      <li><strong>{tr('Çerez')}:</strong> {tr('Yalnız oturumunuzu açık tutan ve isteği koruyan zorunlu çerezler kullanılır.')}</li>
      <li><strong>{tr('Haklarınız')}:</strong> {tr('Hesabım bölümünden verilerinizi indirebilir ve hesabınızı silebilirsiniz. Düzeltme ve itiraz için başvuru adresine yazabilir, sonuç alamazsanız Kişisel Verileri Koruma Kuruluna şikâyet edebilirsiniz.')}</li>
      <li>{tr('Topluluk tıbbi cihaz değildir; tanı koymaz ve tedavi önermez.')}</li>
    </ul>
  </>
);

/** Kurallar ve açık rıza ayrı ayrı onaylanır. */
export function Consents({ rules, health, onRules, onHealth }: { rules: boolean; health: boolean; onRules: (on: boolean) => void; onHealth: (on: boolean) => void }) {
  return (
    <>
      <label className="tick"><input type="checkbox" checked={rules} required onChange={(e) => onRules(e.target.checked)} />{tr('Kuralları kabul ediyorum ve aydınlatma metnini okudum.')}</label>
      <label className="tick"><input type="checkbox" checked={health} required onChange={(e) => onHealth(e.target.checked)} />{tr('Toplulukta yazdığım sağlık bilgisinin saklanmasına ve yaş alanımdaki üyelere gösterilmesine açık rıza veriyorum. Rızamı hesabımı silerek geri alabilirim.')}</label>
    </>
  );
}
