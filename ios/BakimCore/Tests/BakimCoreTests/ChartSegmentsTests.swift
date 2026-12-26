import Foundation
import Testing
@testable import BakimCore

private func times(_ minutes: [Double]) -> [Date] { minutes.map { Date(timeIntervalSince1970: $0 * 60) } }

@Test func komsuOlcumlerBirlesirBoslukKesilir() {
    #expect(chartSegments(times([0, 5, 10, 25, 30, 60])) == [0, 0, 0, 1, 1, 2])
    // Tek eksik ölçüm (10 dakika) çizgiyi kesmez, iki eksik keser.
    #expect(chartSegments(times([0, 5, 15, 20, 35])) == [0, 0, 0, 0, 1])
    #expect(chartSegments([]) == [])
    #expect(chartSegments(times([3])) == [0])
}

@Test func seyrekOlcenSensorunNoktalariDaBirlesir() {
    #expect(chartSegments(times([0, 15, 30, 45, 90, 105])) == [0, 0, 0, 0, 1, 1])
}

@Test func kenardaKesilecekSaatYazilmaz() {
    let start = date("2026-12-23T08:00:00Z"), end = date("2026-12-23T12:00:00Z")
    func fits(_ iso: String) -> Bool { ChartLabel(hour: date(iso)).fits(from: start, to: end) }
    // Yazı çizginin sağındadır; solda yer istemez.
    #expect(!fits("2026-12-23T07:59:00Z") && fits("2026-12-23T08:00:00Z"))
    #expect(fits("2026-12-23T11:18:00Z") && !fits("2026-12-23T11:19:00Z") && !fits("2026-12-23T12:00:00Z"))
}

@Test func saatBaslariSaatDilimineGoreBulunur() {
    let span = date("2026-12-23T07:39:00Z")...date("2026-12-23T10:00:00Z")
    func hours(_ zone: String) -> [Date] {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: zone)!
        return chartHours(span, calendar: calendar)
    }
    #expect(hours("Europe/Istanbul") == ["08", "09", "10"].map { date("2026-12-23T\($0):00:00Z") })
    #expect(hours("Asia/Kolkata") == ["08", "09"].map { date("2026-12-23T\($0):30:00Z") })
}
