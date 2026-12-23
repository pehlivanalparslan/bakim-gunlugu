import XCTest

/// Gerçek arka uç "kisisel,telefon" profilleriyle, boş günlükle çalışıyor olmalı. Adres, kod ve şifre ortam
/// değişkenleriyle gelir (ios.yml); yoksa test atlanır.
@MainActor
final class DiaryUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
        // Sahte kaynak sunucusu (source-stub.py).
        app.launchEnvironment["NIGHTSCOUT_URL"] = "http://localhost:8090"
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

    /// Alana yazar; içindeki eski yazıyı siler. Tek dokunuş sağ kenaradır ki imleç yazının sonuna gelsin.
    private func write(_ text: String, in field: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(field.waitForExistence(timeout: 15), file: file, line: line)
        for _ in 0..<20 where !field.isHittable { app.swipeUp(velocity: .slow) }
        let focused = NSPredicate { element, _ in (element as? XCUIElement)?.value(forKey: "hasKeyboardFocus") as? Bool == true }
        for _ in 0..<3 {
            field.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
            // Klavye açılırken alan yer değiştirebilir; odak gelmediyse yeniden dokunulur.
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
        for host in [app, system] where host.buttons["Not Now"].waitForExistence(timeout: 4) {
            host.buttons["Not Now"].tap()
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

        // Doz, kişinin girdiği değerlerden hesaplanır.
        app.buttons["Kayıt ekle"].tap()
        tap(app.buttons["Şeker"].firstMatch)
        write("112", in: app.textFields["Parmak ucu şekeri (mg/dL)"])
        app.buttons["Kaydet"].tap()
        waitFor("Kaydedildi")
        tap(app.buttons["Şimdi ne yapmalı?"])
        waitFor("Şeker aralıkta")
        tap(app.buttons["Doz ayarlarımı gir"])
        write("10", in: app.textFields["1 ünite kaç g karbonhidratı karşılar?"])
        write("50", in: app.textFields["1 ünite şekeri kaç mg/dL düşürür?"])
        write("100", in: app.textFields["Hedef şeker (mg/dL)"])
        write("5", in: app.textFields["İnsülinin etki süresi (saat)"])
        write("10", in: app.textFields["Tek seferde en yüksek doz (ünite)"])
        tap(app.buttons["0,5"])
        tap(app.buttons["Hayır"])
        screenshot("doz-ayar")
        app.buttons["Ayarları kaydet"].tap()
        write("60", in: app.textFields["Şimdi yiyeceğim karbonhidrat (gram)"])
        let complete = app.switches.matching(NSPredicate(format: "label CONTAINS %@", "hızlı etkili dozlar")).firstMatch
        for _ in 0..<20 where !complete.isHittable { app.swipeUp(velocity: .slow) }
        complete.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
        app.buttons["Hesapla"].tap()
        waitFor("Öğün: 60 g ÷ 10 = 6 ünite")
        screenshot("doz")
        for _ in 0..<10 where !app.buttons["Kapat"].isHittable { app.swipeDown() }
        app.buttons["Kapat"].tap()
        waitFor("Kişisel günlük, saat")

        // Canlı kaynaktaki ölçümler ve insülin kayıtları, kişi açınca günlüğe aktarılır.
        app.buttons["Canlı"].tap()
        tap(app.buttons["Kaynak seç"])
        tap(row(containing: "Nightscout"))
        write("ornek.example", in: app.textFields["Site adresi (https://…)"])
        write("dogru", in: app.secureTextFields["Erişim anahtarı (gerekiyorsa)"])
        tap(app.buttons["Bağlan"])
        waitFor("141 mg/dL")
        dismissPasswordOffer()
        let saving = app.switches["Verileri kişisel günlüğe kaydet"].firstMatch
        waitFor("Raporlar bu kayıtlardan çıkar")
        for _ in 0..<20 where !saving.isHittable { app.swipeUp(velocity: .slow) }
        // Dokunma, yazıya değil anahtarın kendisine gelsin.
        saving.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
        waitFor("Son kayıt ")
        screenshot("gunluge-kaydet")

        // Şifre saklanmadı; uygulama yeniden açılınca sorulur.
        app.terminate()
        app.launch()
        app.buttons["Günlük"].tap()
        write(password, in: app.secureTextFields["Günlüğün şifresi"])
        app.buttons["Giriş yap"].tap()
        waitFor("Kişisel günlük, saat")
        dismissPasswordOffer()
        waitFor("Otomatik mikrobolus")
        screenshot("aktarilan-insulin")
        app.buttons["Canlı"].tap()
        tap(row(containing: "Kaynağı değiştir"))
        tap(app.buttons["Bağlantıyı kes"])
        app.buttons["Kes ve girişi sil"].firstMatch.tap()
        waitFor("Sensör bağlı değil")
        app.buttons["Günlük"].tap()
        tap(app.buttons["Çıkış yap"])
        tap(app.buttons["Bağlantıyı kaldır"])
        app.buttons["Kaldır"].firstMatch.tap()
        waitFor("Örnek veri")
    }
}
