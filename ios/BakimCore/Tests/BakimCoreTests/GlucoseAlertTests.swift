import Foundation
import Testing
@testable import BakimCore

struct GlucoseAlertTests {
    private let now = Date(timeIntervalSince1970: 1_766_498_400)

    /// Beş dakika arayla, sonuncusu `age` dakika önce.
    private func readings(_ values: Int..., age: Int = 1) -> [GlucoseReading] {
        values.enumerated().map { i, v in GlucoseReading(time: now.addingTimeInterval(Double(-(age + (values.count - 1 - i) * 5) * 60)), mgdl: v, trend: nil) }
    }
    private func kind(_ readings: [GlucoseReading], limit: Int = 70) -> GlucoseAlertKind? { kind(readings, AlertSettings(low: limit)) }
    private func kind(_ readings: [GlucoseReading], _ settings: AlertSettings) -> GlucoseAlertKind? { glucoseAlert(readings, settings, now: now)?.kind }
    private func steady(_ value: Int, _ count: Int) -> [GlucoseReading] {
        (0..<count).map { GlucoseReading(time: now.addingTimeInterval(Double(-(1 + (count - 1 - $0) * 5) * 60)), mgdl: value, trend: nil) }
    }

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
        #expect(glucoseAlert(readings(65), AlertSettings(), now: now)?.title == "Şeker düşük: 65 mg/dL")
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
        var history = AlertHistory()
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

        var treated = AlertHistory()
        treated.treated(now)
        #expect(!treated.allows(.low, after(19)))
        #expect(treated.allows(.veryLow, after(1)))
        #expect(treated.allows(.low, after(20)))
    }

    @Test func yuksekSeciliSureDoluncaUyarir() {
        let high = AlertSettings(high: 250, highMinutes: 60)
        #expect(kind(steady(280, 13)) == nil)
        #expect(kind(steady(280, 13), high) == .high)
        #expect(kind(steady(280, 6), high) == nil)
        #expect(kind(steady(250, 13), high) == nil)
        // Beklemeden uyarma seçildiyse tek ölçüm yeter; hızla inerken yine uyarmaz.
        let now = AlertSettings(high: 250, highMinutes: 0)
        #expect(kind(readings(251), now) == .high)
        #expect(kind(readings(300, 280, 260), now) == nil)
        #expect(glucoseAlert(readings(251), now, now: self.now)?.title == "Şeker yüksek: 251 mg/dL")
    }

    @Test func hizliDegisim() {
        let fast = AlertSettings(fast: 2)
        #expect(kind(readings(150, 160, 170)) == nil)
        #expect(kind(readings(150, 160, 170), fast) == .rising)
        #expect(kind(readings(150, 160, 170), AlertSettings(fast: 3)) == nil)
        #expect(kind(readings(200, 190, 180), fast) == .dropping)
        // Düşükten çıkarken yükselmesi beklenir; düşüğe inen hızlı düşüş ise düşük uyarısıdır.
        #expect(kind(readings(80, 100, 120), fast) == nil)
        #expect(kind(readings(120, 110, 100), fast) == .falling)
        #expect(kind(readings(150, 160, 170, age: 11), fast) == nil)
    }

    @Test func turlerBirbiriniSusturmaz() {
        var history = AlertHistory()
        history.raised(.high, now)
        history.raised(.rising, now)
        #expect(history.allows(.low, now) && history.allows(.falling, now) && history.allows(.dropping, now))
        #expect(!history.allows(.high, now.addingTimeInterval(119 * 60)))
        #expect(!history.allows(.rising, now.addingTimeInterval(59 * 60)))
        #expect(history.allows(.rising, now.addingTimeInterval(60 * 60)))
        history.raised(.veryLow, now)
        #expect(history.allows(.dropping, now))
    }
}
