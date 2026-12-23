import XCTest

/// Sahte Dexcom sunucusu (dexcom-stub.py) localhost:8090 üzerinde çalışıyor olmalı.
@MainActor
final class LiveScreenUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchEnvironment["DEXCOM_URL"] = "http://localhost:8090"
        app.launch()
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func screenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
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

        let signOut = app.buttons["Bağlantıyı kes"]
        for _ in 0..<10 where !signOut.isHittable { app.swipeUp(velocity: .slow) }
        signOut.tap()
        app.buttons["Kes ve girişi sil"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Kaynak seç"].waitForExistence(timeout: 15))
        app.terminate()
        app.launch()
        app.tabBars.buttons["Canlı"].tap()
        XCTAssertTrue(app.buttons["Kaynak seç"].waitForExistence(timeout: 15))
    }
}
