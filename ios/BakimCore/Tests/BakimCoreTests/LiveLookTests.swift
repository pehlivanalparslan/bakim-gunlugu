import Foundation
import Testing
@testable import BakimCore

private let now = date("2026-12-23T10:42:00Z")
private let istanbul = TimeZone(secondsFromGMT: 3 * 3600)!
private func reading(_ minutesAgo: Double, _ value: Int, _ trend: GlucoseReading.Trend? = .slightUp) -> GlucoseReading {
    GlucoseReading(time: now.addingTimeInterval(-minutesAgo * 60), mgdl: value, trend: trend)
}

@Test func ustBolumunDurumuVeBasligi() {
    #expect(LiveTone(nil, now: now) == .empty)
    #expect(LiveTone(reading(2, 142), now: now) == .current)
    #expect(LiveTone(reading(2, 70), now: now) == .current)
    #expect(LiveTone(reading(2, 69), now: now) == .low)
    #expect(LiveTone(reading(2, 260), now: now) == .current)
    // Eski düşük değer "şu an düşük" gibi gösterilmez.
    #expect(LiveTone(reading(20, 58), now: now) == .stale)
    #expect(liveTitle(reading(20, 58, .down), now: now) == "Güncel değil")
    #expect(lastReadingText(reading(20, 58, .down)).hasPrefix("Son: 58 mg/dL, "))
    #expect(lastReadingText(reading(20, 39)).hasPrefix("Son: DÜŞÜK (40 altı), "))
    #expect(liveTitle(reading(1, 58, .down), now: now).hasPrefix("Düşük, "))
    #expect(liveTitle(reading(1, 58, nil), now: now) == "Düşük")
    #expect(liveTitle(reading(1, 120, nil), now: now) == "Yön bilinmiyor")
    #expect(liveTitle(reading(1, 120, .up), now: now) == "Hızlı yükseliyor")
}

@Test func egriBoslugunuDoldurmazVePencereDisiniCizmez() {
    let curve = liveCurve([reading(400, 90), reading(60, 100), reading(55, 104), reading(50, 108), reading(5, 120), reading(0, 130)], hours: 6, now: now)
    #expect(curve.map(\.value) == [100, 104, 108, 120, 130])
    #expect(curve[2].segment == curve[0].segment)
    #expect(curve[3].segment != curve[2].segment)
    #expect(curve.last?.x == 1)
    #expect(abs(curve[0].x - 5.0 / 6) < 0.0001)
}

@Test func kadranSaatiYerelGundenAlir() {
    let dial = dialCurve([reading(23 * 60, 90), reading(13 * 60 + 42, 100), reading(0, 130)], now: now, zone: istanbul)
    #expect(dial.map(\.value) == [100, 130])
    #expect(abs(dial[0].x - 0) < 0.0001)
    #expect(abs(dial[1].x - (13 + 42.0 / 60) / 24) < 0.0001)
}

@Test func egrininSaatleri() {
    #expect(liveHours(6, every: 2, now: now, zone: istanbul).map(\.text) == ["08:00", "10:00", "12:00"])
}

@Test func gununToplamlariYalnizKisiselVeBugunIcindir() throws {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/day-2026-12-23.json").standardized
    let view = try parseDay(Data(contentsOf: file))
    #expect(liveFacts(view, personal: false, now: now).isEmpty)
    #expect(liveFacts(view, personal: true, now: now.addingTimeInterval(86_400)).isEmpty)
    #expect(liveFacts(nil, personal: true, now: now).isEmpty)
    let facts = liveFacts(view, personal: true, now: now)
    #expect(facts.contains { $0.kind == .bolus && $0.value == (view.summary.bolus.map { formatUnits($0) } ?? "Bilinmiyor") })
}
