import { useState } from 'react';
import { giveConsent, signOut, withdrawConsent, type Session } from './api';
import { formatDateTime } from './format';
import { tr } from './i18n';

export type ConsentInfo = NonNullable<Session['consent']>;

/** Metin değişince sunucudaki Consent.TEXTS da değişmeli; günlük sahibinden yeniden onay istenir. */
export const Privacy = ({ info }: { info: ConsentInfo }) => (
  <>
    <p className="banner">{tr('Taslak metin. Hukukçu incelemedi.')}</p>
    <ul className="notes">
      <li><strong>{tr('Veri sorumlusu')}:</strong> {tr('Sunucuyu işleten kişi. Adı ve başvuru adresi: {0}', info.controller)}</li>
      <li><strong>{tr('Ne saklanır')}:</strong> {tr('Eklediğiniz veya telefonun aktardığı şeker, insülin, öğün, bakım, sağlık ölçümü ve belge kayıtları; paylaştığınız kişilerin adı, izinleri ve hangi bölüme ne zaman baktıkları; şifrelerin geri çevrilemeyen özeti; bu metni onayladığınız zaman.')}</li>
      <li><strong>{tr('Giriş')}:</strong> {tr('Google veya Apple ile girerseniz o şirket uygulamaya girdiğinizi bilir; bize adınız, e-postanız ve hesabınızın numarası gelir. E-postayla girerseniz adresiniz doğrulama kodunu gönderen posta hizmetine gider. Hiçbirine sağlık kaydı gitmez.')}</li>
      <li><strong>{tr('Sensör hesabınız')}:</strong> {tr('Girişi telefonunuzda kalır. Yalnız "Uzaktan güncelle" özelliğini siz açarsanız sunucuya da şifreli yazılır; kapatınca silinir.')}</li>
      <li><strong>{tr('Hangi amaçla')}:</strong> {tr('Günlüğü, raporu ve sizin girdiğiniz ayarlarla yapılan doz hesabını göstermek için. Reklam veya profil çıkarma için kullanılmaz, satılmaz.')}</li>
      <li><strong>{tr('Nerede durur')}:</strong> {tr('{0}. Veri Türkiye dışında olabilir. Kayıtların içeriği şifreli saklanır; sunucuyu işleten kişi anahtara sahip olduğu için teknik olarak açabilir.', info.place)}</li>
      <li><strong>{tr('Kim görür')}:</strong> {tr('Günlükte siz ve izin verdiğiniz kişiler. Başka bir kişinin günlüğü ayrı veritabanı alanında ve ayrı anahtarla durur. Aşağıdaki şirketlere yalnız o özelliği kullanırsanız veri gider.')}</li>
      <li><strong>{tr('Yapay zeka')}:</strong> {tr('Bu özellik açıksa ABD\'deki Anthropic\'e şeker, insülin, karbonhidrat ve doz ayarlarınız adınız olmadan gider. Açmadan önce onayınız ayrıca istenir. Öğün fotoğrafından karbonhidrat tahmini isterseniz fotoğraf da oraya gider.')}</li>
      <li><strong>{tr('Bildirimler')}:</strong> {tr('Kilit ekranını uzaktan güncellemeyi veya telefona uyarıyı açarsanız şeker değeri ve günlükteki ad, bildirim olarak ABD\'deki Apple üzerinden geçer.')}</li>
      <li><strong>{tr('Sensör üreticisi')}:</strong> {tr('"Uzaktan güncelle" açıksa sunucu, ölçümü almak için sensörünüzün üreticisine veya Nightscout adresinize sizin girişinizle bağlanır. Kayıtlarınızı oraya göndermez.')}</li>
      <li><strong>{tr('Ne kadar')}:</strong> {tr('Kayıtlar siz silene kadar durur. Silinen kayıt, yedekler eskiyip silinene kadar en çok 35 gün yedekte kalır.')}</li>
      <li><strong>{tr('Haklarınız')}:</strong> {tr('Bilgi, düzeltme, kopya ve bütün günlüğün silinmesini başvuru adresinden isteyebilir, sonuç alamazsanız Kişisel Verileri Koruma Kuruluna şikâyet edebilirsiniz. Onayınızı Paylaşım bölümünden geri alabilirsiniz.')}</li>
      <li>{tr('Bu uygulama tıbbi cihaz değildir. Doz kararını siz ve sağlık ekibiniz verirsiniz.')}</li>
    </ul>
  </>
);

