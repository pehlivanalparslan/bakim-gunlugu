import Foundation
import Testing
@testable import BakimCore

private struct Cases: Decodable {
    struct Limits: Decodable { let low, high, highMinutes, fast: Int }
    struct Alert: Decodable { let name: String; let readings: [[Double]]; let limits: Limits; let kind: GlucoseAlertKind? }
    struct Profile: Decodable { let name, at: String; let profiles: AlertProfiles; let low: Int }
    let alerts: [Alert]
    let profiles: [Profile]
}

/// Telefonun kuralları ile sunucununkiler (GlucoseAlertTest.java) aynı örneklerle sınanır.
@Test func uyariKurallariSunucuylaAynidir() throws {
    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .secondsSince1970
    let cases = try decoder.decode(Cases.self, from: Data(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/alert-cases.json").standardized))
    let now = date("2026-12-23T12:00:00+03:00")
    for c in cases.alerts {
        let settings = AlertSettings(low: c.limits.low, high: c.limits.high, highMinutes: c.limits.highMinutes, fast: c.limits.fast)
        let readings = c.readings.map { GlucoseReading(time: now.addingTimeInterval(-$0[0] * 60), mgdl: Int($0[1]), trend: nil) }
        #expect(glucoseAlert(readings, settings, now: now)?.kind == c.kind, "\(c.name)")
    }
    for c in cases.profiles {
        let zone = TimeZone(identifier: "Europe/Istanbul")!
        #expect(c.profiles[c.profiles.active(date(c.at), zone: zone).profile].low == c.low, "\(c.name)")
    }
}
