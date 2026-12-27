import Foundation
import Testing
@testable import BakimCore

private func expected(_ name: String) throws -> Data {
    try Data(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/\(name).json").standardized)
}

@Test(arguments: ["2026-12-20", "2026-12-21", "2026-12-22", "2026-12-23"], Filter.allCases)
func gunBolumleriHicbirKaydiDusurmez(day: String, filter: Filter) throws {
    let view = try parseDay(expected("day-\(day)"))
    let items = FoldedItems(toItems(view.events, filter)).items
    let parts = dayParts(view, items, filter)
    #expect(parts.flatMap(\.items).map(\.id) == items.map(\.id))
    #expect(parts.map(\.part.rawValue) == parts.map(\.part.rawValue).sorted(by: >))
    #expect(parts.flatMap(\.curve).allSatisfy { (0...1).contains($0.x) })
    if filter == .meal || filter == .insulin { #expect(parts.allSatisfy { !$0.items.isEmpty }) }
}

@Test func gunEgrisiButunSensorOlcumleridir() throws {
    let view = try parseDay(expected("day-2026-12-22"))
    let curve = dayCurve(view)
    #expect(curve.count == view.events.filter { $0.type == "sensor" && $0.value != nil }.count)
    #expect(curve.map(\.x) == curve.map(\.x).sorted())
    #expect(DayPart.night.hours == "00:00–06:00")
    #expect(DayPart.evening.hours == "18:00–24:00")
}

@Test func yuzParcaTamDagitilir() throws {
    let report = try JSONDecoder().decode(Report.self, from: expected("report-14"))
    let shares = hundredShares(report.bands)
    #expect(shares.count == 100)
    for band in report.bands where band.percent > 0 {
        let count = Double(shares.filter { $0 == band.code }.count)
        #expect(count >= 1 && abs(count - band.percent) <= 1)
    }
    #expect(hundredShares([]).isEmpty)
}
