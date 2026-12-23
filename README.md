# Bakım Günlüğü

Tip 1 diyabet için günlük ekranı ve iOS'ta canlı şeker değeri. Cihaza komut göndermez, alarm vermez,
doz veya oran önermez. Günlük ve arka uç **yalnız sentetik veri** içindir; kimlik doğrulama yoktur,
gerçek sağlık verisi yüklemeyin.

| Klasör | İçerik |
|---|---|
| `contract/` | API sözleşmesi, örnek veri, arka ucun ve istemcilerin sınandığı beklenen çıktılar |
| `backend-spring/` | Spring Boot 4, Java 21 |
| `web/` | React, TypeScript, Vite |
| `android/` | Kotlin, Jetpack Compose (`core`: Android'siz mantık, `app`: ekran) |
| `ios/` | SwiftUI (`BakimCore`: arayüzsüz mantık, `App`: ekran) |

Tekilleştirme ve teslim toplamı kuralları yalnız arka uçtadır; istemciler sonucu gösterir.

## Arka uç

```bash
cd backend-spring && mvn spring-boot:run
```

Pompa bolusuyla aynı 2 dakika içinde başka kaynaktan gelen doz "olası kopya" sayılır ve toplama girmez.
Kullanıcı kaydı açıp ayrı doz olarak onaylarsa sayılır; onay geri alınabilir. Onaylar sunucuda
`data/separate-doses.json` dosyasında durur (`separate-doses.file` ile değişir), yeniden başlatınca kaybolmaz.
Örnek veride 22 Aralık 19:06 kaydıyla denenebilir.

Web'den elle girilen öğün, parmak ucu şekeri ve hızlı etkili doz (bolus) SQLite veritabanında,
`data/gunluk.db` dosyasında durur (`diary.database` ile değişir). Yedeklemek için sunucu kapalıyken dosyayı kopyalayın.
Dosya şifrelenmez ve giriş yoktur: bu bilgisayarı kullanan herkes kayıtları okuyup değiştirebilir. Sunucu örnek
verinin sabit saatini kullanır; bu saatten (23 Aralık 2026 14:00) sonrasına kayıt eklenemez.

## Web

```bash
cd web && npm install && npm run dev
```

## Android

Android Studio ile `android/` klasörünü açın (compileSdk 37.1). Emülatör arka uca `10.0.2.2:8080` üzerinden ulaşır.

## iOS

macOS, Xcode ve [XcodeGen](https://github.com/yonaskolb/XcodeGen) gerekir.

```bash
cd ios && xcodegen generate && open BakimGunlugu.xcodeproj
```

Simülatör `localhost:8080` adresini kullanır.

### Canlı şeker

"Canlı" sekmesinde kullanıcı verinin geleceği kaynağı seçer. Telefon kaynağa doğrudan bağlanır; giriş
bilgisi ve ölçümler bizim arka uca gitmez. Giriş bilgisi ve son ölçüm yalnız iOS anahtar zincirinde durur.

Uygulama açıkken yeni ölçüm yaklaşık 5 dakikada bir gelir. Kilit ekranı bileşeni kendisi yenilenir, ama
sıklığına iOS karar verir ve değer gecikebilir; bu yüzden ölçüm saatini yazar, 15 dakikadan eski değeri
"Güncel değil" olarak gösterir.

| Kaynak | Bağlantı |
|---|---|
| Dexcom (G7 dahil) | Dexcom Share. Resmi ve belgelenmiş bir API değildir, haber verilmeden kapanabilir |
| FreeStyle Libre | LibreLinkUp (takip uygulaması) hesabı. Şifre saklanmaz, yalnız oturum anahtarı saklanır. Son 12 saat görünür. Resmi ve belgelenmiş bir API değildir, haber verilmeden kapanabilir |
| Nightscout | Kullanıcının kendi sitesi, belgelenmiş API |

Yeni kaynak eklemek için `BakimCore/Sources/BakimCore/GlucoseSource.swift` dosyasına bakın.

## Gerçek telefon

Arka uç yalnız `127.0.0.1` dinler. Telefondan denemek için sunucuyu ağa açmanız ve istemcide adresi
değiştirmeniz gerekir (Android: `-PapiUrl=...`, iOS: `API_URL`). Kimlik doğrulama olmadığı için bunu
yalnız güvendiğiniz ağda ve sentetik veriyle yapın.

## Testler

Spring, web ve Android testleri her pull request'te ve `main`'e her gönderimde GitHub Actions'taki `Testler` işinde
kendiliğinden çalışır. Elle çalıştırmak için:

```bash
cd backend-spring && mvn test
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

iOS arayüz testleri (`ios/UITests`) çalışan bir arka uç ve `python3 ios/UITests/source-stub.py` ister; Xcode'da `Cmd+U` ile ya da
GitHub Actions'taki `iOS` işinde çalışır.

## Neler denendi

| Parça | Denenen | Denenmeyen |
|---|---|---|
| Spring | Sözleşme testleri; kayıtların yeniden başlatmada korunması | Yük, güvenlik |
| Web | Birim testleri; Chromium'da arka uçla uçtan uca | Safari, Firefox, ekran okuyucu |
| Android | APK derlemesi, lint, Robolectric ekran testleri | Emülatör ve gerçek cihaz, TalkBack |
| iOS | `BakimCore` testleri; GitHub Actions üzerinde iPhone simülatöründe 6 arayüz testi (gün değiştirme, filtreler, kayıt açma, bekleyen bolus, sahte Dexcom ve LibreLinkUp sunucusuyla canlı şeker); kilit ekranı görünümlerinin çizimi; iPhone ve iPad görüntüleri | Gerçek Dexcom, FreeStyle Libre ve Nightscout hesabı, kilit ekranında çalışma ve yenilenme sıklığı, gerçek cihaz, VoiceOver, grafiğe dokunma |
