@testable import BakimCore
import Foundation
import Testing

private struct FakeRecords: HealthRecords {
    var values: [(time: Date, mgdl: Double)] = []
    var doses: [HealthDose] = []
    var last: Date?

    func glucose(_ bundle: String, from: Date, to: Date) async throws -> [(time: Date, mgdl: Double)] { values }
    func insulin(_ bundle: String, from: Date, to: Date) async throws -> [HealthDose] { doses }
    func lastInsulin(_ bundle: String) async throws -> Date? { last }
}

@Suite struct HealthSourceTests {
    private let start = Date(timeIntervalSince1970: 1_798_000_000)
    private let login = HealthLogin(bundle: "org.example.loop", app: "Loop", insulin: true)

    private func at(_ minutes: Double) -> Date { start.addingTimeInterval(minutes * 60) }

    private func log(_ records: FakeRecords, to: Double = 120) async throws -> InsulinLog {
        let source = try #require(login.makeSource(records) as? any InsulinSource)
        return try await source.insulin(from: start, to: at(to))
    }

    @Test func dozlarVeBazalOkunur() async throws {
        let log = try await log(FakeRecords(doses: [
            HealthDose(id: "a", start: at(10), end: at(11), units: 1.5, kind: .bolus, automatic: true),
            HealthDose(id: "b", start: at(20), end: at(80), units: 2, kind: .bolus),
            HealthDose(id: "c", start: at(30), end: at(60), units: 0.4, kind: .basal),
            HealthDose(id: "d", start: at(60), end: at(70), units: 0, kind: .suspended),
        ], last: at(115)))
        #expect(log.boluses.map(\.id) == ["b", "a"])
        #expect(log.boluses.map(\.extended) == [true, false])
        #expect(log.boluses.map(\.automatic) == [false, true])
        #expect(log.basals.map(\.rate) == [.suspended, .unitsPerHour(0.8)])
    }

    /// Süresiz bazal uzun etkili kalemdir; pencereden önce başlayan bolus önceki okumada gelmiştir.
    @Test func kalemBazaliVeEskiBolusAlinmaz() async throws {
        let log = try await log(FakeRecords(doses: [
            HealthDose(id: "a", start: at(10), end: at(10), units: 12, kind: .basal),
            HealthDose(id: "b", start: at(-1), end: at(1), units: 3, kind: .bolus),
        ], last: at(10)))
        #expect(log.boluses.isEmpty && log.basals.isEmpty)
    }

    /// Uygulama yazmayı bıraktıysa sonrası "doz yok" sayılmaz.
    @Test func sonKayittanSonrasiBilinmez() async throws {
        let stopped = try await log(FakeRecords(last: at(60)))
        #expect(stopped.to == at(50))
        #expect(stopped.isLate(now: at(120)))
        let never = try await log(FakeRecords())
        #expect(never.to == start)
        #expect(never.forDiary("Apple Sağlık") == nil)
    }

    @Test func sekerSirayaKonurVeSacmaDegerReddedilir() async throws {
        let sensor = HealthLogin(bundle: "x", app: "xDrip4iOS", insulin: false)
        let good = sensor.makeSource(FakeRecords(values: [(at(5), 120.4), (at(0), 110)]))
        #expect(!(good is any InsulinSource))
        #expect(try await good.readings(minutes: 60).map(\.mgdl) == [110, 120])
        await #expect(throws: SourceError.serviceChanged) {
            _ = try await sensor.makeSource(FakeRecords(values: [(at(0), 0)])).readings(minutes: 60)
        }
    }

    @Test func uygulamaSecimi() throws {
        let loop = HealthApp(bundle: "loop", name: "Loop"), drip = HealthApp(bundle: "drip", name: "xDrip4iOS")
        #expect(HealthLogin.choices(glucose: [drip, loop], insulin: [loop], forPump: false).map(\.insulin) == [true, false])
        #expect(HealthLogin.choices(glucose: [drip, loop], insulin: [loop], forPump: true).map(\.app) == ["Loop"])
        let saved = SourceLogin.health(login)
        #expect(try JSONDecoder().decode(SourceLogin.self, from: JSONEncoder().encode(saved)) == saved)
        #expect(LivePushRequest(saved, startToken: nil) == nil)
        #expect(saved.vendor == .health && saved.account == "Loop" && saved.person == nil)
    }

    /// Bileşen ve saat Sağlık'ı okuyamaz; giriş reddedilmiş sayılmaz, son ölçüm kalır.
    @Test func bilesendeSonOlcumKalir() async {
        let last = GlucoseReading(time: at(0), mgdl: 100, trend: nil)
        let plan = await GlancePlan.make(saved: SavedSource(login: .health(login), last: last), update: { _, _ in Issue.record() }, now: at(5))
        #expect(plan.entries.first?.glance == .current(last))
    }
}
