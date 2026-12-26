import Foundation
import Testing
@testable import BakimCore

struct AlertProfileTests {
    private let zone = TimeZone(identifier: "Europe/Istanbul")!
    /// 2026-12-25 cuma, 26 cumartesi, 28 pazartesi.
    private func at(_ day: Int, _ time: String) -> Date { ISO8601DateFormatter().date(from: "2026-12-\(day)T\(time):00+03:00")! }
    private var timed: AlertProfiles {
        var next = AlertProfiles()
        next.set(ProfileHours(from: 23 * 60, to: 7 * 60), for: .sleep)
        next.set(ProfileHours(from: 8 * 60 + 30, to: 15 * 60 + 30), for: .school)
        return next
    }

    @Test func saatineGoreBaslar() {
        func active(_ day: Int, _ time: String) -> AlertProfile { timed.active(at(day, time), zone: zone).profile }
        #expect(AlertProfiles().active(at(25, "02:00"), zone: zone).profile == .day)
        #expect(active(25, "22:59") == .day)
        #expect(active(25, "23:00") == .sleep)
        #expect(active(26, "06:59") == .sleep)
        #expect(active(26, "07:00") == .day)
        #expect(active(25, "08:30") == .school)
        #expect(active(25, "15:30") == .day)
        // Hafta sonu okul yoktur.
        #expect(active(26, "10:00") == .day)
        #expect(active(28, "10:00") == .school)
    }

    @Test func elleSecilenKendiligindenBiter() throws {
        var sport = timed
        sport.choose(.sport, hours: 2, now: at(25, "14:00"))
        #expect(sport.active(at(25, "15:00"), zone: zone) == (.sport, at(25, "16:00")))
        #expect(sport.active(at(25, "16:00"), zone: zone).profile == .day)
        // Telefonun saati geri alınırsa seçim günlerce sürmez.
        #expect(sport.active(at(24, "16:00"), zone: zone).profile == .day)
        #expect(try JSONDecoder().decode(AlertProfiles.self, from: JSONEncoder().encode(sport)) == sport)
        sport.endChoice()
        #expect(sport == timed)
    }

    @Test func degistirilmeyenProfilOlaganiKullanir() {
        var profiles = AlertProfiles()
        #expect(profiles[.school] == AlertSettings())
        profiles[.day] = AlertSettings(low: 65, high: 250)
        profiles[.sport] = AlertSettings(low: 80)
        #expect(profiles[.sleep].low == 65 && !profiles.isOwn(.sleep))
        #expect(profiles[.sport].low == 80 && profiles[.sport].high == 0)
    }
}
