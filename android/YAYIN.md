# Android'i mağaza dışı dağıtma

```bash
cd android && ./gradlew :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
```

**İmza anahtarı** depoda yoktur. `~/.bakim-gunlugu/android-imza.properties` ve yanındaki `bakim-gunlugu.jks` okunur; başka yer için `-Pimza=/yol/android-imza.properties`.
İki dosyayı şifre yöneticisinde de saklayın. Kaybolursa telefonlardaki uygulama bir daha güncellenemez, silinip yeniden kurulur. Başkasının eline geçerse sizin adınıza güncelleme imzalayabilir.

**Her dağıtımda** `app/build.gradle.kts` içindeki `versionCode` bir artırılır. Aynı anahtarla imzalı yeni APK eskisinin üstüne kurulur; giriş ve ayarlar kalır.
Android Studio'dan yüklenen deneme sürümünün imzası farklıdır: önce o kaldırılır. Kayıtlar sunucuda olduğu için kaybolmaz, yeniden giriş gerekir.

**Kurulum:** APK telefona gönderilir, açılınca Android "bu kaynaktan yükleme" izni ister. Uygulamada Günlük > Kişisel günlüğe bağlan: sunucunun adresi yazılır, güvenlik kodu boş bırakılır.
Yayın sürümü yalnız HTTPS ile bağlanır.

**2027'de değişecek:** Google, mağaza dışı uygulamalar için de geliştirici doğrulaması getiriyor; dört ülkede başladı, 2027'de yayılacağı duyuruldu, Türkiye için tarih yok. Ücretsiz "sınırlı dağıtım" hesabı
kimlik belgesi istemeden en çok 50 cihaza izin veriyor ([Google](https://developer.android.com/developer-verification/guides/faq)). Aynı imza anahtarı kaydedilir; bu yüzden de kaybolmamalıdır.
