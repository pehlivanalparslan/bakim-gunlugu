import Foundation
import Testing
@testable import BakimCore

private let sample: NewsView = {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/news.json").standardized
    return try! JSONDecoder().decode(NewsView.self, from: Data(contentsOf: file))
}()

@Suite struct NewsTests {
    @Test func basliginAltindaKaynakTarihVeDilYazar() {
        #expect(sample.items.first?.about == "Örnek Gazete · 23 Aralık 11:00 · Türkçe")
        #expect(sample.items("research").first?.about == "Sample Journal · 22 Aralık")
        #expect(sample.items("post").first?.about == "Örnek hesap · 22 Aralık · Türkçe · video")
    }

    @Test func dillerTurkceBastaSiralanirVeListeyiSuzer() {
        #expect(sample.languages("world") == ["tr", "de", "en"])
        #expect(sample.items("world", lang: "de").count == 1)
        #expect(sample.items("world").count == 4)
    }

    @Test func herKonuVeBaglantininAdiVardir() {
        #expect(!sample.creators.isEmpty)
        for creator in sample.creators {
            #expect(creator.about.components(separatedBy: " · ").count == creator.topics.count + 1)
            #expect(!creator.links.contains { $0.label == "Bağlantı" || URL(string: $0.url)?.scheme != "https" })
        }
    }
}
