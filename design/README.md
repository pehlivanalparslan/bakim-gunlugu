# Tasarım

Ekran çizimleri: <https://claude.ai/artifact/4ZbGTTGXiWUeFR5oKzGE1t>. Renk, yazı boyutu, boşluk ve köşe değerleri
[`tokens.json`](tokens.json) dosyasındadır; web, iOS ve Android aynı adları kullanır. Boyutlar CSS px = pt = dp/sp'dir.

## Kurallar

- **Yazı tipi:** Web'de Figtree. iOS ve Android'de sistemin yazı tipi. Rakamlar eşit genişlikte (tabular). Yazı boyutları
  kullanıcının ayarıyla büyür; büyük yazıda satırlar alta kayar, kesilmez.
- **Tema:** Açık ve koyu, telefonun ayarını izler.
- **Yüksek karşıtlık:** `tokens.json` içindeki `highContrast` renkleri; ayardan ya da cihazın kendi ayarından açılır. Panellere çerçeve eklenir.
- **Büyük düğmeler:** Dokunma alanları büyür; büyük yazıda düğmeler alt alta dizilir, kesilmez.
- **Gezinme:** Altta Canlı, "+" (Kayıt ekle), Günlük, Rapor. "+" yalnız kayıt eklenebilen uygulamada görünür.
- **Canlı değer:** Yaş ve ölçüm saati her zaman yanındadır. 15 dakikadan eskiyse değer küçülür, `textMuted` olur, yön oku kalkar
  ve uyarı kutusu çıkar. Değer yaşının yanındaki üç nokta 5'er dakikayı gösterir ve süre geçtikçe boşalır; anlamı metinde de yazar.
- **Grafik:** Her ölçüm bir nokta, ardışıklar birleşik. 11 dakikadan uzun boşluk birleştirilmez. Yana kayar, en yeni ölçümde açılır.
  Değer 50–250 dışına çıkarsa eksen genişler.
- **70–180 bandı:** Genel aralıktır, kişisel hedef değildir; grafiğin altında "70–180 mg/dL genel aralıktır, kişisel hedef değildir."
  yazar. Canlı ve Günlük ekranlarında aralık dışı değer renklendirilmez ve yorumlanmaz.
- **Rapor:** Kullanıcının kendi hedef aralığını kullanır. Aralıklar `rangeVeryLow`, `rangeLow`, `glucose`, `rangeHigh` ve
  `rangeVeryHigh` ile renklenir; ad, sınır ve yüzde her zaman yanında yazar. Ölçülen süre yüzdesi başlığın altındadır; %70'in altındaysa uyarı
  kutusu çıkar. Öneri önce ölçüleni, sonra yapılacak işi yazar; düşükler ilk sıradadır.
- **Öğün ve doz şeridi:** Günlük grafiğinin altında, aynı saat ekseninde. Dolu işaret bilinen veya sayılan miktar, boş işaret ve
  "?" bilinmeyen ya da toplama katılmayan miktardır. Öneri ve iptal şeritte gösterilmez. Mikrobolus küçük noktadır.
- **Birim:** "ünite" ve "mg/dL" tam yazılır, "Ü" veya "U" diye kısaltılmaz.
- **Renk tek başına anlam taşımaz:** her durum metinle de yazılır.
- **Uyarı metinleri kaldırılmaz:** "Alarm vermez…", örnek veri uyarısı ve doz sonucunun altındaki geçerlilik saati ile "Karar sizin; hiçbir cihaza gönderilmez".
- **Doz hesabı:** Rakam hesabın adımlarıyla birlikte gösterilir, girdi değişince veya ölçüm eskiyince kalkar. Rakam verilmiyorsa nedeni yazılır.
- **Kaynaklar eşittir:** Dexcom, FreeStyle Libre ve Nightscout aynı biçimde listelenir; marka logosu kullanılmaz.
- **Bağlantı ekranı:** Kart içinde satırlar; etiket solda, alan sağda, büyük yazıda alt alta. Ana düğme altta sabittir. Saklanan şifre ekrana getirilmez.
