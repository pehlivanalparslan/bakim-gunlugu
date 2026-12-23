import Foundation
import Testing
@testable import BakimCore

private func day(_ d: String) throws -> DayView {
    let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        .appendingPathComponent("../../../../contract/expected/day-\(d).json").standardized
    return try parseDay(Data(contentsOf: root))
}

@Test func bekleyenBolusGorunurAmaToplamaGirmez() throws {
    let today = try day("2026-12-23")
    #expect(formatUnits(today.summary.total) == "14,55 ünite")
    let row = try #require(toItems(today.events, .insulin).map(\.row).first { $0.time == "13:50" })
    #expect(row.value == "3 ünite istendi")
    #expect(row.status == "Başlatıldı, teyit bekliyor. Toplama katılmadı")
}

@Test func dortFiltre() throws {
    let events = try day("2026-12-23").events
    #expect(Filter.allCases.map { toItems(events, $0).count } == [39, 15, 3, 21])
}

@Test func kayitsizGundeToplamYoktur() throws {
    #expect(try day("2026-12-20").summary.total == nil)
}

@Test func ayrintidaKopyaVeIkiAyriZaman() throws {
    let event = try #require(try day("2026-12-23").events.first { $0.id == "pump-3100" })
    let fields = detailFields(event)
    #expect(fields.contains { $0.label == "Uygulama zamanı" && $0.value == "23 Aralık 07:50" })
    #expect(fields.contains { $0.label == "Sisteme ulaştı" && $0.value == "23 Aralık 07:53" })
    #expect(fields.contains { $0.label == "Eşleşen kopya" && $0.value.contains("loop-3100") })
}

@Test func gunGecisi() {
    #expect(addDays("2026-12-23", -1) == "2026-12-22")
    #expect(formatDay("2026-12-23") == "23 Aralık 2026, Çarşamba")
}

@Test func olasiKopyaAcikcaYazilir() throws {
    let json = """
    {"day":"2026-12-23","today":"2026-12-23","now":"2026-12-23T14:00:00+03:00",
     "summary":{"gaps":[{"code":"POSSIBLE_DUPLICATE","count":1}]},
     "events":[{"type":"insulin","id":"l","sourceEventId":"l","source":{"kind":"loop","name":"Örnek Loop"},
       "effectiveAt":"2026-12-23T08:01:00+03:00","receivedAt":"2026-12-23T08:02:00+03:00","verification":"verified",
       "delivery":"bolus","status":"completed","deliveredUnits":5,"possibleDuplicateOf":"p"}]}
    """
    let view = try parseDay(Data(json.utf8))
    let row = try #require(toItems(view.events, .insulin).first).row
    #expect(row.value == "5 ünite bildirildi")
    #expect(row.status == "Olası kopya. Toplama katılmadı")
    #expect(gapText(view.summary.gaps[0]) == "1 kayıt başka bir kaydın kopyası olabilir")
}

@Test func ayriDozSecimi() throws {
    let events = try day("2026-12-22").events
    let dose = try #require(events.first { $0.id == "elle-2001" })
    let choice = try #require(separateChoice(dose, in: events))
    #expect(choice.otherId == "pump-2103" && choice.separate)
    #expect(choice.text.contains("22 Aralık 19:05, Pompa bolusu, 4,8 ünite, Örnek pompa"))
    let pump = try #require(events.first { $0.id == "pump-2103" })
    #expect(separateChoice(pump, in: events) == nil)
}
