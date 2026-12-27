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
}
