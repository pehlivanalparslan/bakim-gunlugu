import Foundation
import Testing
@testable import BakimCore

private let start = Date(timeIntervalSince1970: 1_798_020_300)
private func reading(_ minute: Double, _ mgdl: Int) -> GlucoseReading { GlucoseReading(time: start.addingTimeInterval(minute * 60), mgdl: mgdl, trend: .flat) }
private func saved(_ last: GlucoseReading, account: String = "deniz") -> SavedSource {
    var saved = SavedSource(login: .dexcom(DexcomCredentials(username: account, password: "ornek", region: .outsideUS)))
    saved.keep([last])
    return saved
}

@Suite struct WatchSetupTests {
    @Test func saatteYeniOlcumKalir() throws {
        let phone = try JSONDecoder().decode(WatchSetup.self, from: JSONEncoder().encode(WatchSetup(saved(reading(0, 120)), language: "tr")))
        #expect(phone.merged(with: nil)?.last == reading(0, 120))
        #expect(phone.merged(with: saved(reading(5, 131)))?.last == reading(5, 131))
        #expect(phone.merged(with: saved(reading(-5, 110)))?.last == reading(0, 120))
        // Başka hesabın ölçümü taşınmaz.
        #expect(phone.merged(with: saved(reading(5, 131), account: "ada"))?.last == reading(0, 120))
        #expect(WatchSetup(nil, language: "tr").merged(with: saved(reading(5, 131))) == nil)
    }

    @Test func saatYalnizGerekinceUyandirilir() {
        #expect(WatchSetup.worthWaking(reading(0, 120), after: nil))
        #expect(!WatchSetup.worthWaking(reading(0, 120), after: reading(0, 120)))
        #expect(!WatchSetup.worthWaking(reading(5, 130), after: reading(0, 120)))
        #expect(WatchSetup.worthWaking(reading(5, 145), after: reading(0, 120)))
        #expect(WatchSetup.worthWaking(reading(5, 69), after: reading(0, 72)))
        #expect(WatchSetup.worthWaking(reading(30, 120), after: reading(0, 120)))
    }
}
