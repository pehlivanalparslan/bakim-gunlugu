# Bir sunucuda birden çok günlük

Bir günlük, diyabeti olan **bir kişinindir**. Ona destek olanlar davetle katılır; bir kişi birden çok günlüğe katılabilir (iki çocuk gibi).
`diary.many=true` ile açılır. Varsayılan kapalıdır: evdeki tek günlüklü sunucu eskisi gibi çalışır.

## Ayırma

Her günlüğün kendi tabloları vardır: PostgreSQL'de ayrı şema (`public_<kimlik>`), evde ayrı SQLite dosyası (`gunlukler/<kimlik>.db`).

| Seçenek | Neden seçildi veya seçilmedi |
|---|---|
| **Günlük başına şema** | Sorgular değişmez. Unutulan bir süzgeç başkasının kaydını gösteremez. Bir günlük tek başına yedeklenir, taşınır, silinir. Şifreli biçim eskisiyle aynıdır, geri dönülebilir |
| Her tabloda günlük sütunu | Veritabanına dokunan 22 sınıfın her sorgusuna süzgeç gerekir; birini unutmak sağlık verisini sızdırır. SQLite'ta satır düzeyinde koruma yoktur |
| Günlük başına ayrı sunucu (PR 90) | Her aile için elle kurulum ister |

Bedeli: tablo sayısı günlükle artar. Yüzlerce aile için uygundur; binlerce ailede günlükler birkaç veritabanına bölünmelidir.

Koruma üç kattır:

1. **Seçim** (`CurrentDiary`): günlük seçmeden veritabanına ve anahtara ulaşan kod hata alır. Seçim yeni iş parçacığına geçmez, açık işlemin ortasında değişmez.
2. **Bağlantı** (`DiaryDataSource`): bağlantı yalnız seçili şemayı görür ve havuza kendi şemasına dönmüş olarak verilir; dönemezse kapatılır.
3. **Anahtar** (`Diaries`): her günlüğün rastgele bir anahtarı vardır; başka günlüğün satırı bir yolla okunsa bile açılmaz. Anahtarlar `server_diary` tablosunda, `DIARY_KEY`'den türetilen bir anahtarla şifrelidir.

Silinen günlüğün tabloları ve anahtarı gider. Daha önce alınmış yedeklerdeki kopya, yedeğin süresi dolana kadar durur.

## Hesap ve davet

Hesap kişinindir, günlüğün değil. Kendiliğinden hesap açılamaz; her hesap bir kodla başlar:

| Kod | Kim verir | Ne sağlar | Süre |
|---|---|---|---|
| Kurulum kodu (`DIARY_SETUP_CODE`) | Sunucuyu kuran kişi | İlk hesap. Yeni aileleri davet edebilir, günlüklerini göremez | Bir kez |
| Aile daveti | Sunucuyu yöneten kişi | Hesap ve kendi günlüğünü kurma | 7 gün, bir kez |
| Günlük daveti | Günlüğün sahibi | O günlüğe, seçilen izinlerle katılma | 3 gün, bir kez |

- Kodlar veritabanında yalnız özet olarak durur ve istek gövdesinde gönderilir, adreste değil. Bağlantıda kod `#davet=` bölümüne yazılır; tarayıcı bu bölümü sunucuya göndermez, bu yüzden erişim günlüklerine düşmez.
- İstekler günlüğü `Diary-Id` başlığıyla söyler. Tek günlüğü olan kişi için başlık gerekmez; birden çoksa ve başlık yoksa istek 409 alır, sunucu tahmin etmez.
- Kurtarma kodu hesap açılırken bir kez gösterilir. Şifre değişince veya kurtarılınca eski oturumlar kapanır.
- Televizyonun oturumu yoktur; günlüğü çerezindeki anahtar söyler (`günlük.anahtar`, `ScreenDiaries`).
- Canlı bildirim işçisi her günlüğe ayrı iş parçacığında bakar; birinin yavaş kaynağı ötekileri bekletmez. Bildirimin başlığında kimin olduğu yazar, `diary` alanında kimliği vardır.

