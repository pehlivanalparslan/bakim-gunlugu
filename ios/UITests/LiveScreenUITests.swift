import XCTest

/// Sahte kaynak sunucusu (source-stub.py) localhost:8090 üzerinde çalışıyor olmalı.
@MainActor
final class LiveScreenUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        // Dil seçimi testi, telefonun dilini zorlamadan açılır.
        app = name.contains("testDilSecimi") ? XCUIApplication().guideSeen(true) : .turkish()
        app.launchEnvironment["DEXCOM_URL"] = "http://localhost:8090"
        app.launchEnvironment["LIBRE_URL"] = "http://localhost:8090"
        app.launchEnvironment["NIGHTSCOUT_URL"] = "http://localhost:8090"
        app.launch()
        // Önceki test yarıda kaldıysa bağlantısı kalmıştır; onun hatası bu testi de düşürmesin.
        app.buttons["Canlı"].tap()
        if !app.buttons["Sensörü bağla"].waitForExistence(timeout: 15) { disconnect() }
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    /// Satır yüklenip görünene kadar yavaşça kaydırır. Bulunamazsa ekranı hataya yazar.
    @discardableResult
    private func reveal(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        for _ in 0..<16 {
            if element.waitForExistence(timeout: 3) && element.isHittable && !underTabs(element) { return element }
            app.swipeUp(velocity: .slow)
        }
        screenshot("bulunamadi")
        // Tek satır yazılır; iş günlüğü yalnız hata satırını süzer.
        let screen = app.debugDescription.replacingOccurrences(of: "\n", with: " | ")
        XCTFail("Öğe bulunamadı. Ekran: \(screen)", file: file, line: line)
        return element
    }

    /// Üst kenarı sekme çubuğunun üstünden görünen öğe de "dokunulabilir" sayılır, ama dokunuş sekmeye gider.
    private func underTabs(_ element: XCUIElement) -> Bool {
        let tab = app.buttons["Canlı"].firstMatch
        return tab.exists && tab.isHittable && element.frame.midY > tab.frame.minY - 12
    }

    private func screenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    /// Klavyenin veya alttaki düğmenin arkasında kalan öğeye kaydırarak ulaşır.
    private func tap(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        if !element.waitForExistence(timeout: 15) {
            screenshot("gorunmedi")
            XCTFail("Görünmedi: \(element)", file: file, line: line)
        }
        for _ in 0..<16 where !element.isHittable || underSubmit(element) {
            if submit.exists {
                // Klavye açıkken ekranın ortası gönderme düğmesidir; formun kenar boşluğundan sürüklenir.
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: 0.42))
                    .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: 0.22)))
            } else {
                app.swipeUp(velocity: .slow)
            }
        }
        element.tap()
    }

    private var submit: XCUIElement {
        app.buttons.matching(NSPredicate(format: "label IN %@", ["Bağlan", "Kaydet"])).firstMatch
    }

    /// Sabit düğmenin arkasındaki öğe de "dokunulabilir" görünür, ama dokunuş düğmeye gider.
    private func underSubmit(_ element: XCUIElement) -> Bool {
        submit.exists && element.label != submit.label && element.frame.midY > submit.frame.minY - 12
    }

    /// Yavaş Mac'te klavye odağı geç gelebilir; odak yokken yazmak testi düşürür.
    /// Kaçıncı dokunuşta ve ne kadar sürede geldiği günlüğe yazılır.
    private func write(_ text: String, in field: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        let focused = NSPredicate { element, _ in (element as? XCUIElement)?.value(forKey: "hasKeyboardFocus") as? Bool == true }
        for attempt in 1...3 {
            tap(field, file: file, line: line)
            let start = Date()
            let ready = XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: focused, object: field)], timeout: 15) == .completed
            print("Odak: \(field.label), dokunuş \(attempt), \(ready ? "geldi" : "gelmedi"), \(Int(Date().timeIntervalSince(start))) sn")
            if ready { break }
            screenshot("odaklanmadi")
        }
        field.typeText(text)
        // Son harfler alana geç ulaşabilir; beklenmezse sonraki dokunuş eksik yazıyı gönderir. Gizli alan okunamaz.
        if field.elementType != .secureTextField {
            let written = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", text), object: field)
            if XCTWaiter().wait(for: [written], timeout: 60) != .completed {
                screenshot("eksik-yazi")
                XCTFail("Yazı eksik: \(String(describing: field.value)), beklenen \(text)", file: file, line: line)
            }
        }
    }

    private func button(containing text: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    /// Önce kaynak seçilir, sonra o kaynağın giriş alanları açılır.
    private func openForm(_ vendor: String) {
        tap(app.buttons["Sensörü bağla"])
        tap(button(containing: vendor))
        XCTAssertTrue(app.buttons["Bağlan"].waitForExistence(timeout: 15))
    }

    private func disconnect() {
        tap(button(containing: "Kaynağı değiştir"))
        // Düğme, alttaki sabit "Kaydet" düğmesinin arkasında kalmasın.
        XCTAssertTrue(app.buttons["Bağlantıyı kes"].waitForExistence(timeout: 15))
        app.swipeUp()
        tap(app.buttons["Bağlantıyı kes"])
        app.buttons["Kes ve girişi sil"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Sensörü bağla"].waitForExistence(timeout: 15))
    }

    /// Dil uygulama açıkken değişir ve bir sonraki açılışta korunur. Sonunda Türkçeye dönülür ki öteki testler etkilenmesin.
    func testDilSecimi() {
        addTeardownBlock { @MainActor in
            // Test yarıda kaldıysa açık bir pencere ayarları örter; uygulama yeniden açılınca kalkar.
            let app = XCUIApplication().guideSeen(true)
            app.launch()
            if app.buttons["Settings"].waitForExistence(timeout: 15) { app.buttons["Settings"].tap() }
            if app.buttons["Türkçe"].waitForExistence(timeout: 5) { app.buttons["Türkçe"].tap() }
        }
        app.buttons["Canlı"].tap()
        tap(app.buttons["Ayarlar"])
        tap(app.buttons["English"])
        XCTAssertTrue(app.staticTexts["Accessibility"].waitForExistence(timeout: 15))
        screenshot("ingilizce-ayarlar")
        app.buttons["Close"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["Live glucose"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["Diary"].exists)
        screenshot("ingilizce")
        app.terminate()
        // Mikrofon izni sorulmasın.
        app.launchEnvironment["VOICE_TEST"] = "1"
        app.launch()
        XCTAssertTrue(app.buttons["Care"].waitForExistence(timeout: 30))
        app.buttons["Live"].tap()
        // Komut da seçilen dilde anlaşılır; kuralları uygulamanın paketinden okunur.
        app.buttons["Voice command"].tap()
        let field = app.textFields["Spoken or typed command"]
        XCTAssertTrue(field.waitForExistence(timeout: 15))
        write("Open settings", in: field)
        app.buttons["Apply"].tap()
        tap(app.buttons["Türkçe"])
        XCTAssertTrue(app.buttons["Kapat"].firstMatch.waitForExistence(timeout: 15))
        app.buttons["Kapat"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["Canlı şeker"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["Günlük"].exists)
    }

    func testLibreKisiSecimiVeOlcum() {
        app.buttons["Canlı"].tap()
        openForm("FreeStyle Libre")

        let email = app.textFields["LibreLinkUp e-postası"]
        write("ornek@example.com", in: email)
        let password = app.secureTextFields["LibreLinkUp şifresi"]
        write("dogru", in: password)
        tap(app.buttons["Bağlan"])

        // Hesap iki kişiyi takip ediyor; seçim yapılmadan değer gösterilmez.
        let person = app.buttons["Deniz Örnek"]
        tap(person)
        XCTAssertTrue(element(containing: "187 mg/dL").waitForExistence(timeout: 15))
        XCTAssertTrue(element(containing: "FreeStyle Libre · Deniz Örnek").exists)
        XCTAssertTrue(app.staticTexts["Son 12 saat"].exists)
        screenshot("libre")

        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "187 mg/dL").waitForExistence(timeout: 15))
        disconnect()
    }

    /// Gerçek sunuculara gidilmez; yalnız seçim ve form denetlenir.
    func testDenenmemisKaynaklarBunuYazar() {
        app.buttons["Canlı"].tap()
        for (vendor, account) in [("Eversense", "Eversense NOW"), ("Medtrum", "EasyFollow"), ("twiist", "twiist insiight"), ("Tandem", "Tandem Source"), ("Glooko", "Glooko")] {
            openForm(vendor)
            XCTAssertTrue(element(containing: "gerçek verilerle henüz denenmedi").waitForExistence(timeout: 15))
            XCTAssertTrue(app.textFields["\(account) e-postası"].exists)
            XCTAssertTrue(app.secureTextFields["\(account) şifresi"].exists)
            XCTAssertEqual(app.buttons["Bölge"].exists, ["Eversense", "Tandem"].contains(vendor))
            XCTAssertFalse(submit.isEnabled)
            screenshot("denenmemis-\(vendor)")
            app.buttons["Vazgeç"].firstMatch.tap()
        }
        // Hesap istemez; izin iOS'un ekranında sorulduğu için burada bağlanılmaz.
        openForm("Apple Sağlık")
        XCTAssertTrue(element(containing: "gerçek verilerle henüz denenmedi").waitForExistence(timeout: 15))
        XCTAssertTrue(element(containing: "Telefon kilitliyken Sağlık okunamaz").exists)
        XCTAssertEqual(app.secureTextFields.count, 0)
        XCTAssertTrue(submit.isEnabled)
        screenshot("apple-saglik")
        app.buttons["Vazgeç"].firstMatch.tap()
    }

    func testNightscoutInsulinKayitlari() {
        app.buttons["Canlı"].tap()
        openForm("Nightscout")

        let site = app.textFields["Site adresi (https://…)"]
        write("ornek.example", in: site)
        let token = app.secureTextFields["Erişim anahtarı (gerekiyorsa)"]
        write("dogru", in: token)
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "141 mg/dL").waitForExistence(timeout: 15))

        // iOS'un "Şifre kaydedilsin mi?" penceresi ekranı örtüp kaydırmayı engeller; yeniden açılınca kalkar.
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "141 mg/dL").waitForExistence(timeout: 15))

        reveal(app.buttons["Gece ekranı"]).tap()
        XCTAssertTrue(element(containing: "Bu ekran alarm vermez").waitForExistence(timeout: 15))
        reveal(app.buttons["Loş"]).tap()
        XCTAssertTrue(app.buttons["Loş"].isSelected)
        screenshot("gece")
        app.buttons["Kapat"].tap()

        // Loop kartı insülinden öncedir.
        reveal(element(containing: "2,35 ünite"))
        reveal(element(containing: "3 gün 4 saat"))
        XCTAssertFalse(element(containing: "Loop çalışması görünmüyor").exists)
        screenshot("loop")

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

    /// Şeker bir kaynaktan, dozlar ayrı bağlanan pompadan gelir; biri kesilince öteki kalır.
    func testPompaSensordenAyriBaglanir() {
        app.buttons["Canlı"].tap()
        // Önceki deneme yarıda kaldıysa pompa bağlı kalmıştır.
        if button(containing: "Pompayı değiştir").waitForExistence(timeout: 5) { disconnectPump() }
        openForm("Dexcom")
        write("ornek", in: app.textFields["E-posta veya kullanıcı adı"])
        write("dogru", in: app.secureTextFields["Dexcom şifresi"])
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))

        reveal(button(containing: "Pompa bağla")).tap()
        XCTAssertTrue(element(containing: "Pompa kayıtları hangi sistemden gelsin?").waitForExistence(timeout: 15))
        XCTAssertFalse(button(containing: "Dexcom").isHittable)
        screenshot("pompa-secimi")
        tap(button(containing: "Nightscout"))
        write("ornek.example", in: app.textFields["Site adresi (https://…)"])
        write("dogru", in: app.secureTextFields["Erişim anahtarı (gerekiyorsa)"])
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(app.buttons["Bağlan"].waitForNonExistence(timeout: 15))
        app.terminate()
        app.launch()

        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))
        reveal(element(containing: "0,15 ünite"))
        reveal(button(containing: "Pompayı değiştir"))
        screenshot("pompa-bagli")
        disconnectPump()
        disconnect()
    }

    private func disconnectPump() {
        reveal(button(containing: "Pompayı değiştir")).tap()
        XCTAssertTrue(app.buttons["Bağlantıyı kes"].waitForExistence(timeout: 15))
        app.swipeUp()
        tap(app.buttons["Bağlantıyı kes"])
        app.buttons["Kes ve girişi sil"].firstMatch.tap()
        XCTAssertTrue(button(containing: "Pompa bağla").waitForExistence(timeout: 15))
    }

    func testGirisOlcumYenidenAcmaVeCikis() {
        app.buttons["Canlı"].tap()
        openForm("Dexcom")
        screenshot("kaynak")

        let user = app.textFields["E-posta veya kullanıcı adı"]
        write("ornek", in: user)
        let password = app.secureTextFields["Dexcom şifresi"]
        write("yanlis", in: password)
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "Dexcom girişi kabul etmedi").waitForExistence(timeout: 15))

        write(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 10) + "dogru", in: password)
        // Deneme bağlantı kurmaz; form açık kalır.
        tap(app.buttons["Bağlantıyı dene"])
        XCTAssertTrue(element(containing: "Bağlantı çalışıyor. Son ölçüm: 123 mg/dL").waitForExistence(timeout: 15))
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))
        XCTAssertTrue(element(containing: "yükseliyor").waitForExistence(timeout: 15))
        screenshot("canli")

        // Giriş anahtar zincirinde kalır ve uygulama canlı sekmeyle açılır.
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))

        // Bağlıyken form dolu açılır; şifre yeniden yazılmadan ad değişir.
        tap(button(containing: "Kaynağı değiştir"))
        XCTAssertEqual(app.textFields["E-posta veya kullanıcı adı"].value as? String, "ornek")
        let name = app.textFields["İsim"]
        // Etikete dokunmak da alanı açar.
        name.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.5)).tap()
        let keyboard = app.keyboards.firstMatch
        XCTAssertTrue(keyboard.waitForExistence(timeout: 15))
        write("Deniz", in: name)
        screenshot("kaynak-bagli")
        tap(app.buttons["Kaydet"])
        XCTAssertTrue(element(containing: "Dexcom · Deniz").waitForExistence(timeout: 15))

        disconnect()
        app.terminate()
        app.launch()
        app.buttons["Canlı"].tap()
        XCTAssertTrue(app.buttons["Sensörü bağla"].waitForExistence(timeout: 15))
    }

    /// Uygulama arka planda okumayı sürdürür; kilit ekranındaki değer, uygulama açılmadan değişmeli.
    func testKilitEkraniUygulamaAcilmadanGuncellenir() {
        // Hata olsa da sondaki bağlantı kesme çalışsın; giriş açık kalırsa sonraki testler de düşer.
        continueAfterFailure = true
        app.buttons["Canlı"].tap()
        openForm("Dexcom")
        let user = app.textFields["E-posta veya kullanıcı adı"]
        write("bekleyen", in: user)
        let password = app.secureTextFields["Dexcom şifresi"]
        write("dogru", in: password)
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))

        // Canlı etkinlik yalnız uygulama öndeyken açılabilir. iOS'un "Şifre kaydedilsin mi?" penceresi uygulamayı geri plana iter;
        // yeniden açılınca pencere kalkar. Ardından etkinliğin açılması beklenir.
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 30))
        sleep(5)
        // Kilitleme düğmesinin herkese açık bir karşılığı yoktur; yalnız testte kullanılır.
        XCUIDevice.shared.perform(NSSelectorFromString("pressLockButton"))
        sleep(3)
        // İkinci basış ekranı kilitliyken aydınlatır; ana ekran düğmesi bazı modellerde kilidi de açar.
        XCUIDevice.shared.perform(NSSelectorFromString("pressLockButton"))
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        func onLockScreen(_ text: String) -> XCUIElement {
            springboard.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        }
        func visible() -> String { springboard.staticTexts.allElementsBoundByIndex.map(\.label).joined(separator: " | ") }
        // Uygulama arka plana geçerken 123 gösteriyordu; 156 yalnız arka planda okunmuş olabilir.
        let after = onLockScreen("156 mg/dL").waitForExistence(timeout: 120)
        screenshotDevice("kilit-sonra")
        // Hiç değer yoksa canlı etkinlik açılmamıştır; 123 kaldıysa arka planda güncellenmemiştir.
        XCTAssertTrue(after, visible())
        XCTAssertNotEqual(app.state, .runningForeground)

        // Ekran beklerken karardıysa ilk basış yalnız aydınlatır, ikincisi kilidi açar.
        for _ in 0..<2 {
            XCUIDevice.shared.press(.home)
            sleep(2)
        }
        app.terminate()
        app.launch()
        tap(button(containing: "Uygulama dışında göster"))
        XCTAssertTrue(app.switches.firstMatch.waitForExistence(timeout: 15))
        XCTAssertEqual(app.switches.matching(NSPredicate(format: "label BEGINSWITH %@", "Arka planda güncelle")).firstMatch.value as? String, "1")
        XCTAssertTrue(element(containing: "Arka planda son okuma").exists)
        screenshot("disarida")
        app.buttons["Kapat"].tap()
        disconnect()
    }

    /// Uygulama arka planda okurken düşük değer için bildirim gelmeli.
    func testDusukSekerBildirimiArkaPlandaGelir() {
        continueAfterFailure = true
        app.buttons["Canlı"].tap()
        openForm("Dexcom")
        write("dusen", in: app.textFields["E-posta veya kullanıcı adı"])
        write("dogru", in: app.secureTextFields["Dexcom şifresi"])
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))
        // Yeniden açılınca iOS'un şifre penceresi kalkar ve sahte sensör baştan 123 verir.
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 30))
        reveal(app.buttons["Uyarıyı aç"]).tap()
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = springboard.alerts.buttons.matching(NSPredicate(format: "label IN %@", ["Allow", "İzin Ver"])).firstMatch
        if allow.waitForExistence(timeout: 5) { allow.tap() }
        XCTAssertTrue(app.buttons["Uyarıyı kapat"].waitForExistence(timeout: 15))
        XCTAssertTrue(element(containing: "Bu uyarı kaçabilir ve sensörün alarmının yerine geçmez").exists)
        XCTAssertFalse(element(containing: "Arka planda güncelleme kapalı").exists)
        XCTAssertTrue(element(containing: "Geçerli profil: Olağan").exists)
        screenshot("dusuk-uyarisi")

        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 30))
        XCUIDevice.shared.press(.home)
        // 62 yalnız uygulama arkadayken okunmuş olabilir.
        let came = springboard.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Şeker düşük: 62 mg/dL")).firstMatch
        XCTAssertTrue(came.waitForExistence(timeout: 120), "Bildirim gelmedi")
        // Dynamic Island'ı olan telefonda değer de yenilenir; uyarı ekrandan önce gönderilir.
        if island("123 mg/dL").exists { XCTAssertTrue(island("62 mg/dL").waitForExistence(timeout: 15), "Dynamic Island eski değerde kaldı") }
        screenshotDevice("dusuk-bildirimi")
        XCTAssertNotEqual(app.state, .runningForeground)

        app.terminate()
        app.launch()
        reveal(app.buttons["Uyarıyı kapat"]).tap()
        XCTAssertTrue(app.buttons["Uyarıyı aç"].waitForExistence(timeout: 15))
        disconnect()
    }

    /// Dynamic Island'daki değer; bildirimin başlığı başka sözcükle başlar.
    private func island(_ value: String) -> XCUIElement {
        XCUIApplication(bundleIdentifier: "com.apple.springboard").descendants(matching: .any)
            .matching(NSPredicate(format: "label BEGINSWITH %@", value)).firstMatch
    }

    /// Profil elle seçilir ve bitirilir; yüksek sınırı ile saatler o profile yazılır.
    func testUyariProfilleri() {
        continueAfterFailure = true
        app.buttons["Canlı"].tap()
        openForm("Dexcom")
        write("bekleyen", in: app.textFields["E-posta veya kullanıcı adı"])
        write("dogru", in: app.secureTextFields["Dexcom şifresi"])
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 15))
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "123 mg/dL").waitForExistence(timeout: 30))
        reveal(app.buttons["Uyarıyı aç"]).tap()
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.buttons.matching(NSPredicate(format: "label IN %@", ["Allow", "İzin Ver"])).firstMatch
        if allow.waitForExistence(timeout: 5) { allow.tap() }
        XCTAssertTrue(app.buttons["Uyarıyı kapat"].waitForExistence(timeout: 15))

        // İlk "Uyku" geçiş, ikincisi ayarlanacak profil düğmesidir.
        reveal(app.buttons.matching(identifier: "Uyku").element(boundBy: 0)).tap()
        XCTAssertTrue(element(containing: "Geçerli profil: Uyku, saat").waitForExistence(timeout: 10))
        reveal(app.buttons["Süreyi beklemeden bitir"]).tap()
        XCTAssertTrue(element(containing: "Geçerli profil: Olağan").waitForExistence(timeout: 10))
        reveal(app.buttons.matching(identifier: "Okul").element(boundBy: 1)).tap()
        reveal(app.buttons["Okul saatlerini ekle"]).tap()
        reveal(app.buttons["Saatleri sil"]).tap()
        XCTAssertTrue(app.buttons["Okul saatlerini ekle"].waitForExistence(timeout: 10))
        reveal(app.buttons["250"]).tap()
        XCTAssertTrue(element(containing: "En çok iki saatte bir yinelenir").waitForExistence(timeout: 10))
        screenshot("uyari-profili")
        reveal(app.buttons["Uyarıyı kapat"]).tap()
        disconnect()
    }

    private func screenshotDevice(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    /// Üst bölüm düşük şekerde koyu kırmızıdır; kaydırınca altındaki yazılar onun üstünde kalmamalı.
    func testDusukSekerdeKaydirincaYazilarOkunur() {
        // Hata olsa da sondaki bağlantı kesme çalışsın.
        continueAfterFailure = true
        app.buttons["Canlı"].tap()
        openForm("Dexcom")
        write("dusuk", in: app.textFields["E-posta veya kullanıcı adı"])
        write("dogru", in: app.secureTextFields["Dexcom şifresi"])
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "58 mg/dL").waitForExistence(timeout: 15))
        // Yeniden açılınca iOS'un şifre penceresi kalkar.
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "58 mg/dL").waitForExistence(timeout: 30))
        screenshot("dusuk")
        app.checkScrolledBackground(at: "Şeker uyarıları")
        screenshot("dusuk-kaydirilmis")
        disconnect()
    }

    func testEskiOlcumGuncelDegilYazar() {
        app.buttons["Canlı"].tap()
        openForm("Dexcom")
        let user = app.textFields["E-posta veya kullanıcı adı"]
        // Sahte sunucu bu hesaba 22 dakika önce kesilen veri verir.
        write("eski", in: user)
        let password = app.secureTextFields["Dexcom şifresi"]
        write("dogru", in: password)
        tap(app.buttons["Bağlan"])
        XCTAssertTrue(element(containing: "Güncel değil, 123 mg/dL").waitForExistence(timeout: 15))
        XCTAssertTrue(element(containing: "yeni ölçüm gelmedi").exists)
        XCTAssertFalse(element(containing: "yükseliyor").exists)
        screenshot("guncel-degil")
        // iOS'un "Şifre kaydedilsin mi?" penceresi ekranı örter; yeniden açılınca kalkar.
        app.terminate()
        app.launch()
        disconnect()
    }
}
