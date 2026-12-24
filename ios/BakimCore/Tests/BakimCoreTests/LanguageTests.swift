import Foundation
import XCTest
@testable import BakimCore

/// Dil bütün süreçte ortaktır. XCTest, aynı anda çalışan swift-testing sınamalarından ayrı bir turda koşar.
final class LanguageTests: XCTestCase {
    private let folder = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../../../../contract/i18n")

    override func tearDown() { Language.use(nil, at: nil) }

    private func use(_ code: String) {
        Language.use(Language.choices(at: folder.appending(path: "languages.json")).first { $0.code == code },
                     at: folder.appending(path: "\(code).json"))
    }

    func testChoiceChangesTextDecimalMarkAndServerLanguage() {
        XCTAssertEqual([Language.code, Language.decimal, tr("Dil")], ["tr", ",", "Dil"])
        XCTAssertNil(Language.header)
        use("en")
        XCTAssertEqual([Language.code, Language.decimal, tr("Dil"), Language.header], ["en", ".", "Language", "en"])
        use("xx")
        XCTAssertEqual(Language.code, "tr")
    }

    func testMissingTranslationStaysWhollyTurkish() {
        use("en")
        XCTAssertEqual(tr("Çevrilmemiş {0} metin, {1}", 3, "{0}"), "Çevrilmemiş 3 metin, {0}")
        XCTAssertEqual([1, 2].map { tr("{0} {0|reading|readings}", $0) }, ["1 reading", "2 readings"])
    }

    /// Dosya bulunamazsa uygulama Türkçe açılır.
    func testMissingFileFallsBackToTurkish() {
        XCTAssertEqual(Language.choices(at: nil).map(\.code), ["tr"])
        Language.use(LanguageChoice(code: "en", name: "English", decimal: "."), at: nil)
        XCTAssertEqual(Language.code, "tr")
    }
}
