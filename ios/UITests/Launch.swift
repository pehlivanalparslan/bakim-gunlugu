import XCTest

extension XCUIApplication {
    /// iOS'un kendi metinleri de Türkçe gelir. İngilizce simülatörde XCTest ekranı belirgin biçimde yavaş okur:
    /// aynı test 215 yerine 170 saniye sürdü. Uygulamanın kendi dil seçimini değiştirmez.
    static func turkish() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(tr)"]
        return app
    }
}
