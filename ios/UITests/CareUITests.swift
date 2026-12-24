import XCTest

/// Örnek arka uç çalışıyor olmalı. Kayıt değiştirmez; diğer testlerin örnek verisi aynı kalır.
@MainActor
final class CareUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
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
