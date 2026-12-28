import XCTest

/// Gerçek arka uç "kisisel,telefon" profilleriyle, boş günlükle çalışıyor olmalı. Adres, kod ve şifre ortam
/// değişkenleriyle gelir (ios.yml); yoksa test atlanır.
@MainActor
final class DiaryUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = .turkish()
        // Sahte kaynak sunucusu (source-stub.py).
        app.launchEnvironment["NIGHTSCOUT_URL"] = "http://localhost:8090"
        app.launch()
        // Soğuk simülatörde ilk yükleme uzun sürebilir ve istek süresini aşabilir.
        let labels = ["Kişisel günlüğe bağlan", "Çıkış yap", "Yeniden dene"]
        _ = app.buttons.matching(NSPredicate(format: "label IN %@", labels)).firstMatch.waitForExistence(timeout: 90)
        if app.buttons["Yeniden dene"].exists { app.buttons["Yeniden dene"].tap() }
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    /// GitHub'ın yavaş Mac'inde bağlanmak 20 saniyeyi aşabiliyor.
    private func waitFor(_ text: String, file: StaticString = #filePath, line: UInt = #line) {
        if element(containing: text).waitForExistence(timeout: 60) { return }
        screenshot("gorunmedi")
        XCTFail("Görünmedi: \(text)", file: file, line: line)
    }

    /// Alt çubuğun altında kalan öğeye dokunmak çubuğa basar.
    private func underBar(_ element: XCUIElement) -> Bool {
        let bar = app.buttons["Kayıt ekle"]
        return bar.exists && bar.isHittable && element.frame.midY > bar.frame.minY
            && !["Canlı", "Günlük", "Rapor", "Kayıt ekle"].contains(element.label)
    }

    private func tap(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(element.waitForExistence(timeout: 15), file: file, line: line)
        for _ in 0..<20 where !element.isHittable || underBar(element) { app.swipeUp(velocity: .slow) }
        element.tap()
    }

    /// Küçük ekranda klavyenin üstündeki gönderme düğmesi alttaki öğeyi örter; öğe düğmenin üstüne kaydırılır.
    /// Kenar boşluğundan sürüklenir; yazı alanının üstünden sürüklenirse imleç kayabilir.
    private func raiseAboveSubmit(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        let submit = app.buttons.matching(NSPredicate(format: "label IN %@", ["Bağlan", "Giriş yap", "Hesap aç", "Günlüğü kur", "Kaydet", "Ece için kaydet", "Katıl", "Önizle", "Bildir", "Hesapla", "Ayarları kaydet", "Tahmini forma yaz", "Öğüne ekle", "Miktarı değiştir", "Etiketle karşılaştırdım, ekle"])).firstMatch
        func drag(from start: CGFloat, to end: CGFloat) {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: start))
                // Sonunda durup beklenir; hızla bırakılırsa form kaymayı sürdürür ve yavaş Mac'te alan iki yöne savrulup durur.
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.03, dy: end)),
                       withVelocity: .slow, thenHoldForDuration: 0.3)
        }
        // Üstte sabit araç çubuğu varsa alan onun altında kalmamalı.
        let settings = app.buttons["Ayarlar"].firstMatch
        // Yiyecek listesinde arama kutusu üstte sabittir; gönderme düğmesi yiyecek seçilince çıkar, arama sırasında gizlenir.
        let search = app.textFields["Listeden yiyecek ekle"], keyboard = app.keyboards.firstMatch
        func visibleBottom() -> CGFloat { submit.exists ? submit.frame.minY : keyboard.exists ? keyboard.frame.minY : app.frame.maxY }
        for _ in 0..<12 {
            let bottom = visibleBottom()
            let top = search.exists && search.isHittable && element.label != "Listeden yiyecek ekle" ? search.frame.maxY + 8 : settings.exists && settings.isHittable && settings.frame.maxY < 140 ? settings.frame.maxY : 56
            if element.frame.maxY > bottom - 16 {
                // Büyük telefonda klavye açıkken formun üst bölümünden sürüklemek kaydırmayabiliyor; düğmenin hemen üstünden başlanır.
                let start = min(0.46, max(0.36, (bottom - 24) / app.frame.height))
                drag(from: start, to: start - 0.16)
            } else if element.frame.minY < top {
                // Fazla kayıp formun üst kenarının dışında kaldı; orada dokunulamaz.
                let start = max(0.2, (top + 24) / app.frame.height)
                drag(from: start, to: start + 0.1)
            } else {
                break
            }
        }
        let bottom = visibleBottom()
        if element.frame.maxY > bottom {
            screenshot("ortulu")
            XCTFail("Gönderme düğmesinin veya klavyenin altında kaldı: \(element.frame), sınır \(bottom)", file: file, line: line)
        }
    }

    private func keepPassword(file: StaticString = #filePath, line: UInt = #line) {
        turnOn("Şifreyi bu telefonda sakla", file: file, line: line)
    }

    private func turnOn(_ label: String, file: StaticString = #filePath, line: UInt = #line) {
        let toggle = app.switches[label]
        XCTAssertTrue(toggle.waitForExistence(timeout: 15), file: file, line: line)
        // Form kaydırıldıktan sonra yerine otururken dokunuş boşa gidebilir. Değer beklenir, hâlâ kapalıysa yeniden dokunulur.
        let on = NSPredicate(format: "value == %@", "1")
        for _ in 0..<3 where toggle.value as? String != "1" {
            raiseAboveSubmit(toggle, file: file, line: line)
            // Yazıya dokunmak anahtarı çevirmez; sağdaki anahtara dokunulur.
            toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
            _ = XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: on, object: toggle)], timeout: 8)
        }
        XCTAssertEqual(toggle.value as? String, "1", file: file, line: line)
    }

    /// Alana yazar; içindeki eski yazıyı siler. Sağ kenarına dokunulur ki imleç yazının sonuna gelsin.
    private func write(_ text: String, in field: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(field.waitForExistence(timeout: 15), file: file, line: line)
        let focused = NSPredicate { element, _ in (element as? XCUIElement)?.value(forKey: "hasKeyboardFocus") as? Bool == true }
        // Yavaş Mac'te klavyenin odağı alması saniyeler sürebilir; odak yokken yazmak testi düşürür.
        // Klavye geç açılırsa gönderme düğmesi yükselip alanı örter; bu yüzden her denemede yer yeniden ayarlanır.
        var ready = false
        for _ in 0..<5 where !ready {
            raiseAboveSubmit(field, file: file, line: line)
            field.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
            ready = XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: focused, object: field)], timeout: 12) == .completed
        }
        if !ready { screenshot("odaklanmadi") }
        let clear = String(repeating: XCUIKeyboardKey.delete.rawValue, count: max(20, text.count))
        field.typeText(clear + text)
        // Yavaş Mac'te son harfler alana geç ulaşır; beklenmezse sonraki dokunuş yazıyı yarıda keser. Gizli alan okunamaz.
        // Eksik kalan yazı yeniden yazılmaz: alan gerçekten harf kaybediyorsa test düşmeli.
        if field.elementType != .secureTextField {
            let written = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", text), object: field)
            if XCTWaiter().wait(for: [written], timeout: 60) != .completed {
                screenshot("eksik-yazi")
                XCTFail("Yazı eksik: \(String(describing: field.value)), beklenen \(text)", file: file, line: line)
            }
        }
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

    /// "+" menüsünden kayıt türü seçer.
    private func add(_ kind: String, file: StaticString = #filePath, line: UInt = #line) {
        app.buttons["Kayıt ekle"].tap()
        waitFor("Ne eklenecek?", file: file, line: line)
        tapInForm(kind, file: file, line: line)
        XCTAssertTrue(app.buttons["Kaydet"].waitForExistence(timeout: 60), "Form açılmadı: \(kind)", file: file, line: line)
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

    /// Gerçek telefonda örnek sunucu yoktur: "+" nedenini söyler ve bağlanma formunu açar.
    func testBaglanmadanArtiNedeniniSoyler() {
        app.launchEnvironment["API_URL"] = "http://localhost:1"
        app.launch()
        waitFor("Veri alınamadı")
        for tab in ["Canlı", "Günlük"] {
            app.buttons[tab].tap()
            app.buttons["Kayıt ekle"].tap()
            let alert = app.alerts["Önce kişisel günlüğe bağlanın"]
            XCTAssertTrue(alert.waitForExistence(timeout: 15), "Neden söylenmedi: \(tab)")
            screenshot("arti-baglanti-\(tab)")
            alert.buttons[tab == "Canlı" ? "Vazgeç" : "Kişisel günlüğe bağlan"].tap()
        }
        XCTAssertTrue(app.textFields["Davet bağlantısı"].waitForExistence(timeout: 15), "Bağlanma ekranı açılmadı")
    }

    /// İlk testte simülatör yeni açılmıştır; yavaş Mac'te form 15 saniyede görünmeyebilir.
    private func openConnect() {
        waitFor("Örnek veri")
        tap(app.buttons["Kişisel günlüğe bağlan"])
        XCTAssertTrue(app.textFields["Davet bağlantısı"].waitForExistence(timeout: 60), "Bağlanma ekranı açılmadı")
        screenshot("baglanma-secimi")
        tap(app.buttons["Adresi kendim yazacağım"])
        XCTAssertTrue(app.textFields["Adres"].waitForExistence(timeout: 15), "Bağlanma formu açılmadı")
    }

    /// Şifreyi saklayarak bağlanır. Önceki test yarıda kaldıysa bağlantı zaten vardır.
    private func connect() throws {
        let server = try self.server()
        // Önceki test çıkış yaptıktan sonra düştüyse bağlantı kalmıştır; onun hatası bu testi de düşürmesin.
        if app.secureTextFields["Günlüğün şifresi"].waitForExistence(timeout: 15) { removeConnection() }
        if app.buttons["Kişisel günlüğe bağlan"].waitForExistence(timeout: 15) {
            openConnect()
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
        // Giriş formunun sonundadır; gönderme düğmesinin altında kalırsa dokunuş ona gider.
        raiseAboveSubmit(app.buttons["Bağlantıyı kaldır"])
        tap(app.buttons["Bağlantıyı kaldır"])
        XCTAssertTrue(app.buttons["Kaldır"].firstMatch.waitForExistence(timeout: 30))
        app.buttons["Kaldır"].firstMatch.tap()
        waitFor("Örnek veri")
    }

    func testBaglantiGuvenlikKoduVeSifreSaklama() throws {
        let (address, code, password) = try server()

        // Kod uyuşmazsa bağlanılmaz.
        openConnect()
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

    /// Set değişimi kaydedilince üç gün sonrası için bir bildirim kurulur; kapatınca kalkar.
    func testHatirlatmalarKurulur() throws {
        try connect()
        app.buttons["Bakım"].tap()
        tap(app.buttons["Hatırlatmaları aç"])
        // İzin penceresi iOS'undur; telefonun dilinde yazar.
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = system.alerts.buttons.matching(NSPredicate(format: "label IN %@", ["Allow", "İzin Ver"])).firstMatch
        // İzin daha önce verildiyse pencere çıkmaz; yavaş Mac'te geç de çıkabilir. Bu yüzden ikisi birlikte beklenir.
        let opened = element(containing: "kurulu hatırlatma: 0")
        var answered = false
        let deadline = Date().addingTimeInterval(120)
        while !opened.waitForExistence(timeout: 2), Date() < deadline {
            if !answered, allow.exists {
                allow.tap()
                answered = true
            }
        }
        if !opened.exists {
            // Pencere uygulamanın değil iOS'undur; bütün ekran kaydedilir.
            let screen = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
            screen.name = "hatirlatma-acilmadi"
            screen.lifetime = .keepAlways
            add(screen)
            XCTFail(answered ? "İzin verildi ama hatırlatmalar açılmadı" : "Hatırlatmalar açılmadı ve iOS izin penceresi hiç görünmedi")
        }
        tap(app.buttons["Değişim kaydet"])
        waitFor("Kaç gün kullanılacak?")
        write("3", in: app.textFields["Kaç gün kullanılacak?"])
        app.buttons["Kaydet"].tap()
        waitFor("kurulu hatırlatma: 1")
        waitFor("İnfüzyon seti değişim zamanı")
        for _ in 0..<20 where !app.buttons["Hatırlatmaları kapat"].isHittable { app.swipeDown() }
        screenshot("hatirlatmalar")
        app.buttons["Hatırlatmaları kapat"].tap()
        waitFor("Hatırlatmaları aç")
        app.buttons["Günlük"].tap()
        disconnect()
    }

    /// Bir hesap, iki çocuk: davet bağlantısıyla hesap açılır, ikinci günlüğe katılınır, doz adı yazan günlüğe gider.
    /// Sunucuyu ve davetleri cok-gunluk.py hazırlar; davetler bir kez kullanıldığı için her çalıştırmada yeniden çalıştırılır.
    func testCokGunluk() throws {
        let environment = ProcessInfo.processInfo.environment
        guard let first = environment["MANY_FIRST"].flatMap(URL.init(string:)), let second = environment["MANY_SECOND"].flatMap(URL.init(string:)) else {
            throw XCTSkip("Birden çok günlüklü sunucu yok")
        }
        app.open(first)
        waitFor("Ece için tutulan günlüğe")
        screenshot("davet")
        openAccount("teyze")
        waitFor("Günlük: Ece")

        app.open(second)
        waitFor("teyze hesabıyla katılacaksınız.")
        app.buttons["Katıl"].tap()
        waitFor("Günlük: Can")
        reopen()
        waitFor("Günlük: Can")
        app.buttons["Günlük"].tap()
        waitFor("Kişisel günlük, saat")
        screenshot("gunluk-can")

        app.buttons["Günlük değiştir"].tap()
        waitFor("Hesabım")
        screenshot("hesabim")
        row(containing: "Ece").tap()
        waitFor("Günlük: Ece")
        waitFor("Kişisel günlük, saat")
        app.buttons["Kayıt ekle"].tap()
        waitFor("Ne eklenecek?")
        tapInForm("İnsülin")
        write("2,5", in: app.textFields["Verilen doz (ünite)"])
        screenshot("ece-icin-kaydet")
        app.buttons["Ece için kaydet"].tap()
        waitFor("Elle girilen bolus, 2,5 ünite verildi.")

        app.buttons["Günlük değiştir"].tap()
        waitFor("Hesabım")
        // Yalnız "Can" aranırsa arkadaki "Canlı" sekmesi bulunur.
        row(containing: "Can, ").tap()
        waitFor("Günlük: Can")
        waitFor("Kişisel günlük, saat")
        XCTAssertFalse(element(containing: "2,5 ünite").exists, "Ece'nin dozu Can'ın günlüğünde")

        app.buttons["Günlük değiştir"].tap()
        tap(app.buttons["Bağlantıyı kaldır"])
        XCTAssertTrue(app.buttons["Kaldır"].firstMatch.waitForExistence(timeout: 30))
        app.buttons["Kaldır"].firstMatch.tap()
        waitFor("Örnek veri")
    }

    /// Davet sayfasında hesap açar ve kurtarma kodunu geçer.
    private func openAccount(_ login: String) {
        write(login, in: app.textFields["Kullanıcı adı"])
        write("uydurma parola 12", in: app.secureTextFields["Yeni şifre (en az 12 karakter)"])
        keepPassword()
        app.buttons["Hesap aç"].tap()
        waitFor("Kurtarma kodunuzu saklayın")
        XCTAssertTrue(app.staticTexts["kurtarma-kodu"].exists)
        // "Şifre kaydedilsin mi?" penceresi düğmeyi örtebilir; kod bir kez gösterildiği için uygulama kapatılmaz.
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for source in [app, system] {
            let later = source.buttons.matching(NSPredicate(format: "label IN %@", ["Not Now", "Şimdi Değil"])).firstMatch
            if later.waitForExistence(timeout: 5) { later.tap() }
        }
        app.buttons["Kaydettim, devam et"].tap()
    }

    /// Paketleri açık sunucuda yeni bir aile: ücretsizde kilitli olanlar paketi yazar, deneme başlayınca açılır.
    func testPaketler() throws {
        guard let invite = ProcessInfo.processInfo.environment["PLANS"].flatMap(URL.init(string:)) else { throw XCTSkip("Paketleri açık sunucu yok") }
        app.open(invite)
        waitFor("Kendi hesabınızı açıp")
        write("Baba", in: app.textFields["Adınız"])
        openAccount("baba")
        tap(app.buttons["Yeni günlük kur"])
        write("Ece", in: app.textFields["Günlük kimin için?"])
        app.buttons["Günlüğü kur"].tap()
        waitFor("Günlük: Ece")

        app.buttons["Rapor"].tap()
        waitFor("14 gün")
        XCTAssertFalse(app.buttons["Paketleri gör"].waitForExistence(timeout: 5), "14 günlük rapor ücretsizdir")
        app.buttons["30 gün"].tap()
        waitFor("30 ve 90 günlük raporlar Bireysel paketindedir")
        screenshot("paket-rapor")

        app.buttons["Ayarlar"].tap()
        let design = ProcessInfo.processInfo.environment["DESIGN"] == "damla" ? "Kadran. " : "Damla. "
        tap(row(containing: design))
        waitFor("Bütün tasarımlar Bireysel paketindedir")
        screenshot("paket-tasarim")
        app.buttons["Kapat"].firstMatch.tap()

        app.buttons["Hesabım"].tap()
        tap(row(containing: "Paketim"))
        waitFor("Hesabınızın paketi")
        screenshot("paketler")
        tap(app.buttons["Ücretsiz denemeyi başlat"])
        waitFor("Aile, deneme, ")
        screenshot("paket-deneme")
        app.buttons["Kapat"].firstMatch.tap()
        app.buttons["Vazgeç"].firstMatch.tap()
        app.buttons["14 gün"].tap()
        app.buttons["30 gün"].tap()
        XCTAssertFalse(app.buttons["Paketleri gör"].waitForExistence(timeout: 10), "Denemede 30 günlük rapor açıktır")
        screenshot("paket-rapor-acik")

        app.buttons["Hesabım"].tap()
        tap(app.buttons["Bağlantıyı kaldır"])
        XCTAssertTrue(app.buttons["Kaldır"].firstMatch.waitForExistence(timeout: 30))
        app.buttons["Kaldır"].firstMatch.tap()
        waitFor("Örnek veri")
    }

    /// Kartın kopyası giriş yapılmadan açılır; bağlantı kaldırılınca silinir.
    func testKartGirisYapmadanAcilir() throws {
        try connect()
        app.buttons["Bakım"].tap()
        let keep = app.buttons["İnternetsiz de açılsın"]
        XCTAssertTrue(keep.waitForExistence(timeout: 60))
        for _ in 0..<30 where !keep.isHittable || underBar(keep) { app.swipeUp() }
        keep.tap()
        waitFor("İnternetsiz kopyayı sil")
        app.buttons["Günlük"].tap()
        tap(app.buttons["Çıkış yap"])
        XCTAssertTrue(app.secureTextFields["Günlüğün şifresi"].waitForExistence(timeout: 15))
        reopen()
        app.buttons["Bakım"].tap()
        tap(app.buttons["Acil durum kartını aç"])
        waitFor("Son eşitleme")
        waitFor("Acil çağrı: 112")
        screenshot("internetsiz-kart")
        app.buttons["Kapat"].tap()
        app.buttons["Günlük"].tap()
        removeConnection()
        app.buttons["Bakım"].tap()
        // Yavaş Mac'te örnek sunucunun yanıtı 10 saniyelik süreyi aşabilir; kişinin yapacağı gibi bir kez yeniden denenir.
        let loaded = element(containing: "Yapılacaklar"), retry = app.buttons["Yeniden dene"]
        for _ in 0..<30 where !loaded.exists && !retry.exists { _ = loaded.waitForExistence(timeout: 2) }
        if retry.exists { retry.tap() }
        waitFor("Yapılacaklar")
        XCTAssertFalse(app.buttons["Acil durum kartını aç"].exists)
    }

    func testInsulinEklemeDuzeltmeVeSilme() throws {
        try connect()
        add("İnsülin")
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

        add("İnsülin")
        app.buttons["Uzun etkili"].tap()
        write("14", in: app.textFields["Verilen doz (ünite)"])
        screenshot("uzun-etkili")
        app.buttons["Kaydet"].tap()
        waitFor("Uzun etkili insülin, 14 ünite verildi.")
        tap(row(containing: "Uzun etkili insülin, 14 ünite"))
        tap(app.buttons["Düzelt veya sil"])
        XCTAssertTrue(app.buttons["Uzun etkili"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["Uzun etkili"].isSelected)
        tap(app.buttons["Kaydı sil"])
        XCTAssertTrue(app.buttons["Evet, sil"].firstMatch.waitForExistence(timeout: 15))
        app.buttons["Evet, sil"].firstMatch.tap()
        waitFor("Kayıt silindi.")
        disconnect()
    }

    func testOgunCanliSekmesindenEklenir() throws {
        try connect()
        app.buttons["Canlı"].tap()
        add("Öğün")
        write("22,5", in: app.textFields["Karbonhidrat (gram)"])
        write("Mercimek çorbası", in: app.textFields["Ne yendi?"])
        screenshot("kayit-formu")
        app.buttons["Kaydet"].tap()
        waitFor("Öğün: Mercimek çorbası, 22,5 g karbonhidrat.")
        screenshot("kisisel-gunluk")
        disconnect()
    }

    private func openEstimate() {
        app.buttons["Günlük"].tap()
        waitFor("Örnek veri")
        add("Öğün")
        let estimate = app.buttons["Yiyecek seç, karbonhidratı hesapla"]
        XCTAssertTrue(estimate.waitForExistence(timeout: 15))
        raiseAboveSubmit(estimate)
        estimate.tap()
        waitFor("Listeden yiyecek ekle")
    }

    /// Örnek kipte; kayıt eklenmez.
    func testListedenKarbonhidratTahmini() {
        openEstimate()
        write("pirinc", in: app.textFields["Listeden yiyecek ekle"])
        let rice = app.buttons["Pirinç pilavı: ekle"]
        XCTAssertTrue(rice.waitForExistence(timeout: 15))
        raiseAboveSubmit(rice)
        screenshot("yiyecek-arama")
        rice.tap()
        waitFor("≈ 7 g, 5–9 g arası olabilir")
        let change = app.buttons["Pirinç pilavı: miktarı değiştir"]
        raiseAboveSubmit(change)
        change.tap()
        tap(app.buttons["gram, tartıldı"])
        waitFor("Miktarı sayı olarak yazın.")
        write("200", in: app.textFields["Pirinç pilavı: miktar"])
        waitFor("56 g karbonhidrat")
        screenshot("yiyecek-miktar")
        app.buttons["Miktarı değiştir"].tap()
        waitFor("≈ 56 g, 48–64 g arası olabilir")

        // İkinci yiyecek başlıklardan bulunur, porsiyonu seçilip eklenir; toplam ikisinindir.
        let group = app.buttons["Ekmek ve hamur işi"]
        XCTAssertTrue(group.waitForExistence(timeout: 15))
        raiseAboveSubmit(group)
        group.tap()
        let bread = app.buttons["Çavdar ekmeği: miktar seç"]
        XCTAssertTrue(bread.waitForExistence(timeout: 15))
        raiseAboveSubmit(bread)
        screenshot("yiyecek-basliklar")
        bread.tap()
        tap(app.buttons["Artır"])
        tap(app.buttons["Artır"])
        waitFor("25 g karbonhidrat")
        app.buttons["Öğüne ekle"].tap()
        waitFor("≈ 81 g, 68–95 g arası olabilir")
        screenshot("yiyecek-ogun")
        app.buttons["Tahmini forma yaz"].tap()
        waitFor("Tahmin yazıldı: 68–95 g arası olabilir.")
        XCTAssertEqual(app.textFields["Karbonhidrat (gram)"].value as? String, "81")
        XCTAssertEqual(app.textFields["Ne yendi?"].value as? String, "Pirinç pilavı, Çavdar ekmeği")

        // Yeniden açılınca seçilenler durur.
        let again = app.buttons["Seçilen yiyecekleri düzelt"]
        XCTAssertTrue(again.waitForExistence(timeout: 15))
        raiseAboveSubmit(again)
        again.tap()
        let remove = app.buttons["Çavdar ekmeği: çıkar"]
        XCTAssertTrue(remove.waitForExistence(timeout: 15))
        raiseAboveSubmit(remove)
        remove.tap()
        waitFor("≈ 56 g, 48–64 g arası olabilir")
        app.buttons["Tahmini forma yaz"].tap()
        waitFor("Tahmin yazıldı: 48–64 g arası olabilir.")
        XCTAssertEqual(app.textFields["Ne yendi?"].value as? String, "Pirinç pilavı")
    }

    /// Etiket fotoğrafsız, elle doldurulur; onaylanan besin listeye girer ve silinir.
    func testEtikettenBesinKaydedilir() {
        openEstimate()
        let open = app.buttons["Paketli besinin etiketini oku"]
        raiseAboveSubmit(open)
        open.tap()
        waitFor("Besin etiketi")
        app.buttons["Etiketle karşılaştırdım, ekle"].tap()
        waitFor("Besinin adını yazın.")
        write("Deneme bisküvisi", in: app.textFields["Besinin adı"])
        write("15", in: app.textFields["Etiketteki karbonhidrat (g)"])
        let portion = app.buttons["Bir porsiyon için"]
        raiseAboveSubmit(portion)
        portion.tap()
        write("25", in: app.textFields["Bir porsiyon (g)"])
        waitFor("100 g içinde 60 g karbonhidrat eder.")
        screenshot("besin-etiketi")
        app.buttons["Etiketle karşılaştırdım, ekle"].tap()
        waitFor("≈ 15 g, 12–18 g arası olabilir")
        let remove = app.buttons["Deneme bisküvisi: listeden sil"]
        XCTAssertTrue(remove.waitForExistence(timeout: 15))
        raiseAboveSubmit(remove)
        screenshot("besinlerim")
        remove.tap()
        tap(app.buttons["Evet, sil"])
        XCTAssertTrue(remove.waitForNonExistence(timeout: 15))
    }

    /// Simülatörün örnek fotoğraflarından biri sunucuya gider; örnek kipte sonuç uydurmadır ve öyle yazar.
    func testFotograftanKarbonhidratTahmini() {
        openEstimate()
        tap(app.buttons["Galeriden seç"])
        let picture = app.images.matching(identifier: "PXGGridLayout-Info").firstMatch
        if !picture.waitForExistence(timeout: 40) {
            screenshot("galeri")
            XCTFail("Galeride fotoğraf yok: \(app.debugDescription)")
        }
        // Galeri ayrı bir süreçte çalışır; öğeleri dokunulabilir görünmeyebilir.
        picture.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        waitFor("Fotoğraf sonucu uydurmadır")
        screenshot("tahmin")
        app.buttons["Tahmini forma yaz"].tap()
        waitFor("Test verisi, gerçek öğün değil.")
        screenshot("tahmin-form")
    }

    /// Örnek kipte; açmadan önce neyin gittiği okunur. Örnek kayıtlarda keton olduğu için önce yalnız sabit kurallar geçerlidir;
    /// normal keton ölçümü eklenince uydurma yorum gelir. Eklenen ölçüm sonunda silinir.
    func testYapayZekaYorumuOnaylaAcilir() {
        app.buttons["Günlük"].tap()
        waitFor("Örnek veri")
        tap(app.buttons["Şimdi ne yapmalı?"])
        waitFor("Keton yükselmeye başlamış, şeker aralıkta")
        let info = app.buttons["Yapay zeka yorumu ekle (isteğe bağlı)"]
        XCTAssertTrue(info.waitForExistence(timeout: 30))
        tap(info)
        waitFor("Anthropic şirketinin Claude")
        screenshot("yapay-zeka-bilgi")
        tap(app.buttons["Kabul ediyorum, aç"])
        waitFor("Bu durumda yapay zekaya sorulmaz")
        // Uygulamanın kendi önerisi yerinde durur.
        XCTAssertTrue(element(containing: "Keton yükselmeye başlamış, şeker aralıkta").exists)
        XCTAssertTrue(element(containing: "ketonu yeniden ölçüp kaydedin").exists)
        XCTAssertFalse(element(containing: "bir şey yapmanız gerekmiyor").exists)
        XCTAssertFalse(app.buttons["Yeniden yorumla"].exists)
        screenshot("yapay-zeka")
        app.buttons["Kapat"].tap()

        app.buttons["Bakım"].tap()
        tap(app.buttons["Keton ekle"])
        write("0,1", in: app.textFields["Kandaki keton (mmol/L)"])
        app.buttons["Kaydet"].tap()
        waitFor("Keton normal")
        app.buttons["Günlük"].tap()
        tap(app.buttons["Şimdi ne yapmalı?"])
        waitFor("Uydurma yorum")
        waitFor("Bunu yapay zeka yazdı")
        XCTAssertTrue(element(containing: "bir şey yapmanız gerekmiyor").exists)
        XCTAssertTrue(element(containing: "Şeker aralıkta").exists)
        screenshot("yapay-zeka-yorum")
        // Yorum dururken de yeniden istenebilir.
        tap(app.buttons["Yeniden yorumla"])
        waitFor("Uydurma yorum")

        // Diğer testler kapalı ve örnek ketonla bulsun.
        tap(app.buttons["Ne gönderiliyor, nasıl kapatılır?"])
        tap(app.buttons["Yapay zekayı kapat"])
        XCTAssertTrue(info.waitForExistence(timeout: 30))
        app.buttons["Kapat"].tap()
        app.buttons["Bakım"].tap()
        tap(app.buttons["Ölçümü düzelt veya sil"])
        tap(app.buttons["Kaydı sil"])
        app.buttons["Evet, sil"].firstMatch.tap()
        waitFor("Keton yükselmeye başlamış")
    }

    /// Doz, kişinin girdiği değerlerden hesaplanır.
    func testKisininAyarlariylaDozHesabi() throws {
        try connect()
        add("Şeker")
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
        for label in ["0,5", "Hayır"] {
            raiseAboveSubmit(app.buttons[label])
            app.buttons[label].tap()
        }
        screenshot("ayarlar")
        app.buttons["Ayarları kaydet"].tap()
        write("60", in: app.textFields["Şimdi yiyeceğim karbonhidrat (gram)"])
        let complete = app.switches.matching(NSPredicate(format: "label CONTAINS %@", "hızlı etkili dozlar")).firstMatch
        raiseAboveSubmit(complete)
        complete.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
        XCTAssertEqual(complete.value as? String, "1")
        app.buttons["Hesapla"].tap()
        waitFor("Öğün: 60 g ÷ 10 = 6 ünite")
        screenshot("doz")
        // Onay tek bir hesap içindir.
        raiseAboveSubmit(complete)
        XCTAssertEqual(complete.value as? String, "0")
        let estimate = app.buttons["K/İ ve İDF'yi kayıtlardan hesapla"]
        raiseAboveSubmit(estimate)
        estimate.tap()
        // Birkaç kayıttan oran çıkmaz; nedeni yazılır.
        waitFor("Henüz hesaplanamayanlar")
        screenshot("oranlar")
        app.buttons["Geri"].tap()
        app.buttons["Kapat"].tap()
        waitFor("Kişisel günlük, saat")

        // Şeker düşükken 15 dakika sayacı çıkar; bildirim izni ilk başlatmada sorulur.
        add("Şeker")
        write("62", in: app.textFields["Parmak ucu şekeri (mg/dL)"])
        app.buttons["Kaydet"].tap()
        waitFor("Kaydedildi")
        tap(app.buttons["Şimdi ne yapmalı?"])
        waitFor("15 dakika sayacı")
        tap(app.buttons["Şeker verdim, sayacı başlat"])
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = system.alerts.buttons.matching(NSPredicate(format: "label IN %@", ["Allow", "İzin Ver"])).firstMatch
        if allow.waitForExistence(timeout: 10) { allow.tap() }
        waitFor("Sayaç çalışıyor")
        screenshot("sayac")
        tap(app.buttons["Sayacı durdur"])
        waitFor("Hızlı şekeri verince başlatın")
        app.buttons["Kapat"].tap()
        waitFor("Kişisel günlük, saat")
        disconnect()
    }

    /// Sahip görevi üstlenip kısmi doz bildirir; davet ettiği okul görevlisi yalnız kendisine açılanı görür.
    func testPaylasimVeBakimDevri() throws {
        try connect()
        app.buttons["Bakım"].tap()
        tap(row(containing: "Kim ilgileniyor?"))
        tap(app.buttons["Görev ekle"])
        write("Öğle dozu", in: app.textFields["Ne yapılacak?"])
        app.buttons["Kaydet"].tap()
        waitFor("Görev eklendi.")
        tap(row(containing: "Öğle dozu"))
        tap(app.buttons["Ben ilgileniyorum"])
        tap(app.buttons["Sonucu bildir"])
        tapInForm("Kısmen")
        waitFor("Bildirim insülin toplamını değiştirmez")
        screenshot("gorev-bildir")
        app.buttons["Bildir"].tap()
        waitFor("Bildirildi.")
        waitFor("insülin toplamına girmedi")
        screenshot("gorev")
        app.buttons["Kapat"].tap()

        app.buttons["Günlük"].tap()
        tap(row(containing: "Kişiler, izinler ve erişim geçmişi"))
        tap(app.buttons["Kişi ekle"])
        tap(app.buttons["Okul"])
        write("Deneme Okulu", in: app.textFields["Ad (girişte kullanacak)"])
        app.buttons["Önizle"].tap()
        waitFor("Deneme Okulu ne görecek?")
        screenshot("paylasim-onizleme")
        app.buttons["Kaydet ve davet kodu al"].tap()
        let shown = app.staticTexts["davet-kodu"]
        XCTAssertTrue(shown.waitForExistence(timeout: 60), "Davet kodu görünmedi")
        let invite = shown.label
        app.buttons["Tamam"].tap()
        waitFor("Davet bekliyor")
        app.buttons["Kapat"].tap()

        tap(app.buttons["Çıkış yap"])
        XCTAssertTrue(app.buttons["Davet kodum var"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["Ayarlar"].isHittable, "Girişten önce ayarlara ulaşılamıyor")
        XCTAssertFalse(app.buttons["Sesli komut"].exists)
        raiseAboveSubmit(app.buttons["Davet kodum var"])
        app.buttons["Davet kodum var"].tap()
        write(invite, in: app.textFields["Davet kodu"])
        turnOn("Şifreyi göster")
        let password = app.textFields["Yeni şifre (en az 12 karakter)"]
        write("uzun deneme sifresi", in: password)
        XCTAssertEqual(password.value as? String, "uzun deneme sifresi")
        screenshot("katil")
        keepPassword()
        app.buttons["Katıl"].tap()
        waitFor("sizinle paylaşılmıyor")
        reopen()
        waitFor("Deneme Okulu olarak girdiniz")
        screenshot("paylasim-kisitli")
        XCTAssertFalse(app.buttons["Kayıt ekle"].exists)
        XCTAssertFalse(app.buttons["Rapor"].exists)
        disconnect()
    }

    /// Canlı kaynaktaki ölçümler ve insülin kayıtları günlüğe kendiliğinden aktarılır. Aktarılan insülin doz hesabını
    /// değiştireceği için bu test (ada göre) en son çalışır.
    func testVerilerGunlugeAktarilir() throws {
        try connect()
        app.buttons["Canlı"].tap()
        tap(app.buttons["Sensörü bağla"])
        tap(row(containing: "Nightscout"))
        write("ornek.example", in: app.textFields["Site adresi (https://…)"])
        write("dogru", in: app.secureTextFields["Erişim anahtarı (gerekiyorsa)"])
        tap(app.buttons["Bağlan"])
        waitFor("141 mg/dL")
        reopen()
        app.buttons["Canlı"].tap()
        waitFor("141 mg/dL")
        let saving = app.switches["Verileri kişisel günlüğe kaydet"].firstMatch
        waitFor("Son kayıt ")
        for _ in 0..<20 where !saving.isHittable || underBar(saving) { app.swipeUp(velocity: .slow) }
        XCTAssertEqual(saving.value as? String, "1")
        screenshot("gunluge-kaydet")

        // Günlüğe bağlı kişi, şekeri izleyen diğerlerine haber verebilir.
        reopen()
        app.buttons["Canlı"].tap()
        waitFor("141 mg/dL")
        tap(app.buttons["Bakabilir misiniz?"])
        waitFor("Yardım istediniz")
        tap(app.buttons["Ben ilgileniyorum"])
        waitFor("İlgilendiğinizi haber verdiniz")
        screenshot("kim-ilgileniyor")
        tap(app.buttons["Haberi geri al"])
        waitFor("Şeker düştüğünde ilgilendiğinizi buradan yazın")

        reopen()
        app.buttons["Günlük"].tap()
        waitFor("Kişisel günlük, saat")
        waitFor("Otomatik mikrobolus")
        waitFor("Şeker otomatik kaydediliyor")
        screenshot("aktarilan-insulin")
        app.buttons["Canlı"].tap()
        tap(row(containing: "Kaynağı değiştir"))
        XCTAssertTrue(app.buttons["Bağlantıyı kes"].waitForExistence(timeout: 15))
        raiseAboveSubmit(app.buttons["Bağlantıyı kes"])
        app.buttons["Bağlantıyı kes"].tap()
        app.buttons["Kes ve girişi sil"].firstMatch.tap()
        waitFor("Sensör bağlı değil")
        app.buttons["Günlük"].tap()
        disconnect()
    }
}
