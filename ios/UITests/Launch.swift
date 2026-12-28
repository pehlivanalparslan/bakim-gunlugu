import XCTest

extension XCUIApplication {
    /// iOS'un kendi metinleri de Türkçe gelir. İngilizce simülatörde XCTest ekranı belirgin biçimde yavaş okur:
    /// aynı test 215 yerine 170 saniye sürdü. Uygulamanın kendi dil seçimini değiştirmez.
    static func turkish() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(tr)"]
        // Aynı testler her tasarımda çalıştırılabilir: TEST_RUNNER_DESIGN=kadran xcodebuild test …
        if let design = ProcessInfo.processInfo.environment["DESIGN"] { app.launchEnvironment["DESIGN"] = design }
        return app.guideSeen(true)
    }

    /// Testler ilk açılış rehberi görülmüş gibi başlar; rehberin kendi testi `false` verir.
    @discardableResult
    func guideSeen(_ seen: Bool) -> XCUIApplication {
        launchArguments += ["-rehber-goruldu", seen ? "YES" : "NO"]
        return self
    }

    /// `text` ekranın üst yarısına gelene kadar kaydırır. Üst bölüm geçilmiş olur; koyu yazıların arkasında onun koyu rengi değil,
    /// sayfanın açık zemini görünmelidir. Ekran resminde sayfanın kenar boşluğuna bakılır. Simülatör açık temada olmalıdır.
    @MainActor
    func checkScrolledBackground(at text: String, file: StaticString = #filePath, line: UInt = #line) {
        let mark = staticTexts[text].firstMatch, height = windows.firstMatch.frame.height
        for _ in 0..<20 where !mark.exists || mark.frame.minY > height * 0.4 { swipeUp(velocity: .slow) }
        XCTAssertTrue(mark.exists && mark.frame.minY <= height * 0.4, "Kaydırılamadı: \(text)", file: file, line: line)
        sleep(1)
        guard let image = XCUIScreen.main.screenshot().image.cgImage else { return XCTFail("Ekran resmi okunamadı", file: file, line: line) }
        for place in [0.18, 0.27, 0.36, 0.45] {
            let color = image.color(x: 0.01, y: place)
            XCTAssertGreaterThan(color.reduce(0, +) / 3, 150, "Zemin koyu kaldı, ekranın \(place) yüksekliğinde: \(color)", file: file, line: line)
        }
    }
}

private extension CGImage {
    /// Verilen yerdeki (0...1) noktanın kırmızı, yeşil ve mavisi.
    func color(x: Double, y: Double) -> [Int] {
        var pixel = [UInt8](repeating: 0, count: 4)
        let spot = cropping(to: CGRect(x: Int(Double(width) * x), y: Int(Double(height) * y), width: 1, height: 1))
        let context = CGContext(data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        if let spot { context?.draw(spot, in: CGRect(x: 0, y: 0, width: 1, height: 1)) }
        return pixel.prefix(3).map(Int.init)
    }
}
