# Bakım Günlüğü

Tip 1 diyabet için günlük ekranı. **Yalnız sentetik veri**; kimlik doğrulama yoktur, cihaza komut
göndermez, doz veya oran önermez. Gerçek sağlık verisiyle kullanmayın.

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

## Gerçek telefon

Arka uç yalnız `127.0.0.1` dinler. Telefondan denemek için sunucuyu ağa açmanız ve istemcide adresi
değiştirmeniz gerekir (Android: `-PapiUrl=...`, iOS: `API_URL`). Kimlik doğrulama olmadığı için bunu
yalnız güvendiğiniz ağda ve sentetik veriyle yapın.

## Testler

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

iOS arayüz testleri (`ios/UITests`) çalışan bir arka uç ister; Xcode'da `Cmd+U` ile ya da
GitHub Actions'taki `iOS` işinde çalışır.

## Neler denendi

| Parça | Denenen | Denenmeyen |
|---|---|---|
| Spring | Sözleşme testleri | Yük, güvenlik |
| Web | Birim testleri; Chromium'da arka uçla uçtan uca | Safari, Firefox, ekran okuyucu |
| Android | APK derlemesi, lint, Robolectric ekran testleri | Emülatör ve gerçek cihaz, TalkBack |
| iOS | `BakimCore` testleri; GitHub Actions üzerinde iPhone simülatöründe 5 arayüz testi (gün değiştirme, filtreler, kayıt açma, bekleyen bolus, ayrı doz onayı); iPhone ve iPad görüntüleri | Gerçek cihaz, VoiceOver, grafiğe dokunma |
