import XCTest

/// Sahte kaynak sunucusu (source-stub.py) localhost:8090 üzerinde çalışıyor olmalı.
@MainActor
final class LiveScreenUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchEnvironment["DEXCOM_URL"] = "http://localhost:8090"
        app.launchEnvironment["LIBRE_URL"] = "http://localhost:8090"
        app.launchEnvironment["NIGHTSCOUT_URL"] = "http://localhost:8090"
        app.launch()
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    /// Satır yüklenip görünene kadar yavaşça kaydırır. Bulunamazsa ekranı hataya yazar.
    @discardableResult
    private func reveal(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        for _ in 0..<10 {
            if element.waitForExistence(timeout: 3) && element.isHittable { return element }
            app.swipeUp(velocity: .slow)
        }
        screenshot("bulunamadi")
        // Tek satır yazılır; iş günlüğü yalnız hata satırını süzer.
        let screen = app.debugDescription.replacingOccurrences(of: "\n", with: " | ")
        XCTFail("Öğe bulunamadı. Ekran: \(screen)", file: file, line: line)
        return element
    }

    private func screenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func disconnect() {
        let signOut = app.buttons["Bağlantıyı kes"]
        for _ in 0..<10 where !signOut.isHittable { app.swipeUp(velocity: .slow) }
        signOut.tap()
        app.buttons["Kes ve girişi sil"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Kaynak seç"].waitForExistence(timeout: 15))
    }

    func testLibreKisiSecimiVeOlcum() {
        app.tabBars.buttons["Canlı"].tap()
        app.buttons["Kaynak seç"].tap()
        let picker = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Dexcom'")).firstMatch
        XCTAssertTrue(picker.waitForExistence(timeout: 15))
        picker.tap()
        app.buttons["FreeStyle Libre"].firstMatch.tap()

        let email = app.textFields["LibreLinkUp e-postası"]
        XCTAssertTrue(email.waitForExistence(timeout: 15))
        email.tap()
        email.typeText("ornek@example.com")
        let password = app.secureTextFields["LibreLinkUp şifresi"]
        password.tap()
        password.typeText("dogru")
        app.buttons["Bağlan"].tap()

        // Hesap iki kişiyi takip ediyor; seçim yapılmadan değer gösterilmez.
        let person = app.buttons["Deniz Örnek"]
        XCTAssertTrue(person.waitForExistence(timeout: 15))
        person.tap()
        XCTAssertTrue(element(containing: "187 mg/dL").waitForExistence(timeout: 15))
        XCTAssertTrue(element(containing: "FreeStyle Libre · Deniz Örnek").exists)
        XCTAssertTrue(app.staticTexts["Son 12 saat"].exists)
        screenshot("libre")

        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "187 mg/dL").waitForExistence(timeout: 15))
        disconnect()
    }

    func testNightscoutInsulinKayitlari() {
        app.tabBars.buttons["Canlı"].tap()
        app.buttons["Kaynak seç"].tap()
        let picker = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Dexcom'")).firstMatch
        XCTAssertTrue(picker.waitForExistence(timeout: 15))
        picker.tap()
        app.buttons["Nightscout"].firstMatch.tap()

        let site = app.textFields["Site adresi (https://…)"]
        XCTAssertTrue(site.waitForExistence(timeout: 15))
        site.tap()
        site.typeText("ornek.example")
        let token = app.secureTextFields["Erişim anahtarı (gerekiyorsa)"]
        token.tap()
        token.typeText("dogru")
        app.buttons["Bağlan"].tap()
        XCTAssertTrue(element(containing: "141 mg/dL").waitForExistence(timeout: 15))

        // iOS'un "Şifre kaydedilsin mi?" penceresi ekranı örtüp kaydırmayı engeller; yeniden açılınca kalkar.
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "141 mg/dL").waitForExistence(timeout: 15))

        // İnsülin şekerden sonra yüklenir; satırlar yukarıdan aşağıya sırayla aranır.
        reveal(element(containing: "0,15 ünite"))
        reveal(element(containing: "1,25 ünite/saat"))
        let history = reveal(app.buttons["Son 24 saatin insülin kayıtları"])
        screenshot("insulin-ozet")
        history.tap()
        XCTAssertTrue(element(containing: "1,8 ünite (5 ünite istenmişti)").waitForExistence(timeout: 15))
        XCTAssertTrue(element(containing: "Verilen miktar bilinmiyor (3 ünite istenmişti)").exists)
        screenshot("insulin-liste")

        app.navigationBars.buttons.firstMatch.tap()
        disconnect()
    }

    func testGirisOlcumYenidenAcmaVeCikis() {
        app.tabBars.buttons["Canlı"].tap()
        app.buttons["Kaynak seç"].tap()

        let user = app.textFields["E-posta veya kullanıcı adı"]
        XCTAssertTrue(user.waitForExistence(timeout: 15))
        user.tap()
        user.typeText("ornek")
        let password = app.secureTextFields["Dexcom şifresi"]
        password.tap()
        password.typeText("yanlis")
        app.buttons["Bağlan"].tap()
        XCTAssertTrue(element(containing: "Dexcom girişi kabul etmedi").waitForExistence(timeout: 15))

        password.tap()
        password.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 10) + "dogru")
        app.buttons["Bağlan"].tap()
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))
        XCTAssertTrue(element(containing: "yükseliyor").exists)
        screenshot("canli")

        // Giriş anahtar zincirinde kalır ve uygulama canlı sekmeyle açılır.
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))

        disconnect()
        app.terminate()
        app.launch()
        app.tabBars.buttons["Canlı"].tap()
        XCTAssertTrue(app.buttons["Kaynak seç"].waitForExistence(timeout: 15))
    }
}
