# TestFlight ile dağıtım

TestFlight, uygulamayı App Store'a koymadan davetle iPhone'a kurdurur. Ücretsiz Apple hesabıyla olmaz: **Apple Developer Program, yılda 99 dolar** (Türkiye fiyatı ödeme sayfasında görünür).

Kişisel sürüm (`project.yml`) ile TestFlight sürümü (`project-testflight.yml`) arka planda farklı çalışır. TestFlight sürümünde kilit ekranını günlüğün sunucusu Apple
bildirimiyle yeniler; sunucu tarafı [deploy/google/ucretsiz](../deploy/google/ucretsiz/README.md#iphonea-bildirim).

1. [Üyeliği](https://developer.apple.com/programs/enroll/) alın.
2. developer.apple.com > Certificates, Identifiers & Profiles > Keys: APNs açık bir anahtar oluşturup `.p8` dosyasını indirin. **Bir kez iner**; şifre yöneticinizde saklayın, depoya koymayın.
3. Identifiers altında `org.bakimgunlugu.app` için Push Notifications (Broadcast açık) ve HealthKit'i açın. Kilit ekranı kanalları için Broadcast gerekir.
4. App Store Connect'te "Bakım Günlüğü" uygulamasını `org.bakimgunlugu.app` kimliğiyle oluşturun.
5. Mac'te `APPLE_TAKIM=TAKIMKODU sh ios/testflight.sh`. Derler ve yükler.
6. Sunucuda `ayarlar` içindeki `APPLE_` satırlarını doldurup `gunluk.sh`'ı çalıştırın.
7. TestFlight sekmesinde kişileri davet edin.
   - **İç test:** hesabınıza eklediğiniz en çok 100 kişi; inceleme beklenmez. 4-5 kişi için en kısa yol.
   - **Dış test:** e-posta veya bağlantıyla en çok 10.000 kişi; ilk sürümü Apple inceler, uygulama açıklaması ve iletişim adresi ister.

TestFlight sürümleri 90 gün çalışır; öncesinde yenisini yükleyin.

**Dış testte ve App Store'da takılabilecekler:** sensör hesaplarına üreticinin onaylamadığı yolla bağlanma, doz hesabı ve sağlık verisi. İç test bunların incelenmesini gerektirmez, ama kullanıcı aile
dışındansa hukuki sorular yine geçerlidir.

`project-testflight.yml` Mac'te simülatör için imzasız derlendi ve ayarları doğrulandı. Gerçek üyelik, imza, arşiv, yükleme ve bildirim denenmedi.
