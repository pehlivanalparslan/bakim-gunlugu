import XCTest

/// Arka uç localhost:8080 üzerinde sentetik veriyle çalışıyor olmalı.
@MainActor
final class DailyScreenUITests: XCTestCase {
    private var app = XCUIApplication()

    override func setUp() async throws {
        continueAfterFailure = false
        app = .turkish()
        app.launch()
        let today = element(containing: "Bugün, 23 Aralık 2026")
        let retry = app.buttons["Yeniden dene"]
        // Soğuk simülatörde ilk istek 10 saniyelik süreyi aşabilir; kişinin yapacağı gibi bir kez yeniden denenir.
        for _ in 0..<60 where !today.exists && !retry.exists { _ = today.waitForExistence(timeout: 2) }
        if retry.exists { retry.tap() }
        XCTAssertTrue(today.waitForExistence(timeout: 60), app.debugDescription.replacingOccurrences(of: "\n", with: " | "))
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    /// Liste tembel yüklendiği için öğe görünene kadar yavaşça kaydırılır.
    @discardableResult
    private func reveal(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        let bar = app.buttons["Kayıt ekle"]
        for _ in 0..<40 {
            // Alt çubuğun altında kalan öğeye dokunmak çubuğa basar.
            if element.exists && element.isHittable && !(bar.isHittable && element.frame.midY > bar.frame.minY) { return element }
            app.swipeUp(velocity: .slow)
        }
        XCTFail("Öğe bulunamadı: \(element)", file: file, line: line)
        return element
    }

    private func screenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func row(_ start: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch
    }

    /// Ekranda oluşmuş zaman çizelgesi satırlarının okunan metinleri ("13:50, …").
    private func visibleRows() -> [String] {
        app.buttons.matching(NSPredicate(format: "label MATCHES %@", "^[0-9]{2}:[0-9]{2}, .*"))
            .allElementsBoundByIndex.map(\.label)
    }

    func testOncekiGuneGidipGeriDonme() {
        screenshot("gunluk-bugun")
        app.buttons["Önceki gün"].tap()
        XCTAssertTrue(element(containing: "22 Aralık 2026, Salı").waitForExistence(timeout: 15))
        screenshot("gunluk-dun")
        // Saat satırı alt çubuğun arkasında açılır; altındaki açıklama görününce resmi alınır.
        let note = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "genel aralıktır")).firstMatch
        reveal(note)
        screenshot("gunluk-dun-saatler")
        for _ in 0..<20 where !app.buttons["Sonraki gün"].isHittable { app.swipeDown() }
        app.buttons["Sonraki gün"].tap()
        XCTAssertTrue(element(containing: "Bugün, 23 Aralık 2026").waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["Sonraki gün"].isEnabled)
        reveal(note)
        screenshot("gunluk-bugun-saatler")
    }

    func testRapor() {
        app.buttons["Rapor"].tap()
        XCTAssertTrue(element(containing: "Hedef aralıkta geçen süre").waitForExistence(timeout: 20))
        screenshot("rapor")
        reveal(element(containing: "Günün saatlerine göre"))
        app.swipeUp(velocity: .slow)
        screenshot("rapor-grafik")
        for _ in 0..<20 where !app.buttons["7 gün"].isHittable { app.swipeDown() }
        app.buttons["7 gün"].tap()
        XCTAssertTrue(element(containing: "Son 7 güne göre").waitForExistence(timeout: 20))
    }

    func testOgunSonuclari() {
        app.buttons["Rapor"].tap()
        XCTAssertTrue(app.buttons["Öğünler"].waitForExistence(timeout: 20))
        app.buttons["Öğünler"].tap()
        XCTAssertTrue(element(containing: "Bolusu ne zaman yaptınız?").waitForExistence(timeout: 20))
        reveal(element(containing: "Menemen"))
        screenshot("ogun-sonuclari")
        for _ in 0..<20 where !app.buttons["En çok yükselten"].isHittable { app.swipeDown() }
        app.buttons["En çok yükselten"].tap()
        // Son 14 günün en yüksek yükselişi başa gelir; süresi dolmayan öğün sıralamaya girmez.
        XCTAssertTrue(element(containing: "+114 mg/dL").waitForExistence(timeout: 20))
        XCTAssertFalse(element(containing: "Başlangıç 174 mg/dL").exists)
    }

    func testUykuVeRandevuOzeti() {
        app.buttons["Rapor"].tap()
        XCTAssertTrue(app.buttons["Uyku"].waitForExistence(timeout: 20))
        app.buttons["Uyku"].tap()
        XCTAssertTrue(element(containing: "Uykuda ve uyanıkken").waitForExistence(timeout: 20))
        screenshot("rapor-uyku")
        app.buttons["Randevu"].tap()
        XCTAssertTrue(element(containing: "Yüzme günlerinde bazalı azaltalım mı?").waitForExistence(timeout: 20))
        // Rapor ve sigorta belgeleri özete kendiliğinden girmez.
        XCTAssertFalse(element(containing: "ÇÖZGER").exists)
        screenshot("rapor-randevu")
        reveal(app.buttons["Metni paylaş"])
    }

    func testDortFiltre() {
        // Filtreler ekranın üst kısmına alınır; altlarında satırlar görünsün.
        let picker = reveal(app.buttons["İnsülin"])
        let top = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25))
        picker.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: top, withVelocity: .slow, thenHoldForDuration: 0.2)
        for (filter, words) in [("Şeker", ["Parmak ucu"]), ("Öğün", ["Öğün:"]), ("İnsülin", ["olus"]), ("Tümü", [", "])] {
            let button = app.buttons[filter]
            XCTAssertTrue(button.isHittable, "\(filter) düğmesine dokunulamıyor")
            button.tap()
            XCTAssertTrue(button.isSelected, "\(filter) seçili değil")
            let rows = visibleRows()
            XCTAssertFalse(rows.isEmpty, "\(filter) için satır yok")
            for text in rows {
                XCTAssertTrue(words.contains { text.contains($0) }, "\(filter) filtresinde beklenmeyen satır: \(text)")
            }
        }
    }

    func testBazalVeSensorGruplariAcilir() {
        reveal(row("Sensör ölçümleri, ")).tap()
        let hour = app.buttons.matching(NSPredicate(format: "label MATCHES %@", "^[0-9]{2}:00, Sensör.*")).firstMatch
        XCTAssertTrue(hour.waitForExistence(timeout: 10))
        reveal(row("Bazal dilimleri, ")).tap()
        let slice = app.buttons.matching(NSPredicate(format: "label MATCHES %@", "^[0-9]{2}:[0-9]{2}, Bazal.*")).firstMatch
        XCTAssertTrue(slice.waitForExistence(timeout: 10))
        reveal(slice).tap()
        XCTAssertTrue(element(containing: "Bazal hız").waitForExistence(timeout: 10))
    }

    func testKayitAcmaVeKapatma() {
        reveal(app.buttons["İnsülin"]).tap()
        reveal(row("07:50, Pompa bolusu")).tap()
        XCTAssertTrue(element(containing: "pump-3100").waitForExistence(timeout: 10))
        // Eşleşen kopya listenin sonundadır.
        reveal(element(containing: "loop-3100"))
        app.buttons["Kapat"].tap()
        XCTAssertTrue(app.buttons["Kapat"].waitForNonExistence(timeout: 10))
    }

    func testBekleyenBolusToplamaGirmez() {
        reveal(element(containing: "14,55 ünite"))
        screenshot("gunluk-insulin")
        let pending = reveal(row("13:50, Pompa bolusu"))
        screenshot("gunluk-kayitlar")
        XCTAssertTrue(pending.label.contains("3 ünite istendi"))
        XCTAssertTrue(pending.label.contains("Toplama katılmadı"))
    }

    func testOlasiKopyayiAyriDozOlarakOnaylama() {
        app.buttons["Önceki gün"].tap()
        XCTAssertTrue(element(containing: "22 Aralık 2026, Salı").waitForExistence(timeout: 15))
        reveal(element(containing: "30,3 ünite"))
        reveal(app.buttons["İnsülin"]).tap()
        reveal(row("19:06, Elle girilen bolus")).tap()
        let confirm = app.buttons["Ayrı doz olarak onayla"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 10))
        screenshot("olasi-kopya")
        reveal(confirm).tap()
        // Kapanmakta olan pencerede de aynı toplam yazar; günlük ekranına dönülmesi beklenir.
        XCTAssertTrue(app.buttons["Kapat"].waitForNonExistence(timeout: 15))
        XCTAssertTrue(element(containing: "22 Aralık 2026, Salı").waitForExistence(timeout: 15))
        reveal(element(containing: "32,3 ünite"))

        // Diğer testler ve yeniden çalıştırma için onay geri alınır.
        let confirmed = reveal(row("19:06, Elle girilen bolus"))
        XCTAssertTrue(confirmed.label.contains("Ayrı doz olarak onaylandı"))
        confirmed.tap()
        reveal(app.buttons["Onayı geri al"]).tap()
        XCTAssertTrue(app.buttons["Kapat"].waitForNonExistence(timeout: 15))
        XCTAssertTrue(element(containing: "22 Aralık 2026, Salı").waitForExistence(timeout: 15))
        reveal(element(containing: "30,3 ünite"))
    }

    private func command(_ text: String) {
        app.buttons["Sesli komut"].tap()
        let field = app.textFields["Söylenen veya yazılan komut"]
        XCTAssertTrue(field.waitForExistence(timeout: 15))
        field.tap()
        field.typeText(text)
        app.buttons["Uygula"].tap()
    }

    /// Seçim hemen uygulanır, uygulama yeniden açılınca korunur ve günün kayıtlarını değiştirmez.
    func testKaydirincaUstBolumunRengiArkadaKalmaz() {
        app.checkScrolledBackground(at: "Teyitli insülin")
        screenshot("gunluk-kaydirilmis")
    }

    func testTasarimSecimi() {
        // Zorlanan tasarım kayıtlı seçimin önüne geçer; burada kişinin seçimi denenir.
        if app.launchEnvironment.removeValue(forKey: "DESIGN") != nil {
            app.terminate()
            app.launch()
            XCTAssertTrue(element(containing: "Bugün, 23 Aralık 2026").waitForExistence(timeout: 90))
        }
        func option(_ name: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name + ".")).firstMatch }
        func choose(_ name: String) {
            app.buttons["Ayarlar"].tap()
            XCTAssertTrue(option(name).waitForExistence(timeout: 15))
            option(name).tap()
            XCTAssertTrue(option(name).isSelected)
            screenshot("tasarim-\(name)-ayarlar")
            app.buttons["Kapat"].tap()
            XCTAssertTrue(app.buttons["Kapat"].waitForNonExistence(timeout: 15))
        }
        addTeardownBlock { @MainActor in
            let app = XCUIApplication.turkish()
            app.launchEnvironment["DESIGN"] = nil
            app.launch()
            app.buttons["Ayarlar"].tap()
            app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Ufuk.")).firstMatch.tap()
        }
        for name in ["Kadran", "Damla"] {
            choose(name)
            XCTAssertTrue(element(containing: "Bugün, 23 Aralık 2026").exists)
            screenshot("tasarim-\(name)-gunluk")
        }
        app.terminate()
        app.launch()
        XCTAssertTrue(element(containing: "Bugün, 23 Aralık 2026").waitForExistence(timeout: 90))
        app.buttons["Ayarlar"].tap()
        XCTAssertTrue(option("Damla").waitForExistence(timeout: 15))
        XCTAssertTrue(option("Damla").isSelected)
        app.buttons["Kapat"].tap()
        XCTAssertTrue(app.buttons["Kapat"].waitForNonExistence(timeout: 15))
        choose("Ufuk")
    }

    func testSesliKomutVeErisilebilirlik() {
        // Mikrofon kapalıdır, seçimler saklanmaz.
        app.terminate()
        app.launchEnvironment["VOICE_TEST"] = "1"
        app.launch()
        XCTAssertTrue(element(containing: "Bugün, 23 Aralık 2026").waitForExistence(timeout: 90))

        // Komut formu doldurur, kaydetmez.
        command("20 dakika önce 4 ünite insülin yaptım")
        XCTAssertTrue(element(containing: "Henüz kaydedilmedi").waitForExistence(timeout: 15))
        XCTAssertEqual(app.textFields["Verilen doz (ünite)"].value as? String, "4")
        screenshot("ses-form")
        app.buttons["Vazgeç"].tap()
        XCTAssertTrue(app.buttons["Vazgeç"].waitForNonExistence(timeout: 15))

        command("5 ünite yapacaktım")
        XCTAssertTrue(element(containing: "kayıt açılmadı").waitForExistence(timeout: 15))
        XCTAssertFalse(app.textFields["Verilen doz (ünite)"].exists)
        app.buttons["Kapat"].tap()
        XCTAssertTrue(app.buttons["Kapat"].waitForNonExistence(timeout: 15))

        command("şekerim kaç")
        XCTAssertTrue(element(containing: "Son şeker 176 mg/dL, sensör, saat 13:55").waitForExistence(timeout: 15))
        screenshot("sesli-komut")
        app.buttons["Kapat"].tap()
        XCTAssertTrue(app.buttons["Kapat"].waitForNonExistence(timeout: 15))

        command("ayarları aç")
        XCTAssertTrue(app.buttons["Kapat"].waitForExistence(timeout: 15))
        // Erişilebilirlik, tasarım seçiminin altında kalır; görünene kadar kaydırılır.
        for name in ["Yüksek karşıtlık", "Büyük düğmeler"] {
            let toggle = app.switches.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
            for _ in 0..<8 where !toggle.exists || !toggle.isHittable || toggle.frame.maxY > app.frame.maxY - 40 { app.swipeUp(velocity: .slow) }
            toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
            XCTAssertEqual(toggle.value as? String, "1")
        }
        screenshot("erisilebilirlik")
        let large = app.buttons["Büyük"]
        for _ in 0..<5 where !large.exists || !large.isHittable { app.swipeDown(velocity: .slow) }
        XCTAssertTrue(app.buttons["Daha büyük"].exists)
        large.tap()
        for _ in 0..<5 where !app.buttons["Kapat"].isHittable { app.swipeDown() }
        app.buttons["Kapat"].tap()
        XCTAssertTrue(app.buttons["Kapat"].waitForNonExistence(timeout: 15))
        XCTAssertGreaterThan(app.buttons["Önceki gün"].frame.height, 50)
        screenshot("yuksek-karsitlik")
    }
}
