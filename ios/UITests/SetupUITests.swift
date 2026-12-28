import XCTest

/// Uygulamayı ilk kez açan, hiçbir şeyi bağlı olmayan kişi. Sahte Dexcom sunucusu (source-stub.py) localhost:8090'da çalışıyor olmalı.
@MainActor
final class SetupUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = .turkish().guideSeen(false)
        // Önceki testlerin seçimleri sonucu değiştirmesin.
        app.launchArguments += ["-doz-cihazi", "", "-low-alerts", "NO"]
        app.launchEnvironment["NO_SAMPLE"] = "1"
        app.launchEnvironment["DEXCOM_URL"] = "http://localhost:8090"
        app.launch()
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func waitFor(_ text: String, file: StaticString = #filePath, line: UInt = #line) {
        if element(containing: text).waitForExistence(timeout: 30) { return }
        screenshot("gorunmedi")
        XCTFail("Görünmedi: \(text)", file: file, line: line)
    }

    private func tap(_ label: String, file: StaticString = #filePath, line: UInt = #line) {
        let button = app.buttons[label].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 15), "Düğme yok: \(label)", file: file, line: line)
        for _ in 0..<10 where !button.isHittable { app.swipeUp(velocity: .slow) }
        button.tap()
    }

    private func screenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    /// Her adım geçilir; sonra her sekme ne gerektiğini söyler ve oradan bağlanma formu açılır.
    func testRehberGecilirVeBosEkranlarYolGosterir() {
        waitFor("Bakım Günlüğü'ne hoş geldiniz")
        screenshot("rehber-1-karsilama")
        tap("Kuruluma başla")
        waitFor("Adım 1 / 5")
        screenshot("rehber-2-tasarim")
        tap("Devam")
        waitFor("Adım 2 / 5")
        screenshot("rehber-2-sensor")
        tap("Bu adımı geç")
        waitFor("Dozlarınızın kayda nasıl geçeceğini seçin")
        screenshot("rehber-3-pompa")
        tap("Cihaz")
        tap("Omnipod 5")
        waitFor("Omnipod 5'te en az 30 dakika geç")
        screenshot("rehber-3-omnipod")
        tap("Glooko ile bağlan")
        XCTAssertTrue(app.textFields["Glooko e-postası"].waitForExistence(timeout: 15), "Pompa formu açılmadı")
        tap("Vazgeç")
        // Kalem seçimi adım değişince kaybolmaz ve eksik görünmez.
        tap("Cihaz")
        tap("İnsülin kalemi")
        waitFor("Elle giriş. Dozlarınızı günlükte")
        screenshot("rehber-3-kalem")
        tap("Geri")
        waitFor("Adım 2 / 5")
        tap("Bu adımı geç")
        tap("Devam")
        waitFor("Kilit ekranı ve bildirimler")
        screenshot("rehber-4-telefon")
        tap("Devam")
        waitFor("Günlüğünüzü bağlayın")
        screenshot("rehber-5-gunluk")
        // Form rehberin üstünde açılır ve kapanınca rehbere dönülür.
        tap("Kişisel günlüğe bağlan")
        XCTAssertTrue(app.textFields["Davet bağlantısı"].waitForExistence(timeout: 15), "Bağlanma ekranı açılmadı")
        waitFor("yeni aile daveti isteyin")
        screenshot("gunluk-elinizde-ne-var")
        tap("Adresi kendim yazacağım")
        XCTAssertTrue(app.textFields["Adres"].waitForExistence(timeout: 15), "Bağlanma formu açılmadı")
        app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Adresi ve kodu nereden bulurum?")).firstMatch.tap()
        waitFor("adresi ve güvenlik kodunu ekrana yazar")
        screenshot("gunluk-baglanma-formu")
        tap("Vazgeç")
        tap("Günlüksüz devam et")
        waitFor("Şimdilik bu kadar")
        XCTAssertTrue(element(containing: "Elle giriş. Dozlarınızı günlükte").exists, "Kalem seçimi özette yok")
        XCTAssertTrue(element(containing: "Kapalı. Şeker düşünce bildirim gelmez.").exists, "Özet uyarının kapalı olduğunu yazmıyor")
        screenshot("rehber-6-ozet")
        tap("Uygulamayı aç")

        waitFor("Sensör bağlı değil")
        screenshot("canli-bos")
        for tab in ["Günlük", "Rapor", "Bakım"] {
            tap(tab)
            waitFor("Günlük bağlı değil")
            screenshot("bos-\(tab)")
        }
        XCTAssertFalse(element(containing: "Veri alınamadı").exists)
        tap("Canlı şekere git")
        waitFor("Sensör bağlı değil")

        tap("Ayarlar")
        waitFor("Kurulum rehberi")
        // Ayarlar'ın arkasındaki Canlı ekranında da aynı adlı düğme vardır; dokunulabilir olan seçilir.
        let devices = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Cihazlarım")).allElementsBoundByIndex.first { $0.isHittable }
        XCTAssertNotNil(devices, "Ayarlar'da Cihazlarım yok")
        devices?.tap()
        waitFor("Pompa, Loop veya kalem")
        screenshot("cihazlarim")
        tap("Nasıl bağlanır?")
        waitFor("Uygulama pompaya komut göndermez")
        tap("Kişisel günlüğe bağlan")
        XCTAssertTrue(app.textFields["Davet bağlantısı"].waitForExistence(timeout: 15), "Cihazlarım'dan bağlanma formu açılmadı")
    }

    /// Sensör rehberin içinden bağlanır; canlı değer hemen görünür ve günlüğün eksik olduğu yazar.
    func testRehberdenSensorBaglanir() {
        tap("Kuruluma başla")
        tap("Devam")
        tap("Sensörü bağla")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Dexcom")).firstMatch.tap()
        let user = app.textFields["E-posta veya kullanıcı adı"]
        XCTAssertTrue(user.waitForExistence(timeout: 15))
        user.tap()
        user.typeText("test")
        let secret = app.secureTextFields["Dexcom şifresi"]
        secret.tap()
        secret.typeText("dogru")
        tap("Bağlan")
        waitFor("Sensör: Dexcom")
        waitFor("Çalışıyor. Son ölçüm")
        screenshot("rehber-sensor-bagli")
        // Girişten sonra iOS "Şifreyi Kaydet" penceresini rehberin üstünde açabilir; ilk dokunuş yalnız onu kapatır.
        for next in ["Dozlarınızın kayda nasıl geçeceğini seçin", "Kilit ekranı ve bildirimler", "Günlüğünüzü bağlayın"] {
            tap("Devam")
            if !element(containing: next).waitForExistence(timeout: 8) { tap("Devam") }
            waitFor(next)
        }
        // Günlük geçilmeden kapatılırsa eksik diye yazar.
        app.terminate()
        // Rehber görülmüş, günlük bilerek geçilmemiş.
        app.launchArguments = ["-AppleLanguages", "(tr)", "-rehber-goruldu", "YES", "-gunluk-istenmiyor", "NO"]
        app.launch()
        waitFor("Kurulumda eksik var")
        screenshot("canli-eksik")

        // Bağlantı kalırsa sonraki testler düşer.
        let source = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Kaynağı değiştir")).firstMatch
        for _ in 0..<15 where !source.isHittable { app.swipeUp(velocity: .slow) }
        source.tap()
        XCTAssertTrue(app.buttons["Bağlantıyı kes"].waitForExistence(timeout: 15))
        app.swipeUp()
        tap("Bağlantıyı kes")
        tap("Kes ve girişi sil")
        waitFor("Sensör bağlı değil")
    }
}
