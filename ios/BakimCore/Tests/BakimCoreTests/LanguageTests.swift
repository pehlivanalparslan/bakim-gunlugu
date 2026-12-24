import Foundation
import Observation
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

    /// Metni okuyan ekran, dil değişince kendiliğinden yeniden çizilir.
    func testReadersAreToldWhenTheLanguageChanges() {
        let told = expectation(description: "haber")
        XCTAssertEqual(withObservationTracking { tr("Dil") } onChange: { told.fulfill() }, "Dil")
        use("en")
        wait(for: [told], timeout: 1)
        XCTAssertEqual(tr("Dil"), "Language")
    }

    /// Virgül İngilizcede binlik ayırıcıdır; 1,500 yazan kişinin 1,5 yazmış sayılması doz hatası olur.
    func testBothMarksAreDecimalAndThousandsAreRefused() {
        for code in ["tr", "en"] {
            use(code)
            XCTAssertEqual(["2,5", " 2.5 ", "45", "0,125"].map { parseNumber($0) }, [2.5, 2.5, 45, 0.125])
            XCTAssertEqual(parseNumber("1.253", decimals: 3), 1.253)
            for bad in ["", "2,", ",5", "-1", "1e2", "1.000,5", "1,500", "1.500", "12,000"] { XCTAssertNil(parseNumber(bad), bad) }
        }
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