/** Giriş ekranında, daha hesap açmadan okunur. */
export const PrivacyNotice = ({ info }: { info: ConsentInfo }) => <details className="panel"><summary>{tr('Aydınlatma metni')}</summary><Privacy info={info} /></details>;

/** Onaydan önce hiçbir kayıt ekranı açılmaz; sunucu da kabul etmez. Onayı yalnız günlük sahibi verir. */
export function ConsentScreen({ info, owner, onDone }: { info: ConsentInfo; owner: boolean; onDone: () => void }) {
  const [health, setHealth] = useState(false);
  const [abroad, setAbroad] = useState(false);
  const [entitled, setEntitled] = useState(false);
  const [error, setError] = useState<string>();
  const failed = (e: Error) => setError(e.message);
  return (
    <main className="signin">
      <h1>{tr('Aydınlatma ve açık rıza')}</h1>
      <Privacy info={info} />
      {!owner && <p>{tr('Günlük sahibi bu metni onaylayınca sizinle paylaşılan bölümler açılır.')}</p>}
      {owner && (
        <form className="panel" onSubmit={(e) => { e.preventDefault(); giveConsent(info.version).then(onDone, failed); }}>
          <p>{tr('Onaylamak zorunda değilsiniz; onaylamazsanız hiçbir sağlık kaydı alınmaz.')}</p>
          <Tick on={health} turn={setHealth} text={tr('Sağlık verilerimin yukarıdaki amaçlarla saklanmasına ve işlenmesine açık rıza veriyorum.')} />
          <Tick on={abroad} turn={setAbroad} text={tr('Bu verilerin yukarıda yazan yerde, Türkiye dışında saklanmasına açık rıza veriyorum.')} />
          <Tick on={entitled} turn={setEntitled} text={tr('Kayıtlar bana veya velisi ya da vasisi olduğum kişiye ait.')} />
          <button type="submit" className="primary">{tr('Onayla')}</button>
        </form>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
      <button onClick={() => signOut().then(onDone, failed)}>{tr('Çıkış yap')}</button>
    </main>
  );
}

const Tick = ({ on, turn, text }: { on: boolean; turn: (on: boolean) => void; text: string }) => (
  <label className="tick"><input type="checkbox" checked={on} required onChange={(e) => turn(e.target.checked)} />{text}</label>
);

/** Paylaşım bölümünde günlük sahibine görünür. */
export function ConsentPanel({ info, onWithdrawn }: { info: ConsentInfo; onWithdrawn: () => void }) {
  const [sure, setSure] = useState(false);
  const [error, setError] = useState<string>();
  return (
    <section className="panel" aria-labelledby="consent">
      <h3 id="consent">{tr('Aydınlatma ve açık rıza')}</h3>
      <p className="meta">{tr('{0} tarihinde onayladınız.', formatDateTime(info.givenAt!))}</p>
      <details><summary>{tr('Aydınlatma metni')}</summary><Privacy info={info} /></details>
      {!sure ? <button onClick={() => setSure(true)}>{tr('Onayımı geri al')}</button> : (
        <>
          <p>{tr('Geri alınca kayıtlar herkese kapanır ve yenisi alınmaz. Kayıtların silinmesini ayrıca başvuru adresinden istemelisiniz: {0}', info.controller)}</p>
          <button onClick={() => withdrawConsent().then(onWithdrawn, (e: Error) => setError(e.message))}>{tr('Evet, geri al')}</button>
          <button onClick={() => setSure(false)}>{tr('Vazgeç')}</button>
        </>
      )}
      {error && <p role="alert" className="banner">{error}</p>}
    </section>
  );
}
