# Tasarım

Ekran çizimleri: <https://claude.ai/artifact/4ZbGTTGXiWUeFR5oKzGE1t>. Renk, yazı boyutu, boşluk ve köşe değerleri
[`tokens.json`](tokens.json) dosyasındadır; web, iOS ve Android aynı adları kullanır. Boyutlar CSS px = pt = dp/sp'dir.

## Üç tasarım

Uygulamada kişi üç tasarımdan birini seçer: **Ufuk** (varsayılan; gün bir manzara), **Kadran** (24 saatlik kadran) ve **Damla** (renkli
bloklar ve karakter). Renkleri, köşeleri ve yazı tipleri [`designs.json`](designs.json), yazı tipi dosyaları [`fonts`](fonts)
klasöründedir (SIL Open Font License; yalnız Latin harfleri bırakıldı). `designs.json` şimdilik iPhone'da kullanılır; web ve Android
geçene kadar `tokens.json` renklerini kullanır.

- Tasarım yalnız görünümü ve yerleşimi değiştirir. Hesap, uyarı, metnin anlamı ve adımlar ortak koddadır; hiçbir tasarımda eksilmez.
- Düşük, eski ve olmayan değer, doz ekranı ve kopya doz onayı üçünde de aynı bilgiyi taşır; arayüz testleri üç tasarımda da çalışır.
- Eğrinin aralık dışındaki renginin yanında sınır çizgisi, halka, kalınlık veya işaret biçimi de değişir.
- Yeni ekran, renkleri `Palette`, köşeleri `Corner`, yazıyı `.type(…)` ile alır; sabit renk, köşe veya sistem yazı tipi kullanmaz.

## Kurallar

- **Yazı tipi:** Web'de Figtree, Android'de sistemin yazı tipi, iOS'ta seçilen tasarımın yazı tipi. Rakamlar eşit genişlikte (tabular). Yazı boyutları
  kullanıcının ayarıyla büyür; büyük yazıda satırlar alta kayar, kesilmez.
- **Tema:** Açık ve koyu, telefonun ayarını izler.
- **Yüksek karşıtlık:** `tokens.json` içindeki `highContrast` renkleri; ayardan ya da cihazın kendi ayarından açılır. Panellere çerçeve eklenir.
- **Büyük düğmeler:** Dokunma alanları büyür; büyük yazıda düğmeler alt alta dizilir, kesilmez.
- **Gezinme:** Altta Canlı, "+" (Kayıt ekle), Günlük, Rapor. "+" yalnız kayıt eklenebilen uygulamada görünür.
- **Canlı değer:** Yaş ve ölçüm saati her zaman yanındadır. 15 dakikadan eskiyse büyük değerin yerinde "Güncel değil" yazar,
  son değer altında küçük ve saatiyle durur, yön oku kalkar ve uyarı çıkar; üç tasarımda, gece ekranında, kilit ekranında ve
  bileşende aynıdır. "Şimdi ne yapmalı?" ekranı da böyle yazar; orada sınır sunucunun doz kuralındaki 10 dakikadır. Değer yaşının yanındaki üç nokta 5'er dakikayı gösterir ve süre geçtikçe boşalır; anlamı metinde de yazar.
- **Grafik:** Her ölçüm bir nokta, ardışıklar birleşik. 11 dakikadan uzun boşluk birleştirilmez. Yana kayar, en yeni ölçümde açılır.
  Değer ekseni üst bölümdeki eğrilerde ve bileşende de sabittir: 0, 100, 200, 300, 400 mg/dL.
- **Aralık ve renkler:** Kişi hedef aralığını belirlediyse o, belirlemediyse 70–180 mg/dL genel aralığı kullanılır; hangisi olduğu
  her grafiğin yanında yazar. Aralığın üstü sarı (`chartHigh`), altı kırmızı (`chartLow`), 70 mg/dL altı kişinin alt sınırı ne olursa olsun
  daha vurgulu kırmızıdır (`chartUrgent`, daha büyük işaret ve kalın çizgi). Kural her uygulamada tek yerdedir: iPhone ve Android'de `GlucoseLimits`, web'de `limits.ts`. Sarı, açık zeminde
  koyu kenarla (`chartHighEdge`) çizilir. Açıklama satırı ve ekran okuyucu düzeyi metinle söyler; renk bir tedavi önerisi değildir.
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
