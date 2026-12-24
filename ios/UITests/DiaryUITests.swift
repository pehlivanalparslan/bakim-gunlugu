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

    /// Küçük ekranda klavyenin üstündeki gönderme düğmesi alttaki öğeyi örter; öğe düğmenin üstüne kaydırılır.
    /// Kenar boşluğundan sürüklenir; yazı alanının üstünden sürüklenirse imleç kayabilir.
    private func raiseAboveSubmit(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        let submit = app.buttons.matching(NSPredicate(format: "label IN %@", ["Bağlan", "Giriş yap", "Kaydet"])).firstMatch
        for _ in 0..<12 where element.frame.maxY > submit.frame.minY - 16 {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: 0.36))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: 0.2)))
        }
        if element.frame.maxY > submit.frame.minY {
            screenshot("ortulu")
            XCTFail("Gönderme düğmesinin altında kaldı: \(element.frame), düğme \(submit.frame)", file: file, line: line)
        }
    }

    private func keepPassword(file: StaticString = #filePath, line: UInt = #line) {
        let toggle = app.switches["Şifreyi bu telefonda sakla"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 15), file: file, line: line)
        raiseAboveSubmit(toggle, file: file, line: line)
        // Yazıya dokunmak anahtarı çevirmez; sağdaki anahtara dokunulur.
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
        XCTAssertEqual(toggle.value as? String, "1", file: file, line: line)
    }

    /// Alana yazar; içindeki eski yazıyı siler. Sağ kenarına dokunulur ki imleç yazının sonuna gelsin.
    private func write(_ text: String, in field: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(field.waitForExistence(timeout: 15), file: file, line: line)
        raiseAboveSubmit(field, file: file, line: line)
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

    /// iOS'un "Şifre kaydedilsin mi?" penceresi girişten sonra ekranı örter; uygulama yeniden açılınca kalkar.
    private func reopen() {
        app.terminate()
        app.launch()
    }

    /// Formun arkasındaki ekranda aynı adlı düğme olabilir; dokunulabilir olan seçilir.
    private func tapInForm(_ label: String, file: StaticString = #filePath, line: UInt = #line) {
        waitFor("Vazgeç", file: file, line: line)
        let button = app.buttons.matching(identifier: label).allElementsBoundByIndex.first { $0.isHittable }
        XCTAssertNotNil(button, "Formda yok: \(label)", file: file, line: line)
        button?.tap()
    }

    private func row(containing text: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func server() throws -> (address: String, code: String, password: String) {
        let environment = ProcessInfo.processInfo.environment
        guard let address = environment["DIARY_ADDRESS"], let code = environment["DIARY_CODE"],
              let password = environment["DIARY_PASSWORD"] else { throw XCTSkip("Kişisel günlük sunucusu yok") }
        return (address, code, password)
    }

    /// Şifreyi saklayarak bağlanır. Önceki test yarıda kaldıysa bağlantı zaten vardır.
    private func connect() throws {
        let server = try self.server()
        if app.buttons["Kişisel günlüğe bağlan"].waitForExistence(timeout: 15) {
            tap(app.buttons["Kişisel günlüğe bağlan"])
            write(server.address, in: app.textFields["Adres"])
            write(server.code, in: app.textFields["Güvenlik kodu"])
            write(server.password, in: app.secureTextFields["Günlüğün şifresi"])
            keepPassword()
            app.buttons["Bağlan"].tap()
            waitFor("Kişisel günlük, saat")
            reopen()
        }
        waitFor("Kişisel günlük, saat")
    }

    private func disconnect() {
        tap(app.buttons["Çıkış yap"])
        removeConnection()
    }

    private func removeConnection() {
        XCTAssertTrue(app.secureTextFields["Günlüğün şifresi"].waitForExistence(timeout: 15))
        tap(app.buttons["Bağlantıyı kaldır"])
        XCTAssertTrue(app.buttons["Kaldır"].firstMatch.waitForExistence(timeout: 15))
        app.buttons["Kaldır"].firstMatch.tap()
        waitFor("Örnek veri")
    }

    func testBaglantiGuvenlikKoduVeSifreSaklama() throws {
        let (address, code, password) = try server()

        // Kod uyuşmazsa bağlanılmaz.
        tap(app.buttons["Kişisel günlüğe bağlan"])
        write(address, in: app.textFields["Adres"])
        write((code.hasPrefix("A") ? "B" : "A") + code.dropFirst(), in: app.textFields["Güvenlik kodu"])
        write(password, in: app.secureTextFields["Günlüğün şifresi"])
        keepPassword()
        app.buttons["Bağlan"].tap()
        waitFor("Şifreniz gönderilmedi")
        screenshot("gunluk-baglan")
        write(code, in: app.textFields["Güvenlik kodu"])
        app.buttons["Bağlan"].tap()
        waitFor("Kişisel günlük, saat")

        // Saklanan şifreyle kendiliğinden giriş yapılır.
        reopen()
        waitFor("Kişisel günlük, saat")

        // Çıkış saklanan şifreyi siler; yeniden açılınca sorulur.
        tap(app.buttons["Çıkış yap"])
        XCTAssertTrue(app.secureTextFields["Günlüğün şifresi"].waitForExistence(timeout: 15))
        reopen()
        write(password, in: app.secureTextFields["Günlüğün şifresi"])
        app.buttons["Giriş yap"].tap()
        waitFor("Kişisel günlük, saat")

        // Saklama seçilmediyse yine sorulur.
        reopen()
        removeConnection()
    }

    func testInsulinEklemeDuzeltmeVeSilme() throws {
        try connect()
        app.buttons["Kayıt ekle"].tap()
        tapInForm("İnsülin")
        app.buttons["Kaydet"].tap()
        waitFor("Dozu sayı olarak yazın")
        write("2,5", in: app.textFields["Verilen doz (ünite)"])
        app.buttons["Kaydet"].tap()
        waitFor("Elle girilen bolus, 2,5 ünite verildi.")

        tap(row(containing: "Elle girilen bolus, 2,5 ünite"))
        tap(app.buttons["Düzelt veya sil"])
        write("3", in: app.textFields["Verilen doz (ünite)"])
        app.buttons["Kaydet"].tap()
        waitFor("Elle girilen bolus, 3 ünite verildi.")

        tap(row(containing: "Elle girilen bolus, 3 ünite"))
        tap(app.buttons["Düzelt veya sil"])
        tap(app.buttons["Kaydı sil"])
        XCTAssertTrue(app.buttons["Evet, sil"].firstMatch.waitForExistence(timeout: 15))
        app.buttons["Evet, sil"].firstMatch.tap()
        waitFor("Kayıt silindi.")
        XCTAssertFalse(row(containing: "Elle girilen bolus").exists)
        disconnect()
    }

    func testOgunCanliSekmesindenEklenir() throws {
        try connect()
        app.buttons["Canlı"].tap()
        app.buttons["Kayıt ekle"].tap()
        write("22,5", in: app.textFields["Karbonhidrat (gram)"])
        write("Mercimek çorbası", in: app.textFields["Ne yendi?"])
        screenshot("kayit-formu")
        app.buttons["Kaydet"].tap()
        waitFor("Öğün: Mercimek çorbası, 22,5 g karbonhidrat.")
        screenshot("kisisel-gunluk")
        disconnect()
    }
}
