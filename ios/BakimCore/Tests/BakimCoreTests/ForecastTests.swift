import Foundation
import Testing
@testable import BakimCore

// Android'deki ForecastTest.kt ile aynı durumlar.

private struct Case: Decodable {
    let name: String
    let readings: [[Double]]
    let points: [[Int]]
}

private let now = date("2026-12-23T10:00:00Z")
private func at(_ minutesAgo: Double, _ value: Int) -> GlucoseReading { GlucoseReading(time: now.addingTimeInterval(-minutesAgo * 60), mgdl: value, trend: nil) }
private let rising = [at(17, 140), at(12, 146), at(7, 152), at(2, 158)]

private func loop(_ start: Double, _ values: [Double], lastRun: Double = 1) -> LoopStatus {
    LoopStatus(lastRun: now.addingTimeInterval(-lastRun * 60), failedSince: false, insulin: nil, carbs: nil, sensorAt: nil, setAt: nil,
               predicted: .init(start: now.addingTimeInterval(-start * 60), values: values))
}

private func diary(_ minutesAgo: Double, _ value: Int) -> Forecast {
    Forecast(method: "records", start: .init(at: ISO8601DateFormatter().string(from: now.addingTimeInterval(-minutesAgo * 60)), mgDl: value),
             points: [.init(minutes: 60, mgDl: 120, low: 90, high: 150)], used: ["yön"])
}

@Test func tahminOrnekleriSunucuylaAynidir() throws {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/forecast-cases.json").standardized
    for c in try JSONDecoder().decode([Case].self, from: Data(contentsOf: file)) {
        let found = trendForecast(c.readings.map { at($0[0], Int($0[1])) }, now: now).points.map { [$0.minutes, $0.mgDl, $0.low, $0.high] }
        #expect(found == c.points, "\(c.name)")
    }
}

@Test func gunlugunTahminiYalnizSonOlcumdenBasliyorsaKullanilir() {
    #expect(chosenForecast(rising, now: now, loop: nil, diary: diary(2, 158)).method == "records")
    for other in [diary(7, 158), diary(2, 160), nil] {
        let shown = chosenForecast(rising, now: now, loop: nil, diary: other)
        #expect(shown.method == "trend" && shown.minutes == 30 && shown.missing.count == 1)
    }
}

@Test func loopunTahminiOnceGelirDurmussaKullanilmaz() {
    let values = (0..<73).map { 158.0 - Double($0) }
    let shown = chosenForecast(rising, now: now, loop: loop(2, values), diary: diary(2, 158))
    #expect(shown.method == "loop" && shown.minutes == 120)
    #expect(shown.points.first == .init(minutes: 5, mgDl: 157, low: 157, high: 157))
    #expect(shown.notes()[0].hasPrefix("Loop'un kendi tahmini"))
    #expect(chosenForecast(rising, now: now, loop: loop(20, values), diary: diary(2, 158)).method == "records")
    #expect(chosenForecast(rising, now: now, loop: loop(2, values, lastRun: 16.7), diary: diary(2, 158)).method == "records")
}

@Test func dusukVeyaEskiOlcumdeTahminCizilmez() {
    for readings in [[at(12, 80), at(7, 74), at(2, 69)], [at(21, 140), at(16, 140), at(11, 140)], []] {
        let shown = chosenForecast(readings, now: now, loop: loop(2, Array(repeating: 150, count: 20)), diary: diary(2, readings.last?.mgdl ?? 100))
        #expect(shown.method == "none" && shown.warning == nil)
        #expect(shown.notes().count == 1 && shown.notes()[0].hasPrefix("Şu an çizilmiyor"))
    }
}

@Test func yetmisAltinaInenTahminUyarir() {
    #expect(trendForecast([at(10, 110), at(5, 92), at(0, 75)], now: now).warning
        == "Tahmin 5 dakika içinde 70'in altına iniyor. Hızlı karbonhidratı hazırlayın ve yeniden ölçün.")
    #expect(trendForecast(rising, now: now).warning == nil)
}

@Test func loopTahminiDurumKaydindanOkunur() throws {
    func run(_ time: String, _ values: String, _ extra: String = "") -> String {
        #"{"created_at":"\#(time)","loop":{"timestamp":"\#(time)","predicted":{"startDate":"\#(time)","values":\#(values)}\#(extra)}}"#
    }
    func read(_ records: String...) throws -> LoopStatus.Predicted? {
        try parseLoopStatus([Data("[\(records.joined(separator: ","))]".utf8)], changes: Data("[]".utf8), now: now).predicted
    }
    let failed = run("2026-12-23T09:58:00Z", "[150,152.5]", #","failureReason":"x""#)
    #expect(try read(failed, run("2026-12-23T09:53:00Z", "[150,152.5]")) == .init(start: date("2026-12-23T09:53:00Z"), values: [150, 152.5]))
    #expect(try read(run("2026-12-23T09:58:00Z", "[150,null]")) == nil)
}

@Test func gecmisKirkSekizSaatiTutar() throws {
    let old = GlucoseHistory(owner: "a").adding([at(60 * 50, 90), at(60 * 47, 100), at(60 * 20, 110), at(60, 120)], now: now)
    #expect(old.readings.map(\.mgdl) == [100, 110, 120])
    // Kaynak son 24 saatte 20 saat önceki ölçümü artık vermiyor.
    let next = old.adding([at(60 * 23, 105), at(0, 130)], now: now)
    #expect(next.readings.map(\.mgdl) == [100, 105, 130])
    #expect(next.adding([], now: now) == next)
    #expect(try JSONDecoder().decode(GlucoseHistory.self, from: JSONEncoder().encode(next)) == next)
    #expect(chartHours(next.readings, usual: 24, now: now) == 47)
    #expect(chartHours([at(60, 100)], usual: 24, now: now) == 24)
    #expect(chartHours([], usual: 12, now: now) == 12)
}

@Test func gecmisinSahibiHesaptir() throws {
    func owner(_ site: String) throws -> String { GlucoseHistory.owner(.nightscout(try #require(NightscoutLogin(site: site, token: "")))) }
    #expect(try owner("https://a.example") != owner("https://b.example"))
    #expect(try !owner("https://a.example").contains("example"))
}

@Test func gorunenAralikGunuyleYazilir() {
    func span(_ from: String, _ to: String) -> String { formatSpan(from: date(from), to: date(to), now: now, timeZone: TimeZone(secondsFromGMT: 3 * 3600)!) }
    #expect(span("2026-12-23T07:20:00Z", "2026-12-23T10:00:00Z") == "Bugün 10:20–13:00")
    #expect(span("2026-12-22T19:10:00Z", "2026-12-22T23:10:00Z") == "Dün 22:10 – bugün 02:10")
    #expect(span("2026-12-22T07:00:00Z", "2026-12-22T11:00:00Z") == "Dün 10:00–14:00")
    #expect(span("2026-12-21T19:10:00Z", "2026-12-21T23:10:00Z") == "21 Aralık 22:10 – dün 02:10")
}
