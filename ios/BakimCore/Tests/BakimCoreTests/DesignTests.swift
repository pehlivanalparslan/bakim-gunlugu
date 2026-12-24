import Foundation
import Testing
@testable import BakimCore

private func day(_ d: String) throws -> DayView {
    let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        .appendingPathComponent("../../../../contract/expected/day-\(d).json").standardized
    return try parseDay(Data(contentsOf: root))
}

@Test func katlananGruplarHicbirKaydiKaybetmez() throws {
    let events = try day("2026-12-23").events
    let folded = FoldedItems(toItems(events, .all))
    let count = folded.items.count + folded.sensorCount + folded.basal.count
    #expect(count == events.count)
    #expect(folded.items.allSatisfy { !["sensor"].contains($0.events[0].type) && $0.events[0].delivery != "basal" })
    #expect(FoldedItems(toItems(events, .meal)).sensorRange == "bilinmiyor")
}

@Test func kisaSatirMiktariUydurmaz() throws {
    let events = try day("2026-12-23").events
    let pending = shortRow(try #require(events.first { $0.status == "started" }))
    #expect(pending.value == "3 ünite")
    #expect(!pending.counted)
    #expect(pending.notes == ["13:50 · Teyit bekliyor", "Toplama katılmadı"])
    for event in events where event.type == "insulin" && event.countedUnits == nil {
        #expect(shortRow(event).notes.last == "Toplama katılmadı")
    }
    for event in events where event.status == "completed" && event.deliveredUnits == nil && event.countedUnits == nil {
        #expect(shortRow(event).value == "? ünite")
    }
    for meal in events where meal.type == "meal" && meal.consumedCarbsG == nil { #expect(shortRow(meal).value == "? g") }
}

@Test func olasiKopyaCifti() throws {
    let view = try day("2026-12-22")
    let copy = try #require(view.events.first { $0.possibleDuplicateOf != nil })
    let pair = try #require(DosePair(copy, in: view.events))
    #expect(pair.first.id == "pump-2103")
    #expect(pair.second.id == "elle-2001")
    #expect(pair.distance == "1 dakika arayla, 22 Aralık")
    #expect(DosePair(copy, in: [copy]) == nil)
    #expect(shortRow(copy).value == "2 ünite")
}

@Test func degerEkseniOlcumeGoreGenisler() {
    #expect(chartValueRange([]) == 50...250)
    #expect(chartValueRange([70, 250]) == 50...250)
    #expect(chartValueRange([39, 251]) == 0...300)
    #expect(chartValueRange([401]).upperBound == 450)
}

@Test func yasNoktalariEskidikceBosalir() {
    let now = Date(timeIntervalSince1970: 1_798_020_300)
    func dots(_ minutes: Double) -> Int {
        GlucoseReading(time: now.addingTimeInterval(-minutes * 60), mgdl: 100, trend: nil).freshDots(now: now)
    }
    #expect([0, 4, 5, 10, 14, 15, 16].map(dots) == [3, 3, 2, 1, 1, 1, 0])
}

@Test func gunBasligiVeSure() {
    #expect(dayTitle("2026-12-23", today: "2026-12-23") == "Bugün")
    #expect(dayTitle("2026-12-22", today: "2026-12-23") == "Dün")
    #expect(dayTitle("2026-12-21", today: "2026-12-23") == "Pazartesi")
    #expect(formatDuration(22) == "22 dakikadır")
    #expect(formatDuration(65) == "1 saat 5 dakikadır")
}

@Test func kenardaKesilenMiktarYazilmaz() {
    let start = Date(timeIntervalSince1970: 1_798_020_000)
    func at(_ minutes: Double) -> Date { start.addingTimeInterval(minutes * 60) }
    func label(_ minutes: Double, trailing: Bool = false, fixed: Bool = false) -> ChartLabel {
        ChartLabel(id: "a", time: at(minutes), text: "10,8", trailing: trailing, fixed: fixed, domain: at(0)...at(600))
    }
    // Soldaki yazı 40 dakikalık yer ister.
    #expect(!label(300).fits(from: at(280), to: at(520)))
    #expect(label(300).fits(from: at(260), to: at(500)))
    #expect(!label(300).fits(from: at(59), to: at(299)))
    #expect(!label(300, trailing: true).fits(from: at(80), to: at(320)))
    #expect(!label(300, trailing: true).fits(from: at(301), to: at(541)))
    // Günün başında ve sonunda da en az bir konumda okunur.
    #expect(label(10).fits(from: at(0), to: at(240)))
    #expect(label(590, trailing: true).fits(from: at(360), to: at(600)))
    #expect(label(590, trailing: true, fixed: true).trailing)
}
