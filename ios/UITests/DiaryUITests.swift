import XCTest

/// Gerçek arka uç "kisisel,telefon" profilleriyle, boş günlükle çalışıyor olmalı. Adres, kod ve şifre ortam
/// değişkenleriyle gelir (ios.yml); yoksa test atlanır.
@MainActor
final class DiaryUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launch()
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

    /// Alana yazar; içindeki eski yazıyı siler. Sağ kenarına dokunulur ki imleç yazının sonuna gelsin.
    private func write(_ text: String, in field: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(field.waitForExistence(timeout: 15), file: file, line: line)
        // Küçük ekranda klavyenin üstündeki gönderme düğmesi alttaki alanı örter; alan düğmenin üstüne kaydırılır.
        let submit = app.buttons.matching(NSPredicate(format: "label IN %@", ["Bağlan", "Giriş yap", "Kaydet"])).firstMatch
        for _ in 0..<12 where field.frame.maxY > submit.frame.minY - 16 {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.36))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)))
        }
        let focused = NSPredicate { element, _ in (element as? XCUIElement)?.value(forKey: "hasKeyboardFocus") as? Bool == true }
        for _ in 0..<3 {
            field.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
            if XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: focused, object: field)], timeout: 4) == .completed { break }
        }
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 20) + text)
    }

    private func screenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    /// iOS girişten sonra şifreyi kendi parolalarına kaydetmeyi önerebilir; pencere ekranı örter.
    private func dismissPasswordOffer() {
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        // Düğmenin dili simülatörün diline bağlıdır.
        let notNow = NSPredicate(format: "label IN %@", ["Not Now", "Şimdi Değil"])
        for host in [app, system] {
            let button = host.buttons.matching(notNow).firstMatch
            if button.waitForExistence(timeout: 4) { button.tap() }
        }
    }

    private func row(containing text: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    func testKisiselGunlugeKayitEklemeDuzeltmeVeSilme() throws {
        let environment = ProcessInfo.processInfo.environment
        guard let address = environment["DIARY_ADDRESS"], let code = environment["DIARY_CODE"],
              let password = environment["DIARY_PASSWORD"] else { throw XCTSkip("Kişisel günlük sunucusu yok") }

        // Kod uyuşmazsa bağlanılmaz.
        tap(app.buttons["Kişisel günlüğe bağlan"])
        write(address, in: app.textFields["Adres"])
        write((code.hasPrefix("A") ? "B" : "A") + code.dropFirst(), in: app.textFields["Güvenlik kodu"])
        write(password, in: app.secureTextFields["Günlüğün şifresi"])
        app.buttons["Bağlan"].tap()
        waitFor("Şifreniz gönderilmedi")
        screenshot("gunluk-baglan")
        write(code, in: app.textFields["Güvenlik kodu"])
        app.buttons["Bağlan"].tap()
        waitFor("Kişisel günlük, saat")
        dismissPasswordOffer()

        // Canlı sekmesinden de eklenir.
        app.buttons["Canlı"].tap()
        app.buttons["Kayıt ekle"].tap()
        write("22,5", in: app.textFields["Karbonhidrat (gram)"])
        write("Mercimek çorbası", in: app.textFields["Ne yendi?"])
        screenshot("kayit-formu")
        app.buttons["Kaydet"].tap()
        waitFor("Öğün: Mercimek çorbası, 22,5 g karbonhidrat.")

        app.buttons["Kayıt ekle"].tap()
        tap(app.buttons["İnsülin"].firstMatch)
        app.buttons["Kaydet"].tap()
        waitFor("Dozu sayı olarak yazın")
        write("2,5", in: app.textFields["Verilen doz (ünite)"])
        app.buttons["Kaydet"].tap()
        waitFor("Elle girilen bolus, 2,5 ünite verildi.")
        screenshot("kisisel-gunluk")

        tap(row(containing: "Elle girilen bolus, 2,5 ünite"))
        tap(app.buttons["Düzelt veya sil"])
        write("3", in: app.textFields["Verilen doz (ünite)"])
        app.buttons["Kaydet"].tap()
        waitFor("Elle girilen bolus, 3 ünite verildi.")

        tap(row(containing: "Elle girilen bolus, 3 ünite"))
        tap(app.buttons["Düzelt veya sil"])
        tap(app.buttons["Kaydı sil"])
        app.buttons["Evet, sil"].firstMatch.tap()
        waitFor("Kayıt silindi.")
        XCTAssertFalse(row(containing: "Elle girilen bolus").exists)

        // Şifre saklanmadı; uygulama yeniden açılınca sorulur.
        app.terminate()
        app.launch()
        write(password, in: app.secureTextFields["Günlüğün şifresi"])
        app.buttons["Giriş yap"].tap()
        waitFor("Kişisel günlük, saat")
        dismissPasswordOffer()
        tap(app.buttons["Çıkış yap"])
        tap(app.buttons["Bağlantıyı kaldır"])
        app.buttons["Kaldır"].firstMatch.tap()
        waitFor("Örnek veri")
    }
}