## Paket

Paket (`Plans`) hesabındır ve `server_plan` tablosundadır; günlükte sahibinin paketi geçer. Aylık haklar `server_usage` tablosunda sahibine yazılır,
böylece sınır bütün kopyalarda ortaktır. Paket sorgusu başka bir bağlantı kullanır; günlüğün kaydı kilitlenmeden önce yapılır, yoksa küçük havuzda istekler birbirini bekler.

## Uzman randevusu

Randevu günlüğün kendi tablosunda şifrelidir (`sealed_appointment`). Dolu saatler ortaktır (`server_slot`): uzman, saat, günlük ve randevu kimliği yazar,
ad veya konu yazmaz. Başka aile yalnız saatin dolu olduğunu görür. Günlük silinince saatleri de boşalır.

## Uygulamalar

Web, iPhone ve Android: açık günlüğün adı her ekranda ve formda, ayrıca doz kaydetme düğmesinde yazar ("Ece için kaydet"). Form açıkken günlük değiştirilemez.

- **Davet bağlantısı:** `https://ADRES/#davet=KOD`; uygulama için `bakimgunlugu://davet?sunucu=ADRES&davet=KOD`. Evdeki sunucuda sertifikanın güvenlik kodu da
  eklenir (`kod=`). Telefonun kamerası web bağlantısını açar, sayfadaki "Uygulamada aç" düğmesi uygulamaya geçer. Doğrudan uygulamayı açan `https` bağlantısı iPhone'da ücretli
  Apple üyeliği ister; bu yol ücretsizdir. Katılmadan önce kişi ekranda onaylar.
- **Sensör:** ölçümler yalnız kişinin seçtiği tek günlüğe ve o günlük açıkken yazılır. Tek günlüğü olan sahipte kendiliğinden bağlanır.
- **Hatırlatmalar** bütün günlüklerden gelir ve kimin olduğunu yazar. İnternetsiz acil durum kartı telefonda tek günlük için durur.
- **Yalnız web'de:** ilk hesap, şifre değiştirme ve kurtarma, onayı geri alma, kayıtları indirme, silme, günlükten ayrılma, yeni aile davet etme.
- **Sınır:** evdeki sunucuda web'den alınan bağlantıda güvenlik kodu yazmaz; telefon uygulamasından alınanda yazar.

## Yedek, taşıma ve silme

- `kopyala` birden çok günlüklü sunucuda bütün günlükleri birlikte kopyalar ve geri koyar. Hedef boş olmalıdır.
- `gunluk-ekle KAYNAK HEDEF "AD"` tek günlüklü bir sunucunun günlüğünü bu sunucuya ekler (`DiaryMove`). Kayıtlar yeniden şifrelenmez, günlük eski anahtarını getirir. Sahibi, komutun verdiği kodla hesap açar veya hesabıyla katılır. Kod kaybolursa komut yeniden çalıştırılır. Sunucu tek günlüklüyken `diary.many=true` yapıldıysa kaynak ile hedef aynı dosya olabilir.
- Kişi kendi günlüğünü indirir (`GET /export`), siler veya günlükten ayrılır (`/account/...`). Yeni bir şifreli tablo `DiaryExport`'a yazılmazsa test uyarır.

## Yeni kod yazarken

- Bellekte günlüğe ait bir şey tutan bileşen `@DiaryScoped` ile işaretlenir; her günlük için ayrı nesne kurulur. İşaretlenmezse kayıtlar karışır.
- Yeni iş parçacığı ve zamanlanmış iş, günlüğü `Diaries.run(kimlik, ...)` ile kendisi seçer.
- Günlüğün tabloları `db/migration`'da, sunucunun ortak tabloları `db/sunucu`'dadır; ikisi ayrı numaralanır.
- `synchronized (diary)` yazılmaz: bileşen bir aracıdır ve kilit bütün günlükler için ortak olur. `Diary.locked` kullanılır.
