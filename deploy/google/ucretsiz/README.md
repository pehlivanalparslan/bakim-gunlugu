# 4-5 kişilik, ücretsiz sınırlar içinde kurulum

Sunucu Google Cloud Run'da, veritabanı Supabase'in ücretsiz PostgreSQL'inde durur. Tek sunucuya bütün aileler davetle katılır; diyabeti olan her kişinin **ayrı günlüğü**
olur: ayrı şifre anahtarı, ayrı veritabanı şeması. Bakım verenler günlüğe Paylaşım bölümünden davet edilir; bir kişi birden çok günlüğe katılabilir.

**Gerçek bir Google veya Supabase hesabında denenmedi.** Neyin denendiği [en altta](#neler-denendi).

## Neden bu ikisi

Fiyatlar 27 Aralık 2026'da sağlayıcıların sayfalarından okundu, vergi hariçtir.

| Seçenek | Aylık | Sınırı ve sınırda ne olur | Karar |
|---|---|---|---|
| **Cloud Run + Supabase Free** | 0–1 dolar | Cloud Run: 180.000 işlemci saniyesi, 2 milyon istek; üstü ücretlidir. Supabase: 500 MB, 5 GB trafik; bir hafta kullanılmazsa durur, otomatik yedeği yoktur | Önerilen |
| Cloud Run + Neon Free | 0–1 dolar | 100 işlem birimi-saati, en küçük boyutta yaklaşık 400 saat. Dolunca ay sonuna kadar **durur** | Telefon 5 dakikada bir ölçüm yazdığı için veritabanı hiç uyumaz, hak ayın 17'si gibi biter |
| Oracle Always Free sunucu | 0 | 2 işlemci, 12 GB. Boş duran sunucu geri alınabilir, bölgede yer bulunmayabilir | Bakımı size kalır |
| Hetzner CX23 sunucu | 5,49 avro + IP adresi | Hep açık, sınırı yok | Ücretsiz sınırlar yetmezse ilk seçenek; `deploy/compose` örnek alınır |
| Firestore | 0 | Günde 50.000 okuma, 20.000 yazma, 1 GB | Sunucunun SQL kullanan 20 sınıfı, tabloları, oturumları ve işlemleri yeniden yazılır; karşılığında bir kazanç yok |

Kaynaklar: [Cloud Run](https://cloud.google.com/run/pricing), [Supabase](https://supabase.com/pricing), [Neon](https://neon.com/pricing),
[Oracle](https://docs.oracle.com/en-us/iaas/Content/FreeTier/resourceref.htm), [Hetzner](https://docs.hetzner.com/general/infrastructure-and-availability/price-adjustment/),
[Firestore](https://firebase.google.com/pricing), [Google ücretsiz haklar](https://docs.cloud.google.com/free/docs/free-cloud-features).

**Hesabım:** Beş telefon 5 dakikada bir yazar ve ekranlar günde ikişer saat açık kalırsa ayda yaklaşık 40.000 işlemci saniyesi, yani hakkın dörtte biri. Ücretsiz
hakka girmeyen küçük kalemler: Avrupa'dan çıkan trafik, yedek alanı, 6'dan çok gizli değer (tanesi 0,06 dolar), 3'ten çok zamanlayıcı (tanesi 0,10 dolar).

**Kapalı sunucu:** Kimse kullanmazken kapanır, ilk istek onu açar. Bir işlemcili kapsayıcıda açılış yaklaşık 6 saniye ölçüldü. Telefonlar yazdıkça açık kalır.

**Verinin yeri:** İkisi de Paris'te; Türkiye'de bölgeleri yok. Kayıtların içeriği uygulamanın anahtarıyla şifrelidir: Supabase ve yedekler okuyamaz. Anahtar Google'ın
gizli bilgi kasasında durduğu için kurulumu yapan kişi okuyabilir.

## Aile dışından biri kullanacaksa

`ONAY` varsayılan olarak açıktır: günlük sahibi, web sayfasında aydınlatma metnini okuyup sağlık verisi, yurt dışı ve velilik onaylarını ayrı ayrı vermeden sunucu hiçbir
kaydı almaz ve göstermez. Metin **taslaktır, hukukçu görmedi**. Aile dışından gerçek veri almadan önce metin, yurt dışına aktarım sözleşmesi ve başkasına doz rakamı göstermenin
tıbbi cihaz sayılıp sayılmadığı bir avukata sorulmalıdır. Yalnız kendi aileniz için `ONAY=false`.

## Kurulum

Hesapları ve ödeme yöntemini siz açarsınız. Komutlar [Google Cloud Shell](https://shell.cloud.google.com)'de çalışır; bilgisayara bir şey kurulmaz.

1. **Supabase:** Ücretsiz proje açın, bölge "West EU (Paris)". Project Settings > Data API'yi kapatın. Database > Settings'ten SSL sertifikasını indirin. Connect > Session pooler satırındaki sunucu adını ve proje kodunu not edin.
2. **Google Cloud:** Proje açıp faturalandırma hesabına bağlayın.
3. **Önce harcama sınırı:** Billing > Budgets & alerts altında iki bütçe açın.
   - "Alerts only", bütün proje, 1 dolar karşılığı: ücretsiz hak aşılırsa e-posta gelir.
   - "Spend cap enforcement", bu proje, **Cloud Run**, 10 dolar karşılığı: dolunca Cloud Run ay sonuna kadar durur, uygulama da açılmaz. Sınır ücretsiz hak düşülmeden
     hesaplandığı için daha düşük tutmayın; hakkın kendisi liste fiyatıyla yaklaşık 6 dolardır. Google durdurmanın gecikebileceğini, aradaki kullanımın faturalanacağını yazıyor.
4. Cloud Shell'de depoyu indirin, `deploy/google/ucretsiz` içinde `cp ayarlar.ornek ayarlar` yapıp doldurun, sertifikayı aynı klasöre `supabase-ca.crt` adıyla koyun.
5. `sh deploy/google/ucretsiz/kur.sh`
6. `sh deploy/google/ucretsiz/gunluk.sh ortak`. Betik, Supabase'e yapıştıracağınız SQL'i ve sonunda adresi yazar.
7. **Anahtarın kopyasını şifre yöneticinize alın.** Kaybolursa kayıtlar ve yedekler açılamaz.
8. Adresi tarayıcıda açıp kurulum koduyla ilk hesabı açın ve ilk günlüğü kurun. Telefonda aynı adresi yazın, güvenlik kodunu boş bırakın.
9. Başka aileleri web'de Hesabım bölümünden, bakım verenleri günlüğün Paylaşım bölümünden davet edin. Bağlantıyı gönderin veya kare kodu gösterin; kod bir kez kullanılır.

Yeni sürüm: `kur.sh`, sonra `gunluk.sh ortak`. Kayıtlar ve gizli değerler korunur.

## Evdeki günlüğü taşıma

Ortak sunucuya eklemek için [aşağıdaki](#bütün-aileler-tek-sunucuda) `gunluk-ekle` yolunu kullanın. Buradaki adımlar günlüğü kendi ayrı sunucusuna taşır.

`kopyala` komutu evdeki SQLite dosyasını okur, buluttaki boş şemaya yazar, iki tarafı satır satır karşılaştırır ve ancak aynıysa kaydeder. Kaynağı değiştirmez; dolu hedefe,
farklı sürüme veya yanlış anahtara karşı durur. Oturumlar taşınmaz: şifreler aynı kalır, herkes yeniden girer.

1. Evdeki sunucuyu bu sürüme güncelleyip bir kez açın, sonra **kapatın**; taşırken eklenen kayıt gelmez.
2. `gunluk.key` dosyasını Cloud Shell'e yükleyip `COK=false ANAHTAR=~/gunluk.key ONAY=false sh deploy/google/ucretsiz/gunluk.sh AD` çalıştırın (tek günlük için ayrı sunucu). Betik "Kayıtları şimdi taşıyın" deyince:
3. Mac'te, günlüğün durduğu klasörde (`EV`), bu sürümün imajıyla:

```bash
read -rs DATABASE_PASSWORD && export DATABASE_PASSWORD   # gcloud secrets versions access latest --secret gunluk-AD-veritabani
export DIARY_KEY="$(cat EV/gunluk.key)"
docker run --rm --user "$(id -u)" -v "EV:/ev:ro" -v "$PWD/supabase-ca.crt:/sertifika/supabase.crt:ro" \
  -e DIARY_KEY -e DATABASE_PASSWORD -e DATABASE_USER=gunluk_AD.PROJEKODU \
  -e "DATABASE_URL=jdbc:postgresql://SUNUCU:5432/postgres?sslmode=verify-full&sslrootcert=/sertifika/supabase.crt" \
  bakim-gunlugu kopyala /ev/GUNLUK_DOSYASI.db bulut
```

4. Enter'a basın, buluttaki günlüğü açıp kayıtlara bakın. Cloud Shell'deki `gunluk.key` kopyasını silin. Evdeki dosyayı ve anahtarı bir süre saklayın.

## Yedek ve geri dönme

Her gece 04.30'da `gunluk-AD-yedek` görevi günlüğü `gs://PROJE-gunluk-yedek/AD/gunluk-TARIH.db` dosyasına kopyalar. Yedek 30 gün silinemez, 35. günde silinir. Bu dosya evdeki
sunucunun da doğrudan açtığı biçimdedir, yani buluttan eve dönüş de budur.

Tek günlüklü sunucuda geri dönmek için `COK=false ANAHTAR=...` ile **yeni adlı** bir günlük kurun, yedeği indirin ve yukarıdaki komutu yedek dosyasıyla çalıştırın. Eskisi yerinde kalır; yenisi doğrulanınca
Supabase'de `DROP SCHEMA` ile silinir. Kurulumdan hemen sonra bir kez deneyin.

Bir kişinin bütün verisini silmek: Cloud Run hizmetini, görevini, zamanlayıcılarını ve gizli değerlerini silin, Supabase'de şemasını ve kullanıcısını kaldırın. Yedekler 35 günde biter;
anahtar silindiği için o arada da açılamaz.

## iPhone'a bildirim

Kilit ekranını uygulama kapalıyken yenilemek için sunucunun Apple'a bildirim göndermesi gerekir. Ücretli üyelikten sonra `ayarlar` içindeki üç `APPLE_` satırını doldurup
`gunluk.sh`'ı yeniden çalıştırın. Cloud Scheduler sunucuyu dakikada bir uyandırır, böylece sürekli açık ve ücretli bir sunucu gerekmez; ölçüm en çok bir dakika geç gelir.
Özellik telefonda "Uzaktan güncelle" ile açılır ve o zaman sensör hesabının girişi sunucuya şifreli yazılır. Uygulama tarafı: [ios/TESTFLIGHT.md](../../../ios/TESTFLIGHT.md).

## Bütün aileler tek sunucuda

`gunluk.sh` varsayılan olarak böyle kurar: her aile davetle hesap açar ve kendi günlüğünü kurar. Her günlüğün tabloları ayrı şemada ve kendi anahtarıyladır
([nasıl çalışır](../../../backend-spring/COK-GUNLUK.md)). Kurulum koduyla açılan ilk hesap yeni aileleri davet eder, günlüklerini göremez.
Web, iPhone ve Android uygulaması kimin günlüğünün açık olduğunu her ekranda yazar. Eski uygulama sürümü birden çok günlüğü olan kişide çalışmaz, güncellenmesi gerekir.

- **Yedek:** Aynı gece görevi bütün günlükleri `gunluk-TARIH/` klasörüne kopyalar: `gunluk.db` ve `gunlukler/`. Geri dönmek için klasörü indirip `kopyala .../gunluk.db bulut` ile boş bir kuruluma yazın.
- **Ayrı bir günlüğü buraya ekleme:** Yukarıdaki taşıma komutunda `kopyala KAYNAK bulut` yerine `gunluk-ekle KAYNAK bulut "Ece"` yazın; `DIARY_KEY` bu sunucunun, `SOURCE_DIARY_KEY` eski günlüğün anahtarıdır.
  Komut sahibine tek kullanımlık bir kod verir. Kaynak değişmez, öteki günlüklere dokunulmaz. Paylaşılan kişiler yeniden davet edilir.
- **Bir ailenin verisini silme:** Günlük sahibi kendisi siler; yedekler 35 günde biter.

Kendi kendine kayıt kapalıdır. Herkese açılmadan önce e-postayla şifre yenileme, avukat onaylı metinler ve Supabase Pro (ayda 25 dolardan, günlük yedekli) veya hep açık bir sunucu gerekir.

## Neler denendi

| Denenen | Denenmeyen |
|---|---|
| Uydurma günlük: ev SQLite → PostgreSQL → yedek dosyası → başka bir şema ve ev sunucusu; imajın kendisiyle ve yönetici olmayan veritabanı kullanıcısıyla. Yanlış anahtar, dolu hedef ve eski sürüm reddedildi. Bir günlüğün kullanıcısı ötekinin şemasını okuyamadı. Betikler sahte bir `gcloud` ile sonuna kadar çalıştı. Dakikada bir uyandırma sahte Apple ve sensör sunucusuyla. Birden çok günlük: yedek, geri dönüş ve ev günlüğünü ekleme, yönetici olmayan veritabanı kullanıcısıyla | Gerçek Google ve Supabase hesabı, harcama sınırının durdurması, gerçek kullanımda ücret, Supabase'de şema açma yetkisi, Apple'a gerçek bildirim |
