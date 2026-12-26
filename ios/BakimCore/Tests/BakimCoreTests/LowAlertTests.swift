import Foundation
import Testing
@testable import BakimCore

struct LowAlertTests {
    private let now = Date(timeIntervalSince1970: 1_766_498_400)

    /// Beş dakika arayla, sonuncusu `age` dakika önce.
    private func readings(_ values: Int..., age: Int = 1) -> [GlucoseReading] {
        values.enumerated().map { i, v in GlucoseReading(time: now.addingTimeInterval(Double(-(age + (values.count - 1 - i) * 5) * 60)), mgdl: v, trend: nil) }
    }
    private func kind(_ readings: [GlucoseReading], limit: Int = 70) -> LowAlertKind? { lowAlert(readings, limit: limit, now: now)?.kind }

    @Test func dusukCokDusukVeDusuyor() {
        #expect(kind(readings(120, 118, 121)) == nil)
        #expect(kind(readings(80, 75, 69)) == .low)
        #expect(kind(readings(70, 70, 70)) == nil)
        #expect(kind(readings(53)) == .veryLow)
        #expect(kind(readings(54)) == .low)
        #expect(kind(readings(39)) == .veryLow)
        // Dakikada 2 düşüyor: 20 dakika sonra 60.
        #expect(kind(readings(120, 110, 100)) == .falling)
        #expect(kind(readings(180, 170, 160)) == nil)
        #expect(kind(readings(74, 73, 71)) == nil)
        #expect(kind(readings(110, 100)) == nil)
        #expect(kind(readings(78), limit: 80) == .low)
        #expect(kind(readings(66), limit: 65) == nil)
        #expect(lowAlert(readings(65), limit: 70, now: now)?.title == "Şeker düşük: 65 mg/dL")
    }

    @Test func eskiVeyaSirasizOlcumYanlisUyarmaz() {
        #expect(kind([]) == nil)
        #expect(kind(readings(60, age: 16)) == nil)
        #expect(kind(readings(60, age: -6)) == nil)
        #expect(kind(readings(120, 110, 100, age: 10)) == .falling)
        #expect(kind(readings(120, 110, 100, age: 11)) == nil)
        #expect(kind(readings(120, 110, 100, age: -3)) == nil)
        #expect(kind(readings(120, 121, 122) + readings(60, age: 20)) == nil)
        #expect(kind(readings(120, 110, 100).reversed()) == .falling)
    }

    @Test func tekrarVeSekerVerildi() {
        func after(_ minutes: Double) -> Date { now.addingTimeInterval(minutes * 60) }
        var history = LowAlertHistory()
        #expect(history.allows(.low, now))
        history.raised(.low, now)
        #expect(!history.allows(.low, after(14)))
        #expect(history.allows(.low, after(15)))
        #expect(!history.allows(.falling, after(5)))
        // Daha önemlisi beklemez.
        #expect(history.allows(.veryLow, after(1)))
        history.raised(.veryLow, after(1))
        #expect(!history.allows(.veryLow, after(5)))
        #expect(history.allows(.veryLow, after(6)))
        // Telefonun saati geri alınırsa uyarı günlerce susmaz.
        #expect(history.allows(.low, after(-60 * 24)))

        var treated = LowAlertHistory()
        treated.treated(now)
        #expect(!treated.allows(.low, after(19)))
        #expect(treated.allows(.veryLow, after(1)))
        #expect(treated.allows(.low, after(20)))
    }
}
