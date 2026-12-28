import XCTest

/// Örnek arka uç çalışıyor olmalı. Kayıt değiştirmez; diğer testlerin örnek verisi aynı kalır.
@MainActor
final class CareUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = .turkish()
        app.launch()
        let tab = app.buttons["Bakım"]
        XCTAssertTrue(tab.waitForExistence(timeout: 15))
        tab.tap()
        let loaded = element(containing: "Yapılacaklar")
        let retry = app.buttons["Yeniden dene"]
        // Soğuk simülatörde ilk istek 10 saniyelik süreyi aşabilir; kişinin yapacağı gibi bir kez yeniden denenir.
        for _ in 0..<60 where !loaded.exists && !retry.exists { _ = loaded.waitForExistence(timeout: 2) }
        if retry.exists { retry.tap() }
        XCTAssertTrue(loaded.waitForExistence(timeout: 60), app.debugDescription.replacingOccurrences(of: "\n", with: " | "))
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func waitFor(_ text: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(element(containing: text).waitForExistence(timeout: 20), "Görünmedi: \(text)", file: file, line: line)
    }

    private func tap(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(element.waitForExistence(timeout: 15), file: file, line: line)
        for _ in 0..<20 where !element.isHittable { app.swipeUp(velocity: .slow) }
        element.tap()
    }

    private func screenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    func testBakimBolumuVeDegisimFormu() {
        waitFor("İnfüzyon seti değişim zamanı geçti")
        waitFor("En uzun süredir dinlenen: Kol sağ")
        waitFor("Örnek veriler için bildirim kurulmaz")
        XCTAssertFalse(app.buttons["Hatırlatmaları aç"].exists)
        screenshot("bakim")
        tap(app.buttons["Değişim kaydet"])
        waitFor("Kaç gün kullanılacak?")
        screenshot("bakim-degisim")
        app.buttons["Vazgeç"].tap()
        waitFor("Yapılacaklar")
    }

    /// Günlük sekmesindeki "+" bakım ve sağlık formlarını da açar.
    func testEklemeMenusu() {
        app.buttons["Günlük"].tap()
        waitFor("Günün özeti")
        app.buttons["Kayıt ekle"].tap()
        waitFor("Ne eklenecek?")
        screenshot("ekle-menusu")
        app.buttons["Düşük şeker belirtisi"].tap()
        waitFor("önce düşüğü düzeltin")
        tap(app.buttons["5 dakika geri"])
        XCTAssertTrue(app.buttons["5 dakika ileri"].isEnabled)
        screenshot("bakim-dusuk")
        app.buttons["Vazgeç"].tap()
        waitFor("Yapılacaklar")
        app.buttons["Kayıt ekle"].tap()
        tap(app.buttons["Tansiyon"])
        waitFor("Büyük tansiyon")
        app.buttons["Vazgeç"].tap()
        waitFor("Yapılacaklar")
        app.buttons["Kayıt ekle"].tap()
        tap(app.buttons["Öğün"])
        waitFor("Sık yenenler")
        app.swipeUp(velocity: .slow)
        screenshot("sik-yenenler")
        // Vazgeçince menünün açıldığı sekmede kalınır.
        app.buttons["Vazgeç"].tap()
        waitFor("Yapılacaklar")
    }

    func testBelgeVeSaglikVerileri() {
        tap(app.buttons["Belge ekle"])
        waitFor("PDF veya dosya seç")
        waitFor("Gerçek belge veya sağlık verisi eklemeyin")
        screenshot("bakim-belge")
        app.buttons["Vazgeç"].tap()
        tap(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Kilo'")).firstMatch)
        waitFor("28,1 kg")
        app.buttons["Kapat"].tap()
        waitFor("Rapordaki aralığın altında")
        screenshot("bakim-saglik")
        tap(app.buttons["Değer ekle"])
        waitFor("Değer (kg)")
        app.buttons["Kaydet"].tap()
        waitFor("Sayıları rakamla yazın")
        app.buttons["Vazgeç"].tap()
    }

    func testHaberlerVeHesaplar() {
        tap(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Haberler ve hesaplar'")).firstMatch)
        waitFor("tıbbi öneri değildir")
        waitFor("başlıklar uydurmadır")
        waitFor("Örnek Gazete")
        screenshot("haberler")
        app.buttons["Hesaplar"].tap()
        waitFor("uygulamayı önermezler")
        XCTAssertTrue(element(containing: "Esra Avcı (Diyabetimben), Blog").waitForExistence(timeout: 20))
        screenshot("hesaplar")
        app.buttons["Kapat"].tap()
        waitFor("Haberler ve hesaplar")
    }

    /// Tarif, yiyecek listesiyle aynı onaydan geçer; öğün kaydedilmez.
    func testTarifler() {
        func start(_ text: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", text)).firstMatch }
        tap(start("Tarifler"))
        waitFor("Sıradaki öğün için")
        screenshot("tarifler")
        tap(app.buttons["Kahvaltı, Tümünü gör (7)"])
        tap(start("Lorlu menemen"))
        waitFor("karbonhidrat, 1 porsiyonda")
        screenshot("tarif")
        tap(app.buttons["Porsiyonu artır"])
        waitFor("3 porsiyon")
        app.swipeUp()
        screenshot("tarif-malzemeler")
        for _ in 0..<10 where !app.buttons["Besin değerleri"].isHittable { app.swipeDown(velocity: .slow) }
        app.buttons["Besin değerleri"].tap()
        waitFor("Karbonhidrat (lif hariç)")
        screenshot("tarif-besin")
        app.buttons["Tariflere dön"].tap()
        XCTAssertTrue(app.buttons["Kahvaltı, Daha az göster"].waitForExistence(timeout: 10))
        tap(start("Lorlu menemen"))
        app.buttons["Öğüne ekle"].tap()
        waitFor("Miktar: porsiyon")
        screenshot("tarif-miktar")
        app.buttons["Artır"].tap()
        app.buttons["Öğüne ekle"].tap()
        waitFor("Lorlu menemen")
        XCTAssertTrue(app.buttons["Tahmini forma yaz"].waitForExistence(timeout: 10))
        screenshot("tarif-ogunde")
        // Öğünün içinden de seçilir.
        tap(app.buttons["Tariflerden seç"])
        tap(start("Kinoalı nohut salatası"))
        app.buttons["Öğüne ekle"].tap()
        waitFor("Miktar: porsiyon")
        app.buttons["Öğüne ekle"].tap()
        waitFor("Kinoalı nohut salatası")
        app.buttons["Tahmini forma yaz"].tap()
        waitFor("Tahmin yazıldı")
        XCTAssertEqual(app.textFields["Ne yendi?"].value as? String, "Lorlu menemen, Kinoalı nohut salatası")
        app.buttons["Vazgeç"].tap()
        waitFor("Yapılacaklar")
    }

    func testSeyahatNotVeKart() {
        let bag = app.buttons.matching(NSPredicate(format: "label CONTAINS 'İnfüzyon seti: 4 adet (çantada 1)'")).firstMatch
        XCTAssertTrue(bag.waitForExistence(timeout: 20))
        // Örnek seyahat işaretlenemez.
        XCTAssertFalse(bag.isEnabled)
        for _ in 0..<20 where !bag.isHittable { app.swipeUp(velocity: .slow) }
        screenshot("bakim-seyahat")
        tap(app.buttons["Not ekle"])
        waitFor("Seçmezseniz not özete girmez")
        app.buttons["Kaydet"].tap()
        waitFor("Bir şey yazın.")
        screenshot("bakim-not")
        app.buttons["Vazgeç"].tap()
        waitFor("Plan: Geçerli")
        waitFor("Örnek Öğretmen (Eğitimli destek kişisi)")
        XCTAssertFalse(app.buttons["İnternetsiz de açılsın"].exists)
    }

    /// Bildirim, uygulama arkadayken gelir; sonucu yalnız kişinin yanıtı belirler.
    func testUyariDenemesi() {
        waitFor("Henüz denenmedi")
        tap(app.buttons["Denemeyi başlat"])
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = system.alerts.buttons.matching(NSPredicate(format: "label IN %@", ["Allow", "İzin Ver"])).firstMatch
        if allow.waitForExistence(timeout: 30) { allow.tap() }
        waitFor("Telefonu şimdi kilitleyin")
        XCUIDevice.shared.press(.home)
        XCTAssertTrue(system.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Deneme bildirimi'")).firstMatch
            .waitForExistence(timeout: 60), "Bildirim gelmedi")
        // Bildirimin süresi dolsun; ona dokunmadan uygulamaya dönülür.
        Thread.sleep(forTimeInterval: 8)
        app.activate()
        waitFor("Nasıl fark ettiniz?")
        screenshot("uyari-denemesi")
        tap(app.buttons["Gelmedi"])
        waitFor("Son denemede bildirim fark edilmedi")
        waitFor("Kontrol edilmedi")
    }

    func testEgzersizOncesiKontrol() {
        tap(app.buttons["Başlamadan önce kontrol et"])
        let glucose = app.textFields["Şu anki şeker (mg/dL)"]
        XCTAssertTrue(glucose.waitForExistence(timeout: 15))
        app.buttons["Kontrol et"].tap()
        waitFor("Şekeri sayı olarak yazın")
        glucose.tap()
        glucose.typeText("60")
        app.buttons["Kontrol et"].tap()
        waitFor("Önce düşük şekeri düzeltin")
        screenshot("bakim-egzersiz")
    }
}
