import Foundation
import Testing
@testable import BakimCore

private let contract = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../../../../contract")
private let now = date("2026-12-23T14:00:00+03:00")

private struct Case: Decodable {
    let text, kind: String
    var type, delivery, name, time, what, to, why: String?
    var amount: Decimal?
    var minutesAgo: Int?
    var unsure: [String]?

    var expected: VoiceCommand? {
        switch kind {
        case "entry": .entry(SpokenEntry(type: EntryType(rawValue: type!)!, amount: amount, name: name, minutesAgo: minutesAgo, time: time,
                                         unsure: (unsure ?? []).map { Unsure(rawValue: $0)! }, isLongActing: delivery.map { $0 == longActing }))
        case "add": AddKind(rawValue: what!).map(VoiceCommand.add)
        case "ask": VoiceCommand.Question(rawValue: what!).map(VoiceCommand.ask)
        case "go": VoiceCommand.Place(rawValue: to!).map(VoiceCommand.go)
        case "refused": VoiceCommand.Refusal(rawValue: why!).map(VoiceCommand.refused)
        case "help": .help
        case "unknown": .unknown
        default: nil
        }
    }
}

@Test(arguments: ["voice-cases.json", "voice-cases-en.json"]) func ortakOrneklerWebdekiGibiAnlasilir(file: String) throws {
    let cases = try JSONDecoder().decode([Case].self, from: Data(contentsOf: contract.appending(path: file)))
    let phrasebook = try file.contains("-en") ? #require(Phrasebook(at: contract.appending(path: "voice-en.json"))) : nil
    #expect(cases.count > 100)
    for one in cases {
        let expected = try #require(one.expected)
        #expect(understand(one.text, phrasebook) == expected, "\(one.text)")
    }
}

private func said(_ text: String) throws -> SpokenEntry {
    guard case .entry(let entry) = understand(text) else { throw InvalidEntry(message: text) }
    return entry
}

@Test func soylenenKayitFormuDoldurur() throws {
    func draft(_ text: String) throws -> EntryDraft {
        var draft = EntryDraft(day: "2026-12-22", now: now)
        (draft.carbs, draft.units) = ("80", "9")
        draft.fill(try said(text), now: now)
        return draft
    }
    let insulin = try draft("20 dakika önce 4 buçuk ünite yaptım")
    #expect(insulin.type == .insulin)
    #expect([insulin.date, insulin.time, insulin.units, insulin.carbs, insulin.glucose] == ["2026-12-23", "13:40", "4,5", "", ""])
    #expect(try draft("saat 8'de 3 ünite yaptım").time == nil)
    #expect(try draft("saat 23:30'da 3 ünite yaptım").time == nil)
    #expect(try draft("15 saat önce 3 ünite yaptım").date == "2026-12-22")
}

@Test(arguments: [("4 ünite yaptım", false), ("Novorapid 4 ünite", false), ("Lantus 14 ünite", true)])
func formdaSeciliInsulinTuruSoylenenDozaGecmez(text: String, expected: Bool) throws {
    var draft = EntryDraft(day: "2026-12-22", now: now)
    draft.isLongActing = !expected
    draft.fill(try said(text), now: now)
    #expect(draft.isLongActing == expected)
}

@Test func anlasilanKaydedilmedigiyleSoylenir() throws {
    func read(_ text: String) throws -> String { try said(text).readBack(now: now) }
    #expect(try read("4 ünite yaptım") == "Anlaşılan: Hızlı etkili insülin, 4 ünite, saat 14:00. Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin. Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.")
    #expect(try read("Lantus 14 ünite") == "Anlaşılan: Uzun etkili insülin, 14 ünite, saat 14:00. Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.")
    #expect(try read("200 gram pilav yedim") == "Anlaşılan: Öğün, 200 gram pilav, saat 14:00. Söylenen gram yiyeceğin ağırlığı olabilir, karbonhidrat boş bırakıldı. Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.")
    #expect(try read("saat 23:30'da 3 ünite yaptım") == "Anlaşılan: Hızlı etkili insülin, 3 ünite. Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin. Söylenen saat henüz gelmedi, boş bırakıldı. Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.")
}

@Test func yanitlarSaatiyleSoylenir() throws {
    let view = try parseDay(Data(contentsOf: contract.appending(path: "expected/day-2026-12-23.json")))
    #expect(answer(.glucose, view) == "Son şeker 176 mg/dL, sensör, saat 13:55, 5 dakika önce.")
    #expect(answer(.carbs, view) == "Bugün 3 öğün kaydı var. Yazılan karbonhidrat 105 gram. 1 öğünün miktarı yazılmadı.")
    #expect(answer(.insulin, view).hasSuffix("Bugünkü teyitli insülin 14,55 ünite. Toplamda eksik var; ayrıntısı günlükte."))
    let old = GlucoseReading(time: now.addingTimeInterval(-25 * 60), mgdl: 90, trend: nil)
    #expect(liveAnswer(old, now: now).hasSuffix("25 dakika önce. Güncel değil."))
}
