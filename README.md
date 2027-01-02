# Bakım Günlüğü

Tip 1 diyabet için günlük ekranı, iOS ve Android'de canlı şeker değeri, Android'de [şeker uyarıları](#şeker-uyarıları-android). Cihaza komut göndermez.
[Rapor](#rapor) hangi ayarın hangi yönde gözden geçirileceğini söyler, yeni ayar değeri üretmez.
[Doz hesabı](#şimdi-ne-yapmalı) yalnız kişinin kendi girdiği değerlerle yapılır. Arka uç varsayılan olarak **yalnız sentetik veri** içindir ve
giriş istemez; gerçek kayıtlar için şifreli [kişisel günlük](#kişisel-günlük) kipi vardır.

| Klasör | İçerik |
|---|---|
| `contract/` | API sözleşmesi, örnek veri, arka ucun ve istemcilerin sınandığı beklenen çıktılar |
| `backend-spring/` | Spring Boot 4, Java 21 |
| `community-spring/` | [Topluluk](#topluluk-deneme-kapalı) sunucusu; günlükten bütünüyle ayrı |
| `web/` | React, TypeScript, Vite; günlük ve ayrı topluluk sayfası |
| `design/` | Üç uygulamanın ortak renk, yazı ve boşluk değerleri, tasarım kuralları |
| `android/` | Kotlin, Jetpack Compose (`core`: Android'siz mantık, `app`: ekran) |
| `ios/` | SwiftUI (`BakimCore`: arayüzsüz mantık, `App`: ekran) |
| `deploy/` | Konteyner, Kubernetes, Google Cloud ve AWS kurulumu, izleme: [rehber](deploy/README.md). 4-5 kişi için ücretsiz sınırlar içinde: [rehber](deploy/google/ucretsiz/README.md). Telefonlara dağıtma: [Android](android/YAYIN.md), [iPhone](ios/TESTFLIGHT.md) |

Tekilleştirme ve teslim toplamı kuralları yalnız arka uçtadır; istemciler sonucu gösterir.

## Arka uç

```bash
cd backend-spring && mvn spring-boot:run
```

Pompa bolusuyla aynı 2 dakika içinde başka kaynaktan gelen doz "olası kopya" sayılır ve toplama girmez.
Elle girilen iki doz da 2 dakika içinde ve aynı miktardaysa öyledir: aynı dozu iki kişi yazmış olabilir.
Kullanıcı kaydı açıp ayrı doz olarak onaylarsa sayılır; onay geri alınabilir. Onaylar veritabanında durur,
yeniden başlatınca kaybolmaz.
Örnek veride 22 Aralık 19:06 kaydıyla denenebilir.

Günlüğün başındaki **günün özeti** zamana göre ağırlıklı ortalama şekeri, en düşük ve en yüksek ölçümü, karbonhidratı ve öğün sayısını gösterir.
Miktarı yazılmamış öğün varsa karbonhidrat "en az" diye yazılır. Değerler yorumlanmaz.

Ortadaki **"+"** düğmesi web'de ve telefonlarda bütün kayıt türlerini tek menüde açar; kişinin izni olmayan türler görünmez. Öğün formu, son 30 günde
en az iki kez yazılan öğünleri önerir: dokununca adı ve en son yazılan karbonhidrat dolar. Saat beşer dakika geri ve ileri alınabilir.

Web'den ve telefonlardan öğün, parmak ucu şekeri ve kalemle verilen insülin elle girilebilir. İnsülinde **hızlı etkili** (bolus) veya **uzun etkili**
(bazal) seçilir. Uzun etkili doz günün toplamına ayrı satırla girer; etkisi süren insüline, öğün sonuçlarına ve K/İ–İDF tahminine girmez, grafikte
çizilmez. O gün veya bir önceki gün uzun etkili doz varsa ve pompa bazalı yoksa "bazal verisinde boşluk" uyarısı çıkmaz. Bu komut **örnek kipi** açar:
sentetik veri, sabit saat (23 Aralık 2026 14:00) ve giriş yoktur. Gerçek sağlık verisi girmeyin.

### Bakım bölümü

Web'deki, Android'deki ve iPhone'daki "Bakım" sekmesi günlükten ayrıdır ve iki kipte de çalışır. Kayıtlar aynı anahtarla şifrelenip saklanır.

- **Sensör ve pompa:** sensör, set, rezervuar ve pil değişimi; süresi dolunca uyarı satırı; en uzun süredir dinlenen vücut bölgesi.
- **Malzeme:** ev, okul ve çantadaki kutular ayrı sayılır, aralarında taşınır. Kaydedilen her değişim, bağlı stoktan bir adet düşer. Ne zaman
  biteceği değişim kayıtlarından hesaplanır; kayıt yoksa "tahmin yapılamıyor" yazar.
- **Seyahat:** ülke, gün ve uçuşa göre yola çıkmadan yapılacaklar (6 hafta öncesinden başlar, günü gelen adım hatırlatılır), gün sayısına göre
  iki kat malzeme, gidiş gününe kadarki kullanım düşülünce eksik kalanlar ve kaynaklı kurallar: havalimanı, uçak, insülini koruma, saat farkı.
  Kalem sayısı yalnız kişinin yazdığı günlük insülinden hesaplanır. Saat farkı için doz veya bazal saati yazılmaz. Kurallar ve kaynakları
  `TripGuides.java` dosyasındadır, bir sağlık uzmanı incelemedi. Saat dilimleri `contract/travel-zones.json` dosyasındadır (IANA `zone.tab`).
- **Günün notu ve randevu soruları:** isteğe bağlıdır, puanlanmaz, yalnız günlük sahibi görür. Not, ayrıca seçilmedikçe randevu özetine girmez.
- **Hastalık ve keton, egzersiz öncesi kontrol:** ISPAD ve Sağlık Bakanlığı rehberlerindeki eşiklerle yapılacaklar. İnsülin dozu
  yazmaz. Eşikler ve kaynakları `CareAdvice.java` dosyasındadır; uygulamaya özgü bir klinik onay yoktur.
- **Düşük şeker belirtileri:** belirti ve yapılanlar; bilinç kaybı, nöbet veya başkasının yardımı ayrıca işaretlenir. Ağır kayıttan sonraki 24 saatte
  Yapılacaklar'da "bugün egzersiz yapılmaz" yazar ve kayıt randevu özetinde sayılır.
- **İlaçlar:** insülin dışındaki ilaç ve vitaminlerin saati. Hiçbir doz hesabına katılmaz.
- **Düzenli kontroller:** HbA1c, tiroit, çölyak, göz ve diğerlerinin sonraki tarihi.
- **[Tıbbi belgeler ve sağlık verileri](#tıbbi-belgeler-ve-sağlık-verileri):** ÇÖZGER, ilaç ve sensör raporu, tahliller, boy, kilo, tansiyon, adım, uyku.
- **Acil durum ve okul kartı:** kiloya göre şeker miktarı, adımlar ve telefonlar; web'de yazdırılabilir, telefonda
  numaraya dokununca arama ekranı açılır. Onaylayan kişi, geçerlilik tarihi, malzemenin yeri ve eğitim almış kişiler yazılabilir; süresi dolan
  plan açıkça işaretlenir. Karta belge, rapor, not veya doz kendiliğinden eklenmez.

**İnternetsiz kart (Android ve iPhone):** Bakım sekmesinden açılınca kartın şifreli bir kopyası telefonda kalır; giriş ekranından ve uygulama
simgesine basılı tutunca çıkan kısayoldan internetsiz açılır. Son eşitleme zamanını gösterir, 14 gün yenilenmezse açılmaz. Kopyayı telefonu eline alan
herkes görebilir; istenmezse kapatılır. Günlükten çıkmak kopyayı siler.

**Uyarı denemesi (Android ve iPhone):** Deneme başlatılır, telefon kilitlenir, gelen örnek uyarının duyulup duyulmadığı uygulamada yazılır.
Uygulama sesi kendisi duyamaz; yalnız kişinin "sesini duydum" yanıtı başarılı sayılır. Yazılım veya ses çıkışı değişince ve 30 gün sonra yeniden
denenmesini ister ([FDA uyarısı](https://www.fda.gov/medical-devices/safety-communications/fda-alerts-patients-regularly-check-diabetes-related-smartphone-device-alert-settings-especially)).
Göremediği ayara "kontrol edilmedi" yazar. Sensörün kendi alarmının yerine geçmez, onu kapatmayın.

**Telefon hatırlatmaları (Android ve iPhone):** Bakım sekmesindeki kartla açılır, yalnız kişisel günlükte çalışır. Set ve sensör değişimi (gece
22:00–08:00 arasına düşerse önceki akşam 20:00'de), yüksek ketondan 2 saat sonra yeniden ölçüm, malzemenin 14 günden azının kalması, son kullanmaya
30 ve 7 gün, kontrole 7 gün kala ve [belge süresi](#tıbbi-belgeler-ve-sağlık-verileri) dolmadan bildirim gelir. Zamanları sunucu hesaplar (`Care.java`), telefon kurar. Başka cihazda yapılan değişiklik telefona
uygulama açılınca ulaşır. İstenirse bildirimde ayrıntı yerine yalnız "Bakım zamanı" yazar. Android'de pil kısıtlaması açıksa bildirim gecikebilir. Web bildirim göndermez.

### Tıbbi belgeler ve sağlık verileri

- **Belgeler:** fotoğraf veya PDF (dosya başına en çok 15 MB, belge başına 10 dosya). Web'den seçilir; telefonda çekilir, taranır,
  seçilir ya da e-Nabız, tarayıcı ve e-posta gibi bir uygulamadan **Paylaş** ile gönderilir. Paylaşılan dosya, siz kaydetmeden
  sunucuya gitmez. e-Nabız'a doğrudan bağlantı yoktur.
- **Süre:** bitiş tarihini belgeden siz yazarsınız. Türüne göre 7–90 gün kala (ÇÖZGER 90, ilaç ve cihaz raporu 30)
  "Yapılacaklar"da uyarı çıkar, telefona bildirim gelir; bildirim 30 ve 7 gün kala ve son gün yinelenir. Süreyi belgede 7–180 gün arasında
  değiştirebilirsiniz. Aynı ad ve türde yenisi eklenince eskisinin uyarısı kalkar. ÇÖZGER bitişine 6 aydan az kala yenilenebilir
  ([yönetmelik, madde 11](https://aile.gov.tr/eyhgm/mevzuat/ulusal-mevzuat/yonetmelikler/cocuklar-icin-ozel-gereksinim-degerlendirmesi-hakkinda-yonetmelik/));
  yenileme sürerken eski raporun geçerli kaldığına dair bir kural orada yoktur. Diğer süreler uygulamanın seçimidir.
- **Paylaşım:** belgeler ve sağlık verileri, bakım kayıtlarından ayrı bir izinle açılır; belge süresi uyarısı ve bildirimi, bu izinle birlikte bakım kayıtları izni de olan kişiye gelir.
- **Belge okunmaz:** içeriği hiçbir servise gönderilmez, tahlil değerleri kendiliğinden çıkarılmaz. İzlenecek değeri ayrıca yazın.
- **Tahlil aralığı:** raporda yazan aralığı siz girersiniz; ekran yalnız altında veya üstünde olduğunu yazar, yorum yapmaz.
- **Telefondan aktarma:** kişisel günlükte iPhone'da Apple Sağlık (son 90 gün), Android'de Health Connect (son 30 gün) verisinden kilo, boy,
  tansiyon, dinlenme nabzı, adım, hareket ve uyku. Yalnız düğmeye basınca okunur, telefona bir şey yazılmaz. Şeker, insülin ve karbonhidrat,
  iki kez sayılmasın diye alınmaz. Aynı gün yeniden aktarılınca eskisinin yerine geçer; kaynağın bütün verisi tek düğmeyle silinir.
- **Saklama:** dosyalar da kayıtlarla aynı anahtarla şifrelenip veritabanında durur; günlüğün yedeği onları da kapsar. Başka bir depo
  `DocumentStore` arayüzüyle eklenir.

Apple Sağlık, imzada HealthKit yetkisi ister. Hesabınız bunu imzalayamazsa `ios/project.yml` içindeki `com.apple.developer.healthkit`
satırını silin; yalnız aktarma çalışmaz.

### Kişisel günlük

```bash
cd backend-spring && mvn spring-boot:run -Dspring-boot.run.profiles=kisisel
```

Örnek veri yoktur, gerçek saat kullanılır ve şifre istenir. İlk açılışta şifreyi, sunucunun yazdığı kurulum
koduyla belirlersiniz. Web'den ve [telefondan](#telefondan-kişisel-günlük) kullanılır.

- **Yedek:** `backend-spring/data/kisisel.db` ve `~/.bakim-gunlugu/gunluk.key` dosyalarının ikisi de gerekir. Anahtar
  kaybolursa kayıtlar bir daha açılamaz. İkisini ayrı yerlerde saklayın.
- **Günlük sahibi şifresini unuttuysa:** Sunucuyu bir kez `-Dspring-boot.run.arguments=--diary.reset-password=true` ile başlatın; kayıtlar kalır.
- **Korunan:** Şifreyi bilmeyen kişi günlüğü ekrandan açamaz. Yalnız veritabanını ele geçiren kayıtları okuyamaz.
- **Korunmayan:** Bilgisayardaki kullanıcı hesabınıza giren kişi hem veritabanını hem anahtarı okuyabilir ve şifreyi
  sıfırlayabilir. Bilgisayarda oturum şifresi ve disk şifreleme kullanın.

### Ayrı hesaplar ve paylaşım

Kişisel günlükte her kişi kendi adı ve şifresiyle girer. Günlüğü kuran kişi **günlük sahibidir** ve her şeyi görür; diğerleri yalnız
kendilerine açılanı görür. Örnek kipte giriş ve paylaşım yoktur.

- **Yeri:** Web'de Paylaşım sekmesi, telefonlarda Günlük sekmesinin altındaki Paylaşım kartı.
- **Kişi eklemek:** Rol, izinler ve bitiş zamanı seçilir, kişinin ne göreceği önizlenir, sonra tek kullanımlık davet
  alınır. Davet bağlantı olarak gönderilir veya kare kodla gösterilir; açan kişi yalnız şifresini belirler. Uygulama yüklü değilse bağlantı ne yapılacağını
  yazan sayfayı açar. Bağlantı yerine kod da "Davet kodum var" ekranına yazılabilir. Süresiz erişim yoktur: okul en çok 366, geçici
  refakatçi en çok 31 gün.
- **İzinler:** şeker, insülin, öğün, geçmiş günler, okul kartı, bakım kayıtları, belgeler, görevler, kayıt ekleme, doz hesabı, ayarlar ve
  paylaşımı yönetme ayrı ayrı açılır. Kimse kendisinde olmayan izni veremez. İzinler yaşa göre kendiliğinden genişlemez.
- **Erişimi bitirmek:** İzinler her istekte sunucudan okunur; erişim, bitirmeden sonraki ilk istekte kesilir. Kişinin daha önce gördüğü, yazdırdığı
  veya ekran görüntüsünü aldığı bilgi geri alınamaz.
- **Erişim geçmişi:** kimin hangi bölümü ne zaman açtığı 90 gün saklanır; şeker veya doz değeri içermez. Günlük sahibi ve paylaşımı yöneten kişi görür.
- **Genç kendi paylaşımını yönetsin istiyorsanız:** paylaşımı yönetme iznini verin veya günlüğü gencin kurmasını sağlayın. Sahip her zaman her şeyi görür.
- **Birden çok aile, bir sunucu:** `diary.many=true` ile herkes davetle kendi hesabını açar, iki çocuğa bakan kişi iki günlüğe de katılır
  ([nasıl çalışır](backend-spring/COK-GUNLUK.md)).
- **Unutulan şifre:** tek günlüklü sunucuda sahibi dışındakilere yeni davet kodu verilir, eski şifre geçersiz olur.
- **Sınır:** Sunucu evdeki bilgisayarda çalıştığı sürece okuldaki veya başka evdeki kişi bağlanamaz. Bunun için sunucunun dışarıdan güvenli
  biçimde erişilir olması gerekir ([rehber](deploy/README.md)); modemden kapı açmayın. Bilgisayarı yöneten kişi izinlerden bağımsız olarak bütün kayıtları okuyabilir.

### Kim ilgileniyor?

Web'de Görevler sekmesinde, telefonlarda Bakım sekmesinin başındaki kartta bir iş (doz, ölçüm, öğün) seçilen kişilerle paylaşılır. **Okundu, üstlenildi, uygulandığı bildirildi ve cihaz teyidi ayrı
durumlardır**; biri diğerinin yerine geçmez.

- İki kişi aynı anda üstlenirse biri üstlenir, diğerine kimin üstlendiği söylenir. Yanıt kaybolup istek yinelenirse ikinci işlem oluşmaz.
- Bildirilen miktar **insülin toplamına girmez**; toplama yalnız cihaz kaydı veya günlüğe eklenen doz girer. Bildirim, cihaz kaydıyla
  kendiliğinden birleştirilmez: uyan kayıtlar gösterilir, kişi seçer.
- Teyitsiz insülin bildirimi veya sonucu bilinmeyen üstlenilmiş doz varken "Şimdi ne yapmalı?" ekranı doz hesaplamaz.
- İnsülin görevinde hızlı veya uzun etkili seçilir. Bildirim yalnız aynı türden kayıtla eşleşir; uzun etkili görev doz hesabını durdurmaz.
- Notu kimlerin göreceği kaydetmeden önce yazılır. Düzeltmede ilk ifade ve düzeltme nedeni geçmişte kalır.
- Telefona bildirim gitmez; yeni görev ekran açılınca görünür. Acil durumda telefonla arayın.

### Rapor

Web'de, Android'de ve iPhone'da "Rapor" sekmesi son 7, 14, 30 günü veya 3 ayı gösterir: her aralıkta geçen süre, saatlere ve günlere göre
dağılım, önceki dönemle karşılaştırma ve öneriler. Hedef aralık değiştirilebilir (başlangıçta 70–180 mg/dL, en az %70).

- Yüzdeler ölçülen süreye göredir. Ölçülmeyen süre hiçbir aralığa yazılmaz, ayrıca bildirilir. 16 dakikadan uzun
  ölçüm aralığı ölçülmemiş sayılır. Parmak ucu ölçümleri rapora katılmaz.
- Öneriler kurallarla çıkar (`Advice.java`): son 14 günde aynı saatlerde tekrarlayan düşük ve yüksekler. Düşükler önce
  gelir; düşük görülen saatte insülini artırma yönünde öneri verilmez.
- Ölçümler `PUT /api/v1/glucose` ile gelir ve günlükteki diğer kayıtlar gibi şifreli saklanır. Telefon uygulamaları bunları, hangi sekme
  açık olursa olsun, uygulama açık ve bilgisayar aynı ağdayken kendiliğinden gönderir. Kaynaklar yalnız son 12–24 saati
  verdiği için uygulama günde en az iki kez açılmalıdır; Nightscout'tan son 90 gün bir kez alınır.
- **Otomatik kayıt:** Sensör ve kişisel günlük bağlıysa günlük sahibinin telefonunda açıktır; "Canlı" sekmesindeki "Verileri kişisel günlüğe kaydet"
  ile kapatılır. Davetli kişide ve başka bir hesaba geçilince kapalı başlar: başkasının ölçümü günlüğe kendiliğinden karışmaz. Günlük sekmesi
  kayıtların nereden geldiğini, son ölçümü ve neyin elle ekleneceğini yazar. Elle giriş her durumda "+" ile yapılır.
- Örnek kipte yaklaşık altı aylık sentetik geçmiş vardır.

### Dosyadan aktarma

Web'de "Rapor" sekmesinin altındaki "Dosyadan aktarma", Dexcom Clarity, LibreView ve Medtronic CareLink'ten indirilen CSV dosyasını günlüğe ekler
(`FileImport.java`). Yalnız kişisel günlükte çalışır. Önce ne ekleneceği gösterilir; dosyanın kendisi saklanmaz. Aktarılanlar telefonlarda da görünür.

- **Alınanlar:** sensör ve parmak ucu ölçümleri, karbonhidrat, hızlı ve uzun etkili dozlar. "Low" ve "High" yazan ölçümler 40 altı ve 400 üstü
  olarak alınır. Alınmayan satırlar nedenleriyle sayılır. Miktarı yazmayan doz sıfır sayılmaz, "miktarı bilinmiyor" görünür.
- **İki kez sayılmaz:** canlı ölçümün 2,5 dakika yakınındaki dosya ölçümü kullanılmaz. 15 dakika içinde günlükte aynı miktarda doz, aynı parmak ucu değeri
  veya bir öğün varsa dosyadaki eklenmez; günlükteki bir kayıt dosyadan yalnız birini karşılar. Farklı miktarda ama 2 dakika yakındaki doz
  "olası kopya" olur. Aynı dosya yeniden seçilebilir.
- **Bazal alınmaz:** CareLink yalnız bazal hızını ve günlük otomatik insülin toplamını yazar; o günlerin toplamında bazal boşluğu bildirilir.
- **Tarihler:** saatler Türkiye saati sayılır. "03-04-2026" gibi yazımda sıra dosyadan anlaşılamıyorsa sorulur.
- **Silmek:** bir kaynağın dosyadan gelen bütün kayıtları tek düğmeyle silinir; elle girilenler ve canlı ölçümler kalır.
- **Sınır:** Biçimler yayımlanmış açıklamalara göre yazıldı ve uydurma dosyalarla sınandı; gerçek bir hesabın dosyasıyla denenmedi.
  CareLink dosyası İngilizce indirilmelidir.

### Öğün sonuçları

"Rapor" sekmesindeki "Öğünler", her öğünden sonra şekerin ne kadar yükseldiğini ve bolusun yemekten kaç dakika önce yapıldığını gösterir
(`MealOutcomes.java`, `GET /api/v1/meals/{gün}`). Doz veya ayar önermez.

- Tepe ilk 3 saatte, düşük (70 mg/dL altı) ilk 4 saatte aranır; sonraki öğünden sonrası katılmaz. 90 dakika içinde başka öğün varsa, 3 saat
  dolmadıysa veya ölçümde yarım saatten uzun boşluk varsa yükseliş hesaplanmaz, nedeni yazılır.
- Bolus, bir saatten yakınsa en yakın öğüne yazılır. Miktarı bilinmeyen, teyit bekleyen veya olası kopya bolus toplanmaz, bildirilir.
- Bolusu en az 10 dakika önce ve daha geç yapılan öğünler, iki grupta da en az 5 uygun öğün varsa ortanca yükselişle karşılaştırılır.
  Öğünler farklı olabileceği için bu, nedeni kanıtlamaz. Süre ve sayılar varsayımdır, klinik olarak doğrulanmamıştır.
- Aynı adla kaydedilen öğünler yan yana gösterilir: en düşük, ortanca ve en yüksek yükseliş. Egzersiz ve hastalıkla çakışanlar ayrıca sayılır.

### Uyku ve randevu özeti

"Rapor" sekmesindeki bu iki bölümü yalnız günlük sahibi görür.

- **Uyku** (`SleepReport.java`): şekeri takvim gününe göre değil kişinin kendi uykusuna göre ayırır: uykuda, uyandıktan sonraki 3 saat, günün kalanı.
  Vardiyalı çalışanlar uykularını tek tek veya alışılmış saatlerini yazar. Uykusu bilinmeyen gün hiçbir gruba katılmaz, sayısı yazılır.
- **Randevu** (`VisitSummary.java`): en çok 3 soru, veri boşlukları ve dönemin özeti; tek sayfa yazdırılır, iPhone ve Android'de paylaşılır. Yorum veya doz önerisi içermez.

### Şimdi ne yapmalı?

Web'de, Android'de ve iPhone'da bugünün günlüğündeki düğme, son şekere, yönüne ve etkisi süren insüline göre ne yapılacağını yazar.
Kişi karbonhidrat oranını, düzeltme faktörünü, hedefini, insülin etki süresini, doz adımını ve en yüksek dozu girerse doz da hesaplanır.

- Hesap (`NowAdvice.java`): karbonhidrat ÷ oran + (şeker − hedef) ÷ düzeltme faktörü − etkisi süren insülin; adıma aşağı yuvarlanır ve adımları gösterilir.
  Aralıktaki şekere yalnız düzeltme için insülin hesaplanmaz; şeker düşerken düzeltme eklenmez.
- Etkisi süren insülin, Loop'un üstel eğrisiyle (en etkili an 75. dakika) hesaplanır. Önce düzeltmeden, kalanı yeni öğünden
  düşülür. Yalnız son 3 saatteki öğünlere ait sayılan pay yeni öğünden düşülmez: öğünden 30 dakika önce ile 1 saat sonra arasında verilen boluslardan,
  en çok o öğünün karbonhidratının gerektirdiği insülinin kalan etkisi kadar. Karbonhidratı yazılmamış öğüne pay ayrılmaz; şeker düşüyorsa veya hedefin
  altındaysa hepsi düşülür. Bu payın sınırları uygulamanın kendi seçimidir.
- Şekerin yönü son 20 dakikadan bulunur; son 10 dakikada daha hızlı düşüyorsa o geçerlidir.
- **Rakam verilmez, nedeni yazılır:** ayarlar eksikse; son ölçüm 10 dakikadan eskiyse; şeker düşükse, son 15 dakikada düşük ölçüldüyse veya Bakım bölümüne düşük belirtisi yazıldıysa, hızlı
  düşüyorsa veya yarım saatte 70'in altına inecekse; keton varsa (Bakım bölümünde son 24 saatin son ölçümü 0,6 mmol/L veya üstündeyse ya da kusma işaretliyse de); son saatlerde miktarı bilinmeyen, teyit bekleyen veya olası kopya doz varsa; kişi bütün
  dozların günlükte olduğunu onaylamadıysa; insülini kendisi ayarlayan bir sistem çalışıyorsa; sonuç en yüksek dozu aşıyorsa.
- "Bütün dozlar günlükte" onayı tek bir hesap içindir: hesap yapılınca, 5 dakika geçince, günlükteki etkisi süren dozlar değişince veya ekran yeniden açılınca kalkar.
- Rakamın geçerliliği yanıtın gelişinden değil sorulduğu andan sayılır; 30 saniyeden geç gelen yanıtın rakamı gösterilmez. Kişisel günlükte ekran, dayandığı
  ölçüm ve kayıtları 30 saniyede bir yeniden sorar: değiştiyse veya denetlenemiyorsa rakam kalkar, yerine yenisi kendiliğinden gösterilmez.
- Keton sorusu 250 mg/dL üstünde görünür. Şeker inip soru gizlenince yanıt unutulur; "Var" ise kişi değiştirene kadar görünür kalır ve hesabı durdurur.
- Hesap kaydedilmez ve hiçbir cihaza gönderilmez. Ayarlar günlükteki kayıtlar gibi şifreli saklanır.
- Düşük şeker önerisi ADA 2026 (15 g, 15 dakika sonra yeniden ölçüm; otomatik sistemlerde 5–10 g) ve Sağlık Bakanlığı okul rehberine dayanır.
- Hesap klinik olarak doğrulanmamıştır.

### Kayıtlardan K/İ ve İDF

"Şimdi ne yapmalı?" ekranındaki "K/İ ve İDF'yi kayıtlardan hesapla" düğmesi, son 30 günün öğün, bolus ve sensör kayıtlarından karbonhidrat
oranını (K/İ) ve düzeltme faktörünü (İDF) günün saatlerine göre tahmin eder. **Kişi seçip uygulamadıkça hiçbir ayar değişmez**; önceki değerlere dönülebilir.

- Hesap (`DoseEstimate.java`): yemekten ayrı, şeker 180'in üstündeyken yapılan bolusta İDF = 4 saatteki düşüş ÷ etki eden insülin. Öğünde
  1 ÷ K/İ = (etki eden insülin + (4 saat sonraki şeker − ilk şeker) ÷ İDF) ÷ karbonhidrat. Etki eden insülin, doz hesabındaki eğriyle bulunur;
  sonuç kayıtların ortancasıdır.
- Yakınında başka öğün veya doz, miktarı bilinmeyen insülin, egzersiz, yüksek keton, ölçüm boşluğu olan kayıtlar katılmaz; kaçının neden katılmadığı yazılır.
- **Değer verilmez, nedeni yazılır:** en az 3 günden 5 uygun kayıt yoksa; kayıtlar birbirini tutmuyorsa; insülini kendisi ayarlayan bir sistem kullanılıyorsa.
  Sonrasında 70'in altına inilen saatlerde insülini artıran değer verilmez: düşükle biten kayıtlar ölçülemediği için sonuç o yöne kayar.
- Bir seferde en çok %10 değişir ve değişiklikten sonraki 3 gün yenisi önerilmez
  ([Royal Children's Hospital](https://rch.org.au/diabetes/Diabetes-technology/Pump_therapy__dose_adjustment)). En az 5 kayıt koşulu
  [Tyler ve ark. 2020](https://pmc.ncbi.nlm.nih.gov/articles/PMC7384292) çalışmasındandır. Öteki eşikler uygulamanın kendi seçimidir.
- Bazalın doğru olduğu varsayılır. Uzun etkili insülin kaydı hesaba katılmaz, bazal denetlenmez. Tahmin klinik olarak doğrulanmamıştır; yalnız sentetik veriyle denenmiştir.

### Yapay zeka yorumu (isteğe bağlı)

"Şimdi ne yapmalı?" ve "Kayıtlardan K/İ ve İDF" ekranlarına Claude'un yorumunu ekler: şekerin gidişini, öğünleri, etkisi süren insülini ve o saatlerin
olağan değerlerini birlikte anlatır; oranlar için nedeniyle birlikte bir değer önerebilir. Uygulamanın kendi önerisi ve hesabı hemen görünür, yorum
ayrı istekle sonradan gelir. **Kapalıysa, anahtar veya internet yoksa, 45 saniyede yanıt gelmezse ekranlar yorumsuz, eskisi gibi çalışır** ve nedeni yazılır.

- **Doz rakamı yapay zekadan gelmez.** Ünite, insülin yapma talimatı veya gönderilen veride bulunmayan sayı içeren metin gösterilmez (`AiRules.java`).
  Bu denetim bilinen tehlikeli biçimleri eler; yorumun doğru olduğunu göstermez.
- **Sorulmayan durumlar:** şeker bilinmiyor, düşük, hızlı düşüyor veya yarım saatte düşebilir; son 15 dakikada düşük veya belirti var; keton var; şeker 400'ün üstünde.
  Buralarda yalnız sabit kurallar yazar, "Yeniden yorumla" düğmesi çıkmaz, öneride "bir şey yapmanız gerekmiyor" denmez. Şeker aralıkta olsa bile
  kartın başlığı nedeni söyler ("Keton yükselmeye başlamış, şeker aralıkta") ve kenarı uyarı rengine döner.
- **K/İ ve İDF önerisi** yalnız uygulamanın da değişiklik önerdiği satırda, aynı yönde ve en çok %10 olabilir; daha çok insülin yönünde uygulamanın
  önerisini aşamaz. Sınırı aşan değer kısılmaz, atılır. Kişi seçip uygulamadıkça ayar değişmez ve sunucu uygularken sınırları yeniden denetler.
- Ekran açılınca bir kez sorulur. Ölçüm veya kayıtlar değişince yorum kalkar, yenisi düğmeyle istenir. Ekran 10 dakika içinde aynı veriyle
  yeniden açılırsa saklanan yorum gösterilir, ücret ödenmez. Yorumun altındaki "Yeniden yorumla" her zaman yenisini ister ve günlük sınıra sayılır.
- **Gizlilik:** Başlangıçta kapalıdır; yalnız günlük sahibi, neyin gittiğini okuyup açar. Ad, öğün ve kaynak adı, not, belge ve tarih gönderilmez
  (gidenlerin tamamı `Assistant.java` içindeki kayıt türleridir). Varsayılan model veriyi 30 gün saklar.
- **Servis (`ai.service`):** örnek kipte `test`: "Test verisi" yazan uydurma yorum. Kişisel kipte ve bulutta `none`: bölüm hiç görünmez.
- **Gerçek servisi açmak (ücretli):** fotoğraf servisindeki gibi `ANTHROPIC_API_KEY` tanımlayıp sunucuyu `--ai.service=claude` ile (Docker'da
  `AI_SERVICE=claude` ortam değişkeniyle) başlatın, sonra ekrandan onaylayın. Tahmini ücret: "Şimdi" yorumu yaklaşık 0,04 $, oran yorumu 0,09 $
  (hesapla bulundu, ölçülmedi). Bir günlük için günde en çok `ai.daily-limit` (40) yorum, model `ai.model` ile değişir.

### Telefondan kişisel günlük

Önce web'den şifreyi belirleyin. Sonra sunucuyu telefon bağlantısıyla başlatın:

```bash
cd backend-spring && mvn spring-boot:run -Dspring-boot.run.profiles=kisisel,telefon
```

Sunucu bir adres ve 16 karakterlik güvenlik kodu yazar (sunucu [buluttaysa](deploy/README.md) kod boş bırakılır). Telefon aynı ağdayken uygulamada Günlük sekmesinden
"Kişisel günlüğe bağlan"ı açıp adresi, kodu ve şifreyi girin. iPhone yerel ağ izni isterse izin
verin. Bilgisayarın güvenlik duvarı sorarsa yalnız özel (ev) ağ için izin verin. Bilgisayarın adresi değişirse bağlantıyı kaldırıp yeni adresle bağlanın; modemden sabit adres vermek bunu önler.

- **Korunan:** Ağa yalnız HTTPS kapısı (8443) açılır, kayıtlar şifre ister. Kod sunucunun sertifikasını tanıtır; uyuşmazsa
  telefon şifreyi göndermez. Şifre, siz isterseniz telefonda saklanır: iPhone'da anahtar zincirinde, Android'de
  Android Keystore anahtarıyla şifrelenmiş olarak.
- **Korunmayan:** Aynı ağdaki biri yanlış şifre deneyerek girişi geçici olarak kilitleyebilir, ama kayıtları göremez. Bu yüzden
  `telefon` profilini yalnız güvendiğiniz ağda açın ve modemden internete kapı yönlendirmeyin.
- Bilgisayar kapalıyken veya telefon ev dışındayken kayıt eklenemez; telefon kayıtları biriktirmez. Bu sırada alınan sensör
  ölçümleri, kaynak hâlâ veriyorsa sonraki bağlantıda gönderilir.

### Paketler (kapalı)

Uygulama satışa açılırsa kullanılacak ücretsiz, bireysel ve aile paketleri. **Kapalıdır (`plans.enabled=false`) ve kapalıyken her özellik herkese açıktır.**
Yalnız birden çok günlüklü sunucuda açılır; bulutta `PLANS_ENABLED=true`.

| | Ücretsiz | Bireysel | Aile |
|---|---|---|---|
| Canlı şeker, uyarılar, kilit ekranı, elle kayıt, doz hesabı, 7 ve 14 günlük rapor, verinin indirilmesi | var | var | var |
| Kendi günlüğü | 1 | 1 | 10 |
| Aynı anda bakım veren | 2 | 2 | sınırsız |
| Fotoğraftan tahmin ve yapay zeka yorumu, her biri ayda | yok | 30 | 60 |
| 30 ve 90 günlük rapor, randevu özeti, kayıtlardan K/İ ve İDF | yok | var | var |
| Uzmanla görüntülü randevu almak | yok | var | var |
| Bakım görevi açmak | yok | yok | var |
| Belge alanı, günlük başına | 50 MB | 500 MB | 500 MB |
| Tasarımlar (istemci denetler) | Ufuk | hepsi | hepsi |

- **Güvenlikle ilgili hiçbir şey pakete bağlı değildir** ve `PlansTest` bunu denetler. Güvenlikle ilgili yeni bir adrese `plans.require` yazmayın.
- **Biten paket hiçbir şeyi gizlemez:** eklenmiş kişinin erişimi, ikinci günlük, açık görev ve belgeler durur. Yalnız yenisi eklenemez.
- Paket günlük sahibinin hesabındadır; davetle katılan kişi o günlükte sahibin paketini kullanır.
- Deneme 14 gün, aile paketi, hesap başına bir kez; servis hakkı bireysel paketinki kadardır. Sunucuyu yöneten kişiye sınır yoktur.
- Alınamayan sonuç haktan düşmez. Yorum hakkı bitince "Şimdi ne yapmalı?" ekranı uygulamanın kendi önerisiyle sürer.
- Sınırlar `plans.monthly-photos`, `plans.monthly-comments` ve `plans.document-mb` ile değişir. Haklar tahmini servis ücretine göre seçildi, ölçülmedi.
- **Ödeme bağlı değildir ve fiyat yazılmaz.** Paketi sunucuyu yöneten kişi verir (`PUT /api/v1/account/plans`). Apple ve Google ödemesi bağlanınca
  sunucunun doğruladığı satın alma `Plans.grant` ile yazılacaktır. Telefon ve web ekranları henüz yoktur.

### Uzman görüşmesi (kapalı)

Tip 1 diyabetle ilgilenen doktor, hemşire ve diyetisyenden görüntülü veya yüz yüze randevu alma ve görüntülü görüşme. **Kapalıdır (`appointments.mode=off`); açılınca yalnız
uydurma uzmanlarla çalışır (`sample`, `contract/sample-professionals.json`) ve ekranda bu yazar.** Gerçek uzman eklemenin bir yolu bilerek yoktur.
Web'de ve Android'de Bakım bölümündedir; iPhone ekranları henüz yoktur. Android'de görüşme, sunucunun `gorusme.html` sayfasında,
uygulamanın içinde açılır; giriş bileti adrese yazılmaz, kamera ve mikrofon yalnız o sayfaya verilir.

```bash
cd web && npm run build
cd ../backend-spring && mvn spring-boot:run -Dspring-boot.run.profiles=kisisel -Dspring-boot.run.arguments="--appointments.mode=sample --spring.web.resources.static-locations=file:../web/dist/"
```

- **Randevu:** 14 günün boş saatleri, en erken 1 saat sonrası, en çok 3 yaklaşan randevu. Bir saat iki aileye verilmez (`server_slot`).
  24 saat ve 15 dakika önce hatırlatma gelir. Görüşmeye 10 dakika kala katılınır.
- **Yüz yüze:** "Görüşme türü"nden seçilir; özel hastane ve merkezlerdeki uzman, kurumun adresi ve telefonu, günü ve saati görünür. Bilgilendirmesi ayrıdır
  (`Appointments.inPersonNotice`). Aynı uzmanın görüntülü saatiyle ortak takvim kullanır. Gerçek hastane bağlantısı yoktur: bunun için hastaneyle veya
  randevu sağlayıcısıyla anlaşma gerekir. Devlet hastanesi randevusu MHRS'dedir, ekran oraya bağlantı verir.
- **Acil durum için değildir:** kartta, randevu alırken ve katılırken önce 112 yazar; "acil değil" denmeden ilerlenmez.
- **Kayıt paylaşımı:** hiçbir kayıt kendiliğinden seçili gelmez. Kişi bölümü, dönemi ve ne zaman kapanacağını seçer, uzmanın göreceğinin aynısına bakar ve
  ayrıca açık rıza verir. Paylaşım 1 gün önce açılır, kopya çıkarılmaz, istenen an durur. Belge dosyaları ve telefon numaraları paylaşılmaz.
- **İzin:** görmek ve katılmak "sağlık" veya "paylaşım" izniyle, geri kalanı "paylaşım" izniyledir. Kişi kendisinin göremediği kaydı paylaşamaz.
- **Paket:** görüntülü randevu bireysel ve aile paketindedir, yüz yüze randevu her pakette alınır. Paket bitince alınmış randevu, katılma, iptal ve paylaşımı durdurma sürer.
- **Görüntü servisi:** ayarlanmadıysa görüşme ekranı bağlantısız, örnek olarak açılır. Önerilen, Türkiye'deki kendi sunucumuzda LiveKit'tir (Apache 2.0);
  LiveKit Cloud da aynı ayarlarla çalışır. Kayıt alınmaz. Bu bilgisayarda denemek için `livekit-server --config deploy/gorusme/livekit.yaml` ve
  `--appointments.video-url=ws://127.0.0.1:7880 --appointments.video-key=deneme --appointments.video-secret=yalniz-bu-bilgisayarda-deneme-icin-anahtar`.
- **`gorusme.html`:** telefon uygulamalarının içinde açılacak görüşme ekranı. Oturumu yoktur; belgeyi adresten değil, yalnız içinde açıldığı uygulamadan alır.

Gerçek uzmanla açmadan önce ([yönetmelik](https://www.lexpera.com.tr/mevzuat/yonetmelikler/uzaktan-saglik-hizmetlerinin-sunumu-hakkinda-yonetmelik), RG 10.02.2022/31746; metinleri hukukçu görmedi):

1. Hizmeti yalnız Bakanlıktan uzaktan sağlık hizmeti izni olan sağlık tesisi verebilir; uzman o tesiste çalışıyor olmalıdır.
2. **Görüşme yazılımının kendisi de Bakanlığa tescilli olmalıdır** (madde 5). Ya bu yazılım tescil edilir ya da tesisin tescilli sistemi kullanılır.
3. Kimlik doğrulama, kayıtların Bakanlık sistemine gönderilmesi ve bilgilendirme metinleri tesisle birlikte tamamlanır. Bugünkü metin taslaktır (`Appointments.TEXTS`).
4. Diyetisyen ve hemşirenin tek başına görüşmesi, aracı uygulamanın yeri ve 18 yaşından küçükler hukukçuya sorulmalıdır.

### Karbonhidrat tahmini

Öğün formundaki "Yiyecek seç, karbonhidratı hesapla", yiyecekleri fotoğraftan veya listeden alır, gramdan karbonhidratı ve olabileceği
aralığı hesaplar, sonucu forma yazar. Kaydı kullanıcı kontrol edip kendisi ekler. Tahmin doz hesabına kendiliğinden aktarılmaz.

- **Öğün listesi:** Yiyecek adla aranır, sık yenenlerden veya başlıklardan seçilir; "+" ilk porsiyonu hemen ekler, ada dokununca porsiyon ve miktar seçilir
  (web'de miktar öğün listesinde değişir). Birkaç yiyecek eklenir, toplam altta görünür. Fotoğrafın bulduğu yiyecekler de aynı listeye gelir ve düzeltilir.
  Forma yazdıktan sonra "Seçilen yiyecekleri düzelt" listeyi yeniden açar; seçim kaydedilmez, kayıtta yalnız öğün adı ve karbonhidrat kalır.
- **Yiyecek tablosu:** `contract/foods.json`, 350 yiyecek, 15 başlık. Karbonhidrat değerleri lif hariçtir ve ABD Tarım Bakanlığı'nın besin veritabanıyla
  (FoodData Central: SR Legacy 2018, FNDDS 2024) karşılaştırıldı. Börek, gözleme, mantı, lahmacun, pide, çiğ köfte, tarhana, künefe, tantuni, aşure ve boza gibi
  yemeklerin orada karşılığı yok: değerleri tahmindir, payları en az ±%35 tutuldu. Porsiyon gramları ve aralık payları
  (tartılan ±%15, porsiyon yiyeceğe göre, fotoğraf en az ±%35) varsayımdır, ölçülmedi.
- **Neden başka veritabanı yok:** TürKomp'ta (645 gıda) tüm haklar saklıdır, uygulamada kullanmak TÜBİTAK ile sözleşme ister. Open Food Facts ücretsizdir ama
  paketli ürünler içindir, verisi gönüllülerin girdiği ve doğruluğu garanti edilmeyen veridir; lisansı (ODbL) birleştirilen tablonun da açık yayımlanmasını ister.
  İleride barkod okutmak için ayrı bir kaynak olarak eklenebilir.
- **Paketli besinin etiketi:** "Paketli besinin etiketini oku", etiketin fotoğrafından karbonhidrat satırını, sayının 100 g (ml) için mi bir porsiyon için mi
  yazıldığını ve porsiyonu okur. Ücretsizdir ve fotoğraf cihazdan çıkmaz: web'de Tesseract (yaklaşık 6 MB, ilk kullanımda bu sunucudan iner), iPhone'da
  Apple Vision, Android'de uygulamaya gömülü ML Kit. ML Kit'in Google'a kullanım istatistiği gönderen parçası Android uygulamasından çıkarıldı.
  Okunan sayı kendiliğinden kullanılmaz: etiketin o bölümü gösterilir, kişi karşılaştırıp düzeltir ve onaylar. Sayı etiketteki şeker, enerji veya
  porsiyon sütunuyla tutmuyorsa uyarı çıkar; uyarı çıkmaması sayının doğru olduğunu göstermez.
- **Okuma kuralları:** `web/src/label.ts`, `Label.kt` ve `Label.swift` aynı kuralı uygular; ortak örnekler `contract/label-cases.json`. Hangi sütuna ait olduğu
  anlaşılmayan veya birimi okunamayan sayı öyle işaretlenir. Türkiye ve Avrupa etiketinde karbonhidrat lif hariçtir; ABD biçimi etiket için uyarı çıkar.
- **Besinlerim:** Onaylanan besin istenirse günlüğe şifreli kaydedilir (`sealed_food`) ve sonraki sefer listeden seçilir. Aynı adla kaydedilen, eskisinin yerine geçer.
  Etiketteki değerin payı ±%20'dir ([AB'nin etiket toleransı](https://assets.publishing.service.gov.uk/media/5a7cc3eced915d63cc65cb79/EU-Guidance-on-Tolerance.pdf)).
- **Fotoğraf servisi (`photo.service`):** Örnek kipte `test`: fotoğrafa bakılmaz, ekranda "Test verisi" yazan uydurma sonuç gelir.
  Kişisel kipte `none`: fotoğraf düğmesi görünmez, liste çalışır. Uydurma sonuç kişisel kipte açılamaz.
- **Gerçek servisi açmak (ücretli):** [platform.claude.com](https://platform.claude.com) hesabında kredi alıp API anahtarı oluşturun,
  anahtarı sunucuyu başlatan ortamda `ANTHROPIC_API_KEY` olarak tanımlayın ve başlatma komutuna
  `-Dspring-boot.run.arguments=--photo.service=claude` ekleyin. Model `photo.model` ile değişir (varsayılan `claude-opus-5-6`).
- **Gizlilik:** Telefon fotoğrafı küçültür, konum bilgisini atar. Sunucu fotoğrafı saklamaz; gerçek servis açıksa Anthropic'e
  gönderir. Varsayılan model veriyi 30 gün saklar.

### Tarifler

28 tarif: kahvaltı, öğle, akşam ve ara öğün. Web'de "Tarifler" sekmesi, Android'de Bakım sekmesindeki "Tarifler" kartı; öğün tahmininde de "Tariflerden seç" vardır. iPhone ekranları ayrıca ekleniyor.
Kartta ve sayfada en büyük sayı bir porsiyonun karbonhidratıdır. "Öğüne ekle" yiyecek listesiyle aynı yoldan gider: porsiyon sorulur, kişi onaylar, sonucu forma kendisi yazar.

- **Veri:** `contract/recipes.json`. Malzemeler gram olarak durur, porsiyonun değerlerini sunucu hesaplar (`GET /api/v1/recipes`). Karbonhidrat lif hariçtir; `foods.json`'da olan
  malzeme değerini oradan, kalanı ve enerji, protein, yağ, lif değerlerini FoodData Central'dan (SR Legacy 2018) alır.
- **Seçim kuralı:** Bir porsiyon en çok 45 g, ara öğün en çok 30 g karbonhidrat. Eklenmiş şeker, bal, pekmez, beyaz un ve beyaz pirinç yoktur; yalnız kurabiyede az bitter çikolata vardır.
  Sınırlar tercihtir, kılavuz kuralı değildir; kılavuzlar herkes için tek bir karbonhidrat miktarı vermez.
- **Pay:** ±%25. Varsayımdır, ölçülmedi. Yemek eşit bölünmezse veya malzeme tartılmazsa gerçek değer bunun dışına çıkabilir.
- **Uyarılar:** Yağı veya proteini yüksek tarifte geç yükselme notu çıkar. Her tarifte, düşük şekeri düzeltmek için uygun olmadığı yazar. Gluten süzgeci yalnız malzemeye bakar, bulaşmayı bilemez.
- **Resimler:** `design/recipes/draw.js` kodla çizer (`node design/recipes/draw.js`), dışarıdan görsel yoktur.

## Topluluk (deneme, kapalı)

Tip 1 diyabetlilerin soru sorduğu, sohbet ettiği ve sesli toplantı yaptığı ayrı bir site. **Varsayılan olarak kapalıdır ve gerçek kişilere
açılamaz:** yalnız bu bilgisayarda çalışır. Varsayılan kipte kişiler uydurmadır, veriler bellektedir ve sunucu kapanınca silinir. `community.open=true`
yapılırsa sunucu eksikleri yazıp başlamaz (`Launch.java`): e-Devlet yaş doğrulaması, avukat onaylı metinler ve iletişim adresi gibi.

```bash
cd web && npm ci && npm run build:topluluk
cd ../community-spring && mvn spring-boot:run      # http://127.0.0.1:8090
```

Günlükte "Topluluk" bağlantısını göstermek için günlük sunucusunu `--community.url=http://127.0.0.1:8090` ile başlatın. Telefon
uygulamalarında bağlantı yoktur; sayfa telefon genişliğine uygundur ve açılış kararıyla birlikte eklenecektir.

Sesli toplantıyı denemek için [LiveKit](https://github.com/livekit/livekit/releases) sunucusunu indirip çalıştırın (Apache 2.0, ücretsiz):

```bash
livekit-server --config deploy/topluluk/livekit.yaml
cd community-spring && mvn spring-boot:run -Dspring-boot.run.arguments="--meetings.browser-url=ws://127.0.0.1:7880 --meetings.server-url=http://127.0.0.1:7880 --meetings.key=deneme --meetings.secret=yalniz-bu-bilgisayarda-deneme-icin-anahtar"
```

Kalıcı kip (`kalici` profili) verileri ve oturumları PostgreSQL'de tutar, uydurma kişileri eklemez ve birden çok kopyayla çalışabilir. Bu kip de
yalnız bu bilgisayardan açılır:

```bash
cd community-spring && DATABASE_URL=jdbc:postgresql://127.0.0.1:5432/topluluk DATABASE_USER=... DATABASE_PASSWORD=... \
  mvn spring-boot:run -Dspring-boot.run.profiles=kalici
```

- **Denetçi atamak:** `community.moderators` ayarına üye kimliklerini virgülle yazın ve sunucuyu yeniden başlatın. Kimlik, üyenin indirdiği verideki
  `id` alanıdır. Uygulamanın içinden denetçi atanamaz.
- **Kurallar ve rıza:** kurallar ile aydınlatma metni giriş yapmadan okunur; ikisi de avukatın görmediği **taslaktır**. Sağlık bilgisi için açık rıza
  ayrı kutudadır, zamanı ve metin sürümü (`Members.TEXTS`) saklanır. Sürüm değişince üye yeniden onaylayana kadar yazamaz.
- **Kurtarma kodu:** e-posta istenmediği için şifre, hesap açılırken bir kez gösterilen kodla yenilenir. Kod kullanılınca değişir ve eski oturumlar kapanır.
- **Günlükten ayrılık:** ayrı sunucu, veritabanı, hesap ve adres. Kodlar birbirine bağımlı değildir. Günlük yalnız bağlantıyı gösterir;
  hiçbir kayıt, ad veya adres göndermez. Topluluk tanı, şeker, doz, gerçek ad, e-posta ve telefon sormaz.
- **Yaş:** 15 yaşından küçükler katılamaz. 15–17 yaş ve yetişkin alanları ayrıdır; iki taraf birbirini göremez ve yazamaz. 18 yaşından
  küçükler toplantıya katılamaz. Yaş bugün yalnız beyana dayanır. Gençlerin alanı varsayılan olarak kapalıdır;
  denemek için `--community.youth=true` verin.
- **Özel mesaj yoktur.** Bağlantı, e-posta, telefon ve hesap adı içeren yazı yayımlanmaz. Süzgeç (`PostRules.java`) aşılabilir; asıl denetim kişilerdedir.
- **Denetim:** üç kişinin bildirdiği yazı (gençlerde ve çocuk güvenliği bildiriminde tek bildirim) karara kadar gizlenir.
  Denetçi kendisiyle ilgili bildirime karar veremez. Karar gerekçelidir, üye görür ve bir kez itiraz eder.
  Sohbet yalnız nöbette denetçi varken yazmaya açılır. Denetçisiz kalan toplantı 2 dakikada kapanır.
- **Engelleme** iki yönlüdür: iki üye birbirinin yazısını görmez, toplantıda sesini duymaz.
- **Acil durum:** acil belirti geçen yazı gönderilmeden 112 uyarısı çıkar; yine de gönderilirse denetçinin önüne ilk sırada gelir.
- **Toplantı:** yalnız ses, en çok 50 kişi. Uygulama kayıt almaz.
- **Saklama:** sohbet 30 gün; kaldırılan yazı, sonuçlanan bildirim ve denetim geçmişi 90 gün. Hesap silinince üyenin yazıları hemen silinir;
  bildirilmiş yazının kopyası karara ve sonraki 90 güne kadar kalır. Üye verisini indirebilir.

## Diller

Uygulamanın dili varsayılan olarak Türkçedir; ikinci dil İngilizcedir. Dil uygulamada seçilir, cihazın dilinden alınmaz.
Seçim Ayarlar penceresindedir. İngilizce çeviriyi bir sağlık uzmanı kontrol etmedi; ekranda da yazar.

- **Metin yazmak:** Dört parçada da `tr("Kaydet")`, değişkenle `tr("{0} dakika önce", n)`. Türkçe metin anahtardır; çevirisi
  `contract/i18n/en.json` içindedir (alfabetik sıralı). Tekil ve çoğul: `"{0} {0|reading|readings}"`. Cümleyi parçalardan birleştirmeyin.
  `tr()` sonucunu `static`, `static let` veya en üst düzey `val` içinde saklamayın; dil değişince eski kalır.
- **Sunucu:** İstemci seçilen dili `App-Language` başlığıyla bildirir, sunucu metni o dilde yazar (`Texts.java`). Kişinin yazdıkları çevrilmez.
- **Sayı alanları:** Her dilde virgül de nokta da ondalık ayırıcıdır. "1,500" ve "1.500" gibi binlik sanılabilecek yazımlar tahmin edilmez,
  kabul edilmez.
- **Dil eklemek:** `contract/i18n/languages.json` dosyasına bir satır ve aynı klasöre `<kod>.json` ekleyin. İzin soruları, düğme ve widget adları için
  `ios/App/<kod>.lproj`, `ios/Widget/<kod>.lproj`, `ios/project.yml` ve `android/app/src/main/res/values-<kod>` da gerekir.
- **Güvenlik:** `web/test/i18n.test.ts` dört parçadaki kaynağı okur; çevirisi eksik, değişkeni veya sayısı farklı tek bir metin varsa
  test kalır. Bu yüzden yarısı çevrilmiş bir dil yayımlanamaz. Çeviri çalışırken bulunamazsa cümle bütünüyle Türkçe gösterilir.
- Çeviriler bir sağlık uzmanı tarafından denetlenmedi.

## Sesli komut ve erişilebilirlik

Mikrofon düğmesi web, Android ve iPhone'da aynı cümleleri anlar: ekran açma ("raporu aç"), kayıt ("45 gram karbonhidrat makarna yedim",
"4 ünite insülin yaptım") ve soru sorma ("şekerim kaç?"). Notlar da sesle yazılabilir.

- **Onay:** Söylenen insülin, şeker ve karbonhidrat değeri yalnız formu doldurur ve ne anlaşıldığı yazılır. Kişi ekranda onaylamadan
  hiçbir kayıt yapılmaz. Sesle doz önerilmez, pompaya komut gönderilmez.
  Planlanan, atlanan, önerilen, sorulan veya yapılmadığı söylenen doz formu doldurmaz. "Sanırım" gibi kuşkulu sözde miktar boş kalır.
  İnsülinin türünü söz belirler, formda önceden seçili tür geçerli olmaz. Tür söylenmezse hızlı etkili seçilir ve bu, formda yazılır.
- **Ses nerede işlenir:** Yalnız cihazda. Android'de 12 ve üstü, iPhone'da cihazda o dilin tanınması gerekir; web'de tarayıcı cihazda
  tanımayı desteklemiyorsa mikrofon kapalıdır. Her durumda aynı komut yazılarak da verilebilir. Ücretli ya da dış servis kullanılmaz.
- **Kurallar:** Üç uygulama da `contract/voice-cases.json` ve `voice-cases-en.json` içindeki örnekleri aynı biçimde anlamak zorundadır; yeni
  bir cümleyi önce oraya ekleyin. İngilizce söz, `contract/voice-en.json` içindeki sıralı kurallarla Türkçe kuralların tanıdığı sözcüklere
  çevrilir. Komutlar uygulamanın diliyle söylenir.
- **Erişilebilirlik ayarları:** Yazı boyutu, yüksek karşıtlık, büyük düğmeler ve yanıtları sesli okuma. Ayarlar cihazda saklanır; topluluk sayfasında ayrıca seçilir.

## Web

```bash
cd web && npm install && npm run dev
```

## Android

Android Studio ile `android/` klasörünü açın (compileSdk 37.1). Emülatör örnek arka uca `10.0.2.2:8080` üzerinden
ulaşır. Gerçek telefonda örnek arka uç aranmaz; bkz. [İlk açılış](#ilk-açılış-ve-cihazlarım).

## iOS

macOS, Xcode ve [XcodeGen](https://github.com/yonaskolb/XcodeGen) gerekir.

```bash
cd ios && xcodegen generate && open BakimGunlugu.xcodeproj
```

Simülatör örnek arka uç için `localhost:8080` adresini kullanır. Gerçek iPhone'da örnek arka uç aranmaz.

Apple Watch uygulamasını da derlemek için Xcode'un watchOS desteği (Settings > Components) gerekir:

```bash
cd ios && xcodegen generate --spec project-watch.yml && open BakimGunlugu.xcodeproj
```

## İlk açılış ve Cihazlarım

Yeni kurulan uygulama bir rehberle açılır (iPhone ve Android): uygulama ne yapar, sensör, pompa, kilit ekranı ve bildirim
izinleri, günlük. Her adım geçilebilir; Ayarlar > Kurulum rehberi aynı adımları yeniden gösterir.

- **Cihazlarım** (Ayarlar'da ve Canlı sekmesinde): sensör, pompa ve günlüğün durumu, her biri için tek düğme.
- **Günlük olmadan:** Canlı şeker, kilit ekranı ve şeker uyarısı çalışır. Günlük, Rapor ve Bakım sekmeleri ne göstereceklerini
  ve nasıl bağlanılacağını yazar. Günlüğü bilerek geçene eksik diye hatırlatılmaz.
- **Sensör ve pompa seçimi:** kişi cihazını listeden seçer (`Devices.kt`, `Devices.swift`); verinin hangi yolla, ne kadar geç geldiği ve
  yapılacaklar yazar. Pompa sensörden ayrı bağlanır, bkz. [Pompa bağlantısı](#pompa-bağlantısı). Pompaya komut gönderilmez.
- iPhone arayüz testi gerçek telefondaki ilk açılışı `NO_SAMPLE=1` ortam değişkeniyle dener.

## Canlı şeker

"Canlı" sekmesinde kullanıcı verinin geleceği kaynağı seçer. Telefon kaynağa doğrudan bağlanır; giriş
bilgisi arka uca gitmez; tek istisna, iPhone'da kullanıcının açtığı ["Uzaktan güncelle"](#iphoneda-uygulama-kapalıyken). Ölçümler yalnız kişi açarsa kendi [kişisel günlüğüne](#rapor) kaydedilir. Giriş bilgisi iOS'ta
anahtar zincirinde, Android'de anahtarı Android Keystore'da duran şifreli bir dosyada saklanır.

Uygulama açıkken yeni ölçüm yaklaşık 5 dakikada bir gelir. Bütün göstergeler ölçüm saatini yazar, 15 dakikadan eski değeri
"Güncel değil" olarak gösterir.

### Android'de kilit ekranı ve arka plan

"Canlı" sekmesindeki "Kilit ekranında göster" kartından açılır. Bir ön plan hizmeti her ölçüm beklendiğinde telefonu
uyandırıp kaynağa sorar; elle yenilemek gerekmez. Değer kilit ekranı bildiriminde, durum çubuğunda ve ana ekran
bileşeninde görünür. Sistemin garanti etmediği noktalar:

- Pil kısıtlaması kaldırılmazsa uyuyan telefonda yenileme 9 dakika veya daha çok gecikebilir. Kart bunu söyler ve ayarı açar.
- Bazı üreticiler arka plandaki uygulamaları ayrıca durdurur. "Zorla durdur" seçilirse uygulama açılana kadar yenilenmez.
- Telefon yeniden başlayınca, ilk kilit açılışından sonra sürer.
- İnternet yoksa veya kaynak ölçümü geç yayımlarsa yeni değer gelmez.
- Bildirim ve kilit ekranı ayarları değeri gizleyebilir. Öne çıkan canlı bildirim Android 16 ve sonrasında, kilit ekranı
  bileşeni yalnız destekleyen telefonlarda vardır.
- Google Play'de yayımlanırsa `specialUse` hizmeti ve pil izni ayrıca incelenir.

Bu bildirim sessizdir. Wear OS saat uygulaması yoktur; süregelen bildirimler saate aktarılmaz.

### Loop durumu

Kaynak Nightscout ise telefonların "Canlı" sekmesi Loop'un (veya AndroidAPS, Trio gibi OpenAPS türevlerinin) son çalışmasını, etkisi süren
insülini (IOB), emilmekte olan karbonhidratı (COB) ve sensör ile set yaşını gösterir. Sayılar sistemin kendi hesabıdır; uygulama
bunlardan doz hesaplamaz, pompaya komut göndermez.

- Son başarılı çalışma 15 dakikadan eskiyse uyarı, kontrol listesi ve düzelene kadar yapılacaklar çıkar
  ([LoopDocs](https://loopkit.github.io/loopdocs/troubleshooting/red-loop)'taki eşik). Hatalı deneme çalışma sayılmaz.
- 15 dakikadan eski IOB ve COB "güncel değil" diye, saatiyle yazılır. Kayıt yoksa bu söylenir, sıfır yazılmaz.
- Veri Nightscout üzerinden gelir: Loop'un telefonu internetsizse Loop çalışırken de uyarı çıkabilir. Uygulama kapalıyken
  Loop için bildirim gelmez.
- Erişim anahtarının `devicestatus` ve `treatments` okuma yetkisi olmalıdır (Nightscout'taki `readable` rolü yeter).

### Gece ve televizyon ekranı

Siyah zeminde uzaktan okunan değer, yönü, ölçüm saati ve son 3 saat. Ölçüm 15 dakikadan eskiyse "Güncel değil" yazar ve ok kalkar.
**Alarm vermez.** Değer renkle yorumlanmaz.

- **Telefonda:** "Canlı" sekmesindeki "Gece ekranı". Açık kaldığı sürece telefon uyumaz; "Loş" parlaklığı en aza indirir. Şarja takılı kullanın.
- **Televizyonda veya başka bir tarayıcıda:** kişisel günlük ister. Günlük sahibi web'de Paylaşım sekmesinden "Televizyon bağla" ile 10 dakika geçerli bir kod alır;
  televizyonda günlüğün adresi açılıp "Ekran kodum var" seçilir. "Bu cihazda aç" aynı ekranı o tarayıcıda açar ve günlük oturumunu kapatır.
- **Yetkisi:** Ekran yalnız şekeri okur; insülin, öğün, ad ve başka kayıtlar için yetkisi yoktur. Listeden kaldırılınca en geç yarım dakika içinde değer ekrandan kalkar
  (sunucuya ulaşamıyorsa son değer yaşıyla kalır). Bağlantı 180 gün sonra kendiliğinden biter.
- **Ölçümler nereden gelir:** Telefonda "Verileri kişisel günlüğe kaydet" açık kalmalıdır; telefon günlüğe yazmazsa ekran eskir ve bunu söyler.
- **Evdeki bilgisayarla:** `cd web && npm run build`, sonra sunucuyu `kisisel,telefon` profiliyle başlatın; televizyonda `https://<bilgisayarın adresi>:8443` açılır.
  Sertifikayı sunucu kendisi ürettiği için tarayıcı uyarır. Uyarıyı geçirmeyen televizyonda bu yol çalışmaz; [buluttaki](deploy/README.md) sunucuda uyarı çıkmaz.

### Şeker uyarıları (Android)

"Canlı" sekmesindeki kartla açılır; aynı arka plan hizmetini kullanır. **Sensörün kendi alarmının yerine geçmez:** telefon
kapanırsa, internet kesilirse veya uygulama durdurulursa uyarı gelmez. iPhone'daki uyarı [ayrıdır](#şeker-uyarıları-iphone) ve daha az güvenilirdir.

| Durum | Ne zaman | Yeniden çalar | "Sustur" süresi |
|---|---|---|---|
| Çok düşük | 54 mg/dL altı | 5 dakikada bir | 15 dakika |
| Düşük | Seçilen sınırın altı (65, 70 veya 80; başlangıçta 70) | 15 dakikada bir | 30 dakika |
| Düşüyor | Son 20 dakikanın eğimiyle 20 dakika içinde sınırın altına inecekse | 30 dakikada bir | 30 dakika |
| Yüksek | Seçilen sınırın (200, 250 veya 300) üstünde seçilen süre (hemen, 30, 60 veya 120 dakika) kesintisiz kalırsa; başlangıçta kapalı | 2 saatte bir | 2 saat |
| Hızlı değişim | Son 20 dakikanın eğimi dakikada 2 veya 3 mg/dL'yi geçerse; yükselişte yalnız 140 ve üstünde. Başlangıçta kapalı | Saatte bir | 1 saat |
| Veri yok | 20, 30 veya 60 dakika ölçüm gelmezse (son ölçüm düşükse 15), giriş reddedilirse | Saatte bir | 2 saat |

- Daha önemli durum susturmayı beklemez. Durum geçince bildirim kalkar.
- Düşük uyarıları alarm sesiyle, telefon sessizdeyken de çalar. Rahatsız Etmeyin alarmlara izin vermiyorsa duyulmaz. Yüksek uyarısı
  bildirim sesiyle çalar; şeker dakikada 1 mg/dL veya daha hızlı iniyorsa çalmaz.
- **Profiller:** Olağan, Uyku, Okul ve Spor'un sınırları ayrı ayrı saklanır (`AlertProfile.kt`); değiştirilmeyen profil Olağan'ınkini kullanır. Uyku her gün,
  Okul hafta içi seçilen saatlerde kendiliğinden geçerli olur; tatil takvimi yoktur. Elle geçilen profil 1–8 saat sonra kendiliğinden biter ve saatine göre olanın
  önüne geçer. Geçerli profil ve sınırları kartta yazar. Düşük, çok düşük ve veri yok uyarıları hiçbir profilde kapatılamaz.
- **15 dakika sayacı:** düşük bildirimindeki veya "Şimdi ne yapmalı?" ekranındaki "Şeker verdim" düğmesiyle başlar, dolunca yeniden ölçmeyi
  hatırlatır. Sayaç sürerken aynı düşük uyarısı çalmaz, çok düşük uyarısı yine çalar. Uyarılar kapalıyken de çalışır.
  iPhone'da yalnız "Şimdi ne yapmalı?" ekranında, şeker düşükken çıkar ve olağan bildirim sesiyle gelir.
- Eşikler ve süreler `Alert.kt` dosyasındadır; klinik olarak doğrulanmamıştır.

### Şeker uyarıları (iPhone)

"Canlı" sekmesindeki kartla açılır, başlangıçta kapalıdır. **Kaçabilir ve sensörün kendi alarmının yerine geçmez;** kart da bunu yazar. Ücretli Apple üyeliği istemez.

- Uygulama ölçümü okuduğu an, arka planda uyandığında da, telefonun kendi bildirimini gönderir. Bütün uyarı ve profil kuralları
  Android'dekiyle aynıdır (`GlucoseAlert.swift`, `AlertProfile.swift`). Profil Kestirmeler'den de değiştirilir.
- Uygulama ekranda değilken ölçümü "Arka planda güncelle" okur (aşağıda). Bu kapalıysa, internet yoksa, telefon görüşmesi güncellemeyi durdurduysa veya
  uygulama değiştiriciden kapatıldıysa uyarı gelmez. Uzaktan güncelleme bu uyarıyı çalıştırmaz.
- Olağan bildirim sesiyle gelir; sessizde ve Odak açıkken duyulmaz.
- Her yeni ölçümde, 30 dakika sonrasına "uyarı çalışmıyor" bildirimi kurulur ve sonraki ölçümde ertelenir. Uygulama hiç uyanmasa da bu bildirim gelir.
- Ne sıklıkta kaçtığı bilinmiyor.

### Kim ilgileniyor?

Şekeri izleyenler "Ben ilgileniyorum" veya "Bakabilir misiniz?" diyebilir (`/api/v1/attention`). Yalnız son haber şifreli saklanır ve 30 dakika sonra gösterilmez.
Şeker verildiği anlamına gelmez ve **kimsenin uyarısını susturmaz.** Şekeri görme izni olan herkes görür ve verir.

- Uygulama açıkken "Canlı" sekmesinde (web'de günün başında) 30 saniyede bir okunur.
- Uygulama kapalıyken yalnız kişi açarsa ve günlüğün şifresi telefonda saklıysa, yeni ölçüm için uyanınca okunur; bu yüzden gecikir. iPhone günlüğün şifresini
  kilitliyken okutmaz: telefon yeniden başladıysa uygulama bir kez açılana kadar haber gelmez. Anında haber, ücretli Apple üyeliği ister.
- Düşük şeker bildirimine "Ben ilgileniyorum" düğmesi eklenir. Haber gönderilemezse bu da bildirilir. Bildirimdeki düğme denenmedi.

### Siri, simge ve Apple Sağlık (iPhone)

- **Siri ve Kestirmeler:** "Bakım Günlüğü şekerim kaç" son ölçümü yaşıyla söyler; kilitli telefonda önce kilit açılır. Uyarı profili de buradan değiştirilir.
- **Simgede değer:** isteğe bağlıdır. Ölçüm 15 dakikayı geçince sayı, uygulama uyanmasa da kalkar.
- **Kilit ekranı:** grafik veya büyük değer seçilir. Loop kullanılıyorsa IOB ve COB da yazar; ölçümden 10 dakikadan eskiyse yazılmaz. iOS 18'den itibaren Apple Watch'ta,
  iOS 26'dan itibaren CarPlay'de küçük düzen kullanılır.
- **Apple Sağlık'a şeker yazma:** kapalı gelir, yalnız açıldıktan sonraki ölçümler yazılır. Kayıt telefonun sahibine ait sayılır; başkasını izleyen telefonda açılmamalıdır.
  Kaynak değişince kendiliğinden kapanır. Uygulama Sağlık'taki şekeri okumaz.

### Apple Watch uygulaması

[`project-watch.yml`](#ios) ile derlenince saate de kurulur. Son değeri, yönünü ve üç saatlik grafiği gösterir; saat yüzüne "Canlı şeker" bileşeni eklenir. watchOS 10 ister.

- iPhone'daki "Uygulama dışında göster" ekranından açılır, kapalı gelir. Kaynağın girişi saatin anahtar zincirine kopyalanır, kapatınca saat bağlandığında silinir.
- Saat kaynağı kendi internetiyle okur; telefon yanında olmasa da çalışır. Saatte giriş yapılmaz.
- Uygulama açıkken her ölçümde yenilenir. Saat yüzündeki değeri iOS ve watchOS sınırlar: telefon saati günde en çok 50 kez uyandırabilir, bu yüzden 30 dakikada bir ve
  değer belirgin değişince uyandırır (`WatchSetup.swift`). Ölçüm saati her zaman yazar, 15 dakikadan eski değer gösterilmez.
- Kendi alarmı yoktur; telefonun uyarısı saate bildirim olarak gelir.
- **Denenmedi:** Uygulama ve saat yüzü bileşeni yalnız derlendi, hiç çalıştırılmadı. Girişin telefondan saate geçmesi ve ücretsiz Apple hesabıyla kurulum da denenmedi.

### iPhone'da uygulama kapalıyken

| Yer | Ne gösterir |
|---|---|
| Kilit ekranı, Dynamic Island, StandBy, eşlenmiş Apple Watch | Canlı etkinlik: değer, yön, ölçüm saati, son 3 saatin noktaları (Dynamic Island ve saatte grafik yoktur). Bağlanınca kendiliğinden açılır, "Uygulama dışında göster" ekranından kapatılır |
| Ana ekran, StandBy ve kilit ekranı bileşenleri | Aynı değer. iOS günde yaklaşık 40-70 yenilemeye izin verdiği için her ölçümü yakalamayabilir |

Güncellemeyi başlatan yollar:

1. **Arka planda güncelle:** Açık gelir, "Uygulama dışında göster" ekranından kapatılır. Uygulama ekranda değilken de kaynağın hesabını okur; sensöre
   bağlanmaz. iOS durdurmasın diye 5 saniyede bir milisaniyelik sessizlik çalar ve pil kullanımını artırır (`StayAwake.swift`). Ses kesintisiz çalınmaz: iOS,
   arka planda ses çalan uygulamanın canlı etkinliği değiştirmesine izin vermez. Uzun bir telefon görüşmesi okumayı, uygulama açılana veya iOS uyandırana kadar durdurabilir.
   App Store bu yolu reddedebilir; mağaza derlemesinde `ios/project.yml` içindeki `BakimStayAwake` kapatılır, `audio` silinir.
2. **Sunucudan:** Kişisel günlüğün sunucusu kaynağı okur ve her yeni ölçümü Apple'ın bildirim hizmetiyle
   yollar. iOS 18 ister. "Uzaktan güncelle" açılınca kaynağın girişi o bilgisayara gider ve veritabanında şifreli durur; kapatınca silinir.
3. **İkisi de kapalıysa:** iOS uygulamayı kendi uygun gördüğü anda uyandırır; değer gecikir.

iOS'un izin vermedikleri: canlı etkinlik 8 saat sonra biter ve yenisi uygulama açılınca, Kestirmeler'deki "Canlı şekeri yenile"
ile ya da uzaktan güncelleme açıksa sunucudan başlar; canlı etkinlik yalnız uygulama öndeyken açılabilir, bu yüzden bağlandıktan hemen sonra iOS'un
"Şifre kaydedilsin mi?" penceresi açıkken telefon kilitlenirse değer, uygulama yeniden açılana kadar kilit ekranında görünmeyebilir; uygulama değiştiriciden kapatılan uygulama uyandırılmaz; güncellemenin tam zamanı güvence altında değildir.

#### Uzaktan güncellemeyi açmak

Ücretli Apple Developer üyeliği gerekir. Üyelik alınınca:

1. developer.apple.com'da `org.bakimgunlugu.app` için Push Notifications'ı ve yayın (broadcast) özelliğini açın, bir APNs anahtarı (`.p8`) üretin.
2. `ios/project.yml` içindeki `aps-environment` satırını açın ve uygulamayı üyelik hesabıyla yükleyin.
3. Sunucuyu `kisisel,telefon` profilleriyle ve `push.apple-key-file`, `push.apple-key-id`, `push.apple-team-id` ayarlarıyla başlatın. Xcode'dan
   yüklenen derleme için `application.properties` içindeki sandbox adreslerini kullanın.
4. Telefonda kişisel günlüğe bağlanın, "Uygulama dışında göster" ekranından "Uzaktan güncelle"yi açın. Bu adım ev ağında yapılır; sonrasında telefon
   her yerde güncellenir. Bilgisayar kapanırsa güncelleme durur.

`.p8` dosyasını depoya koymayın.

#### Uyarıları sunucudan göndermek

Şeker uyarısı ve "Kim ilgileniyor?" haberi, telefonun uyanmasını beklemeden sunucudan da gelebilir (`/api/v1/phone-alerts`). Kapalı gelir. Yukarıdaki adımlardan sonra
`ios/project.yml` içinde `BakimRemoteAlerts` değerini `true` yapın; "Uygulama dışında göster" ekranında yeni bir seçenek çıkar.

- Sunucu, "Uzaktan güncelle" için okuduğu ölçüme telefondaki profil ve sınırları uygular. Kurallar iki yerdedir; `contract/alert-cases.json` ikisini aynı örneklerle sınar.
- Telefon aynı uyarıyı kendisi de bulduysa ikinci kez çalmaz. Bildirimin içinde şeker değeri vardır ve Apple'ın hizmetinden geçer.
- **Sessizde çalan çok düşük uyarısı** Apple'ın ayrıca onayladığı "Critical Alerts" iznini ister. Onaydan sonra `critical-alerts` satırı ve `BakimCriticalAlerts`,
  sunucuda `push.critical=true` açılır.
- Gerçek Apple hizmetiyle denenmedi.

| Kaynak | Bağlantı |
|---|---|
| Dexcom (G7 dahil) | Dexcom Share. Resmi ve belgelenmiş bir API değildir, haber verilmeden kapanabilir |
| FreeStyle Libre | LibreLinkUp (takip uygulaması) hesabı. Şifre saklanmaz, yalnız oturum anahtarı saklanır. Son 12 saat görünür. Resmi ve belgelenmiş bir API değildir, haber verilmeden kapanabilir |
| Eversense (denenmedi) | Eversense NOW (takip uygulaması) hesabı. Resmi ve belgelenmiş bir API değildir |
| Medtrum (denenmedi) | EasyFollow (takip uygulaması) hesabı, `easyview.medtrum.eu` sunucusu. Resmi ve belgelenmiş bir API değildir |
| twiist (denenmedi) | twiist insiight (takip uygulaması) hesabı. Resmi ve belgelenmiş bir API değildir |
| Tandem (denenmedi) | Pompayı kullananın Tandem Source hesabı. Şeker okunur; insülin şimdilik yalnız Android'de okunur. **Canlı değildir**, pompanın verisi yaklaşık saatte bir yüklenir. Resmi ve belgelenmiş bir API değildir |
| Glooko (denenmedi) | Pompayı veya sensörü kullananın Glooko hesabı; Omnipod 5 dahil. Şeker ve insülin okunur. **Canlı değildir**: Omnipod 5 en az 30 dakika geç, diğer cihazlar yüklendikçe gelir. Resmi ve belgelenmiş bir API değildir |
| Health Connect (Android, denenmedi) | Hesap gerekmez; xDrip+ veya Juggluco gibi bu telefondaki bir uygulamanın yazdığı şeker. Sibionics GS1 ve GS3 için yol budur: üreticinin hesabı başka uygulamalara açık değildir, sensörü Juggluco okur. İnsülin kaydı türü yoktur. Uygulama kapalıyken okumak için ayrıca arka planda okuma izni gerekir |
| Nightscout | Kullanıcının kendi sitesi, belgelenmiş API. Şeker ve insülin okunur |

"Denenmedi" yazan kaynakların biçimi açık kaynaklı projelerden ve işletim sistemlerinin belgelerinden alındı ve yalnız uydurma yanıtlarla sınandı; uygulama bunu bağlantı
ekranında da yazar. Gerçek bir hesapla değer, saat ve yön doğrulanınca `Vendor` içindeki `untried` kaldırılır. Birimi veya saati kesin
olmayan yanıt gösterilmez. Bu beş kaynağın şifresi Dexcom'unki gibi yalnız telefonda, şifreli saklanır; iPhone'da "Uzaktan güncelle" bu
kaynaklarla çalışmaz ve girişleri sunucuya gönderilmez. Biçimlerin kaynağı: Eversense için [Esel](https://github.com/BernhardRo/Esel),
Medtrum için [nightscout-easyview](https://github.com/nl-ruud/nightscout-easyview), twiist için [Nocturne](https://github.com/nightscout/nocturne),
Tandem için [tconnectsync](https://github.com/jwoglom/tconnectsync), Glooko için
[nightscout-connect](https://github.com/nightscout/nightscout-connect) ve Nocturne.

Bağlantı ekranında önce kaynak seçilir, sonra o kaynağın hesabı girilir. "Bağlantıyı dene" girişi sınar ve son ölçümü yazar, hiçbir şey
saklamaz. Bağlıyken aynı ekran dolu açılır: şifre alanı boş kalırsa ve hesap değişmediyse saklanan giriş kullanılır, hesap değiştiyse şifre
yeniden istenir. "İsim" isteğe bağlıdır; canlı ekranda ve bildirimlerde kaynağın verdiği adın yerine geçer.

Telefonda Nightscout seçildiyse "Canlı" sekmesi son 24 saatin boluslarını ve geçici bazallarını da gösterir. Kayıtlar yalnız
okunur ve telefona yazılmaz. Toplam hesaplanmaz; eksik miktar "bilinmiyor" görünür, sıfır sayılmaz. Bazal hızı
verilmiş miktar gibi gösterilmez. Glooko ve Android'de Tandem de insülin verir ve programlı bazalı da gösterir; öteki kaynaklardan insülin okunmaz.

#### Pompa bağlantısı

"Canlı" sekmesindeki "Pompa bağla", sensörden ayrı bir hesap bağlar: örneğin şeker Dexcom'dan, dozlar Glooko'dan (Omnipod 5) veya
Nightscout'tan (Loop, Trio, AndroidAPS, xDrip+) gelir. Yalnız okunur; pompaya hiçbir şey gönderilmez ve pompaya veya sensöre
Bluetooth'la bağlanılmaz. Pompa bağlıyken insülin yalnız oradan gösterilir ve günlüğe yazılır, sensörün kaynağındaki insülin kullanılmaz.

- **Geç gelen kayıt:** kaynağın kayıtları bir ana kadar gelmişse sonrası "doz yok" değil, "bilinmiyor" sayılır. Kayıt 15 dakikadan
  geride kaldıysa sunucu yakın zamandaki insülini bilinmiyor kabul eder ve doz hesabı yapmaz. Üç gündür hiç kayıt göndermeyen kaynak artık kullanılmıyor sayılır.
- **Duran köprü:** Nightscout'ta Loop veya OpenAPS durumu, yoksa son şeker ölçümü 15 dakikadan eskiyse aktarım durmuş sayılır.
- **Tandem (Android):** bitmemiş bolusun miktarı bilinmiyor yazılır. Pompanın saati beş dakikadan çok değiştirildiyse veya pompa yenilendiyse o günün
  kayıtları eksik sayılır ve günlüğe yazılmaz.
- **Medtronic:** CareLink'e doğrudan bağlanılmaz. Canlı veri için xDrip+ CareLink'i izleyip Nightscout'a yükler; geçmiş için CareLink dosyası aktarılır.
- Cihazlar ve verilerinin geldiği yollar tek listededir: `Devices.kt` ve `Devices.swift`. iPhone listesinde Apple Sağlık, Tandem dozları ve Sibionics yolu henüz yoktur.

Kişisel günlük bu kayıtları `PUT /api/v1/pump-events` ile alıp şifreli saklar ve günün işlem geçmişinde gösterir. Her
aktarım kaynağın gönderilen aralıktaki eski kayıtlarının yerine geçer; kaynakta düzeltilen veya silinen kayıt günlükte de
düzelir. Miktarı bilinmeyen doz toplama katılmaz. Telefon uygulamaları, otomatik kayıt
kapatılmadıysa ve uygulama öndeyken kayıtları kendiliğinden gönderir; ilk seferde son üç ayı da tamamlar. Aynı doz elle de yazıldıysa
yalnız iki dakika içindeki kayıt "olası kopya" sayılır; daha uzak saatle yazılan pompa dozu iki kez sayılır.

Yeni kaynak eklemek için iOS'ta `ios/BakimCore/Sources/BakimCore/GlucoseSource.swift`, Android'de
`android/core/src/main/kotlin/org/bakimgunlugu/core/GlucoseSource.kt` dosyasına bakın.

## Acil yardım, yakındaki hastane ve eczane

Web'de ve Android'de her ekrandaki "Acil yardım" düğmesi; giriş yapmadan da açılır. iPhone ekranı ayrı bir PR'dadır. Sırası: önce acil numara, sonra yakındakiler, sonra randevu.

- **Acil numara:** `contract/emergency-numbers.json`, 185 ülke. Uygulamanın içindedir; internet, giriş ve konum izni istemez. Bir numara yalnız en az iki
  kaynak aynı şeyi söylüyorsa listeye girdi: Wikipedia'nın ülke listesi ile Google libphonenumber veya Microsoft Teams'in acil numara tablosu (Aralık 2026).
  Doğrulanamayan ülkede bu açıkça yazılır ve 112 önerilir. Android ülkeyi telefonun şebekesinden bilir; web son seçilen ülkeyle açılır. İkisinde de
  elle değişir, konumla arama yapılınca bulunulan ülkeye geçer.
- **Yakındakiler** (`POST /api/v1/places`): konum yalnız düğmeye basınca sorulur, cihazda yaklaşık 100 metreye yuvarlanır, kaydedilmez ve günlüğe yazılmaz.
  Arama servisi isteği sunucudan alır; kişiyle ilgili başka bilgi görmez. "Açık", "nöbetçi" veya "acil servisi var" yalnız kaynak öyle yazıyorsa görünür.
- **Randevu:** MHRS'nin başka uygulamalara açık bir randevu servisini bulamadık. Uygulama MHRS'yi ve Alo 182'yi açar; MHRS girişini otomatik doldurmaz ve
  sayfayı okumaz. Özel hastanede doktor ve saat seçmek, hastaneyle anlaşma ister.

| Kaynak | Ne verir | Koşul |
|---|---|---|
| [OpenStreetMap](https://www.openstreetmap.org/copyright), Overpass ile | Dünyadaki hastane ve eczaneler; varsa telefon, saat ve acil servis bilgisi | Ücretsiz, ODbL; kaynak adı gösterilir. Gönüllü sunucu [private.coffee](https://overpass.private.coffee/) kullanılır; büyük kullanımdan önce haber verilmesini ister. Herkese açılmadan önce kendi veya ücretli sunucuya geçin (`places.overpass-url`). |
| [NosyAPI](https://www.nosyapi.com/) | Türkiye'de şu an nöbetçi eczaneler | Ücretli, **kapalı gelir**. Açmak için `PLACES_DUTY_SERVICE=nosyapi` ve `PLACES_DUTY_KEY`. Günde en çok 150 istek (`places.duty-daily-limit`). Resmî kaynak değildir. |

- **Ayar:** `places.service` örnek kipte `test` (uydurma yerler), kişisel günlükte ve bulutta `live`, kapatmak için `none`.

## Haberler ve hesaplar

Web'de "Haberler" sekmesi, telefonlarda Bakım sekmesinin sonundaki "Haberler ve hesaplar" kartı. Doz ekranlarından ayrıdır, tıbbi öneri değildir.
Başlıkları sunucu alır (`GET /api/v1/news`), bellekte bir saat tutar ve dışarıya kullanıcıyla ilgili hiçbir bilgi göndermez.
Ekran yavaş kaynağı en çok 4 saniye bekler; okuma arka planda sürer ve başlıkları sonraki açılışta görünür.

| Tür | Kaynak | Not |
|---|---|---|
| Haberler | [The Conversation](https://theconversation.com/topics/type-1-diabetes-6236), [Medical Xpress](https://medicalxpress.com/feeds/), [Science Daily](https://www.sciencedaily.com/newsfeeds.htm) | Sitelerin kendi akışı. Başlık değiştirilmeden, kaynak adı ve bağlantıyla gösterilir. İngilizcedir; son bir yıl gösterilir. |
| Haberler | [GDELT Project](https://www.gdeltproject.org/) | Birçok dilde haber bulur, ücretsizdir. Güvenilir değildir: seyrek istekleri de "çok sık" diye geri çevirebilir. 3 saatte bir okunur; geri çevrilirse 1 saatten başlayıp 6 saate uzayan aralarla denenir. |
| Araştırmalar | [PubMed](https://pubmed.ncbi.nlm.nih.gov/) | Ücretsiz, anahtar istemez. |
| Blog yazıları | Blogların kendi yayımladığı RSS akışı | Yalnız başlık ve bağlantı. |
| YouTube videoları | YouTube Data API | Google hesabından ücretsiz anahtar ister: `NEWS_YOUTUBE_KEY`. Anahtar yoksa yalnız kanal bağlantısı görünür. |
| Instagram, TikTok, Facebook, X | Yok | Hesabın paylaşımlarını listelemek onaylı veya ücretli erişim ister. Instagram, TikTok ve Facebook için yalnız bağlantı vardır. |

- **Ayar:** `news.service` örnek kipte `test` (uydurma başlıklar), kişisel günlükte ve bulutta `live`, kapatmak için `none`.
- **Kişiler:** `contract/creators.json`. Yalnız kendi diyabetini herkese açık anlatan kişiler; her kaydın `proof` alanı bunun kaynağıdır.
  Hesaplar 24 Aralık 2026'da denetlendi. Kişiler uygulamayı önermez. Listeden çıkmak isteyen kişinin kaydını silmek yeterlidir.
- **Kazıma yok:** Otomatik okumayı yasaklayan siteler (Breakthrough T1D, T1D Exchange) kullanılmaz.

## Gerçek telefon

Kişisel günlük için [Telefondan kişisel günlük](#telefondan-kişisel-günlük) bölümüne bakın. Aşağıdaki yalnız örnek kip içindir.

Arka uç yalnız `127.0.0.1` dinler. Telefondan denemek için sunucuyu ağa açmanız ve istemcide adresi
değiştirmeniz gerekir (Android: `-PapiUrl=...`, iOS: `API_URL`). Kimlik doğrulama olmadığı için bunu
yalnız güvendiğiniz ağda ve sentetik veriyle yapın.

## Testler

Testler GitHub'da çalışmaz; birleştirmeden önce aşağıdaki komutlarla çalıştırın. `Testler` ve `iOS` iş akışları depoda
duruyor, ama Actions sekmesinde kapalıdır ve açılsa bile yalnız elle başlar.

```bash
cd backend-spring && mvn test
```

Birleştirmeden hemen önce `main`'i dala alıp testleri birleşmiş kodda çalıştırın. Veritabanı dosyalarının numarası (`db/migration/V…`) benzersiz olmalıdır;
iki dal aynı numarayı alırsa git bunu çakışma saymaz, sunucu ise açılmaz.

```bash
cd community-spring && mvn test
mvn test -Dtest.database=jdbc:postgresql://127.0.0.1:5432/postgres   # aynı testler PostgreSQL'de
```

```bash
cd web && npm test
```

```bash
cd android && ./gradlew test
```

```bash
cd ios/BakimCore && swift test
```

Bu komut Linux'ta da çalışır (Swift 6.1, `zlib1g-dev`); ilk seferde swift-crypto indirilir. SwiftUI ekranları yalnız macOS'ta derlenir.

iOS arayüz testleri (`ios/UITests`) çalışan bir arka uç ve `python3 ios/UITests/source-stub.py` ister; Xcode'da `Cmd+U` ile ya da
GitHub Actions'ta (şu an kapalı) `iOS` işinde çalışır.

## Neler denendi

| Parça | Denenen | Denenmeyen |
|---|---|---|
| Spring | Sözleşme testleri; PostgreSQL'i paylaşan iki sunucu kopyası (`CloudTest`, Docker ister); fotoğraf servisi isteği sahte sunucuyla; kayıtların yeniden başlatmada korunması; giriş ve şifreli saklama; kişiye göre izinler ve erişimin kesilmesi; görevi aynı anda üstlenme, yinelenen istek, iptal ve kısmi doz; telefonun HTTPS kapısı; rapor hesapları ve önerilerin koşulları; öğün sonuçları ve hatırlatma zamanları; uyku raporu, randevu özeti, seyahat listesi, adımları ve saat farkı, yere göre stok; kişinin kendi besinleri; özel notların başkasına açılmaması; televizyon ekranının eşlenmesi, yetkisi ve kaldırılması; doz hesabı ve rakam verilmeyen durumlar; yapay zeka yorumunun izni, giden veri, sınırları ve hata durumları sahte servisle; belge yükleme, süre uyarıları ve sağlık verisi aktarma; sahte kaynak ve sahte Apple sunucusuyla uzaktan güncelleme; haber kaynakları sahte yanıtlarla; yakındaki yer araması ve nöbetçi listesi sahte servisle; tariflerin değerleri, sınırları ve alerjenleri | Gerçek haber kaynakları (haber siteleri, GDELT, YouTube), gerçek fotoğraf servisi ve tahminin isabeti, gerçek yapay zeka yorumu, içeriğinin doğruluğu ve ücreti, gerçek Apple bildirim hizmeti, yük, bağımsız güvenlik denetimi, gerçek Overpass ve NosyAPI yanıtı |
| Topluluk | HTTP üzerinden sunucu testleri (yaş ayrımı, süzgeç, engelleme, bildirme ve itiraz, sohbet nöbeti, hesap silme, rıza, kurtarma kodu, toplantı izinleri), SQLite ve PostgreSQL ile; Chromium'da dört kişiyle uçtan uca, gerçek LiveKit sunucusuyla sesin karşıya ulaşması; kalıcı kipte yeniden başlatma ve iki kopyada ortak oturum | Gerçek kişiler, yük, internet üzerinden toplantı, telefon tarayıcısı, Safari, Firefox, ekran okuyucu, e-Devlet yaş doğrulaması |
| Web | Birim testleri; açık, koyu ve yüksek karşıtlık renklerinde otomatik erişilebilirlik denetimi (axe); Chromium'da arka uçla uçtan uca, üç ayrı kişiyle paylaşım ve bakım devri; haberler; televizyon ekranının HTTPS kapısından eşlenmesi ve kaldırılması; uzman görüşmesi: randevu, paylaşım ve gerçek LiveKit sunucusuyla iki tarayıcı arasında görüntü ve ses; acil yardım ekranı sahte konumla; tarif seçip öğüne ekleme | Tariflerin mutfakta pişirilmesi ve karbonhidratının ölçülmesi, gerçek televizyon ve ekranın uyumaması, gerçek besin etiketi fotoğrafı, Safari, Firefox, ekran okuyucu, gerçek mikrofonla sesli komut; uzman görüşmesi gerçek kamerayla, internet üzerinden ve telefonda, gerçek konumla arama |
| Android | APK derlemesi, lint, Robolectric ekran testleri (canlı şeker, kişisel günlük, izinler, paylaşım ve bakım devri sahte kaynakla; belge formu ve paylaşılan belge); arka planda yenileme, bildirim, düşük şeker uyarıları ve bileşen sahte kaynakla; bakım hatırlatmaları; haberler ve hesaplar; tarifler; internetsiz kart ve uyarı denemesi; gece ekranı; Loop durum kartı (sahte kayıtlarla); uzman görüşmesi ekranları sahte kaynakla; günlük istemcisi gerçek sunucuyla (telefonsuz); acil yardım ekranı sahte konumla | Emülatör ve gerçek cihaz, kamera ve galeri, gerçek besin etiketi, gerçek Health Connect verisi, PDF görüntüleme, uyuyan telefonda yenileme, uyarı, profilin saatinde değişmesi ve hatırlatma, uyarı sesinin sessizde duyulması, gece ekranında parlaklık ve uyumama, Android 17 yerel ağ izni, Android Keystore, gerçek Dexcom, FreeStyle Libre, Eversense, Medtrum, twiist, Tandem ve Nightscout hesabı, Loop ve AndroidAPS'in yazdığı gerçek durum kayıtları, TalkBack, gerçek mikrofonla sesli komut, kamerayla gerçek görüntülü görüşme, gerçek konum, izin penceresi ve arama |
| iOS | `BakimCore` testleri (karbonhidrat tahmini hesabı ve besin etiketi kuralları dahil); GitHub Actions üzerinde iPhone simülatöründe 36 arayüz testi (dil seçimi; düşük şeker bildirimi; sesli komut ve erişilebilirlik ayarları; haberler ve hesaplar; bakım devri, kişi davet etme ve kısıtlı kişinin ekranı; gerçek arka uca HTTPS ile bağlanıp kişisel günlüğe kayıt ekleme, düzeltme, silme, verileri günlüğe aktarma, doz hesabı ve yanlış güvenlik kodu; rapor ve öğün sonuçları; hatırlatmaların kurulması ve kalkması; internetsiz kartın girişsiz açılması, uyarı denemesinin başlatılması, seyahat, not, uyku ve randevu özeti; bakım bölümü, belge ve ölçü formları, egzersiz öncesi kontrol; gün değiştirme, filtreler, kayıt grupları, kayıt açma, bekleyen bolus, olası kopya onayı, sahte Dexcom, LibreLinkUp ve Nightscout sunucusuyla canlı şeker, insülin ve eski ölçüm; listeden ve örnek fotoğraftan karbonhidrat tahmini, etiketten besin ekleme); arka planda okurken kilit ekranındaki canlı etkinliğin uygulama açılmadan güncellenmesi; bütün göstergelerin çizimi; iPhone ve iPad görüntüleri | Gerçek Dexcom, FreeStyle Libre, Eversense, Medtrum, twiist, Tandem ve Nightscout hesabı, Loop ve AndroidAPS'in yazdığı gerçek insülin kayıtları, arka planda güncellemenin gerçek telefonda sürmesi, bileşenlerin yenilenme sıklığı, 8 saat sonrası, kamera, belge tarayıcı ve gerçek etiketin okunması, gerçek Apple Sağlık verisi, paylaşılan belge, ücretsiz hesapla HealthKit imzası, sunucudan gelen gerçek bildirim, hatırlatmanın zamanında görünmesi, Apple Watch uygulaması ve bileşeni, gerçek cihaz, yerel ağ izni, VoiceOver, gerçek mikrofonla sesli komut, grafiğe dokunma |
