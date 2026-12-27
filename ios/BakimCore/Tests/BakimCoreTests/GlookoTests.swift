import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import Testing
@testable import BakimCore

// Uydurma yanıtlar; biçimleri açık kaynaklı projelerden alındı, gerçek bir hesapla denenmedi.

private let zone = TimeZone(identifier: "Europe/Istanbul")!
private func utc(_ text: String) -> Date { ISO8601DateFormatter().date(from: "2026-12-27T\(text):00Z")! }
private let names = [
    "egvs": "egvs", "normal_boluses": "normalBoluses", "extended_boluses": "extendedBoluses", "injection_boluses": "injectionBoluses",
    "suspend_basals": "suspendBasals", "temporary_basals": "temporaryBasals", "scheduled_basals": "scheduledBasals",
]

private actor Site {
    /// Türkiye'de 16:00.
    nonisolated let clock = Clock()
    private(set) var requests: [URLRequest] = []
    var region = #"{"urls":{"apiBase":"https://eu.patient-api.glooko.com"}}"#
    var signIn = (#"{"success":true}"#, 200)
    /// Yolun son parçasına göre sayfalar; son sayfa tekrar verilir.
    private var pages: [String: [String]] = [:]

    func set(region: String) { self.region = region; requests = [] }
    func set(signIn: String, _ status: Int) { self.signIn = (signIn, status) }
    func set(_ path: String, pages: [String]) { self.pages[path] = pages }
    func put(_ path: String, _ rows: String...) { pages[path] = [#"{"\#(names[path]!)":[\#(rows.joined(separator: ","))],"lastPage":true}"#] }

    func reply(_ request: URLRequest) -> (Data, Int) {
        requests.append(request)
        let url = request.url!
        if url.path().contains("users/region") { return (Data(region.utf8), 200) }
        if url.path().contains("sign_in") { return (Data(signIn.0.utf8), signIn.1) }
        let path = url.lastPathComponent
        let page = pages[path]?.first ?? #"{"\#(names[path]!)":[],"lastPage":true}"#
        if let left = pages[path], left.count > 1 { pages[path] = Array(left.dropFirst()) }
        return (Data(page.utf8), 200)
    }

    nonisolated func client() -> GlookoClient {
        let login = AccountLogin(vendor: .glooko, email: "Ornek@example.com", password: "gizli", us: false)
        return GlookoClient(login: login, zone: zone, clock: { [clock] in clock.now }) { await self.reply($0) }
    }
    nonisolated func day() async throws -> InsulinLog { try await client().insulin(from: clock.now.addingTimeInterval(-86_400), to: clock.now) }
}

private final class Clock: @unchecked Sendable { var now = utc("13:00") }

private func row(_ id: String, _ local: String, _ rest: String, synced: String = "2026-12-27T12:55:00Z") -> String {
    #"{"guid":"\#(id)","pumpTimestamp":"2026-12-27T\#(local):00.000Z","syncTimestamp":"\#(synced)",\#(rest)}"#
}

@Test func glookoBolusVeBazaliOkurSonrasiniBilinmiyorSayar() async throws {
    let site = Site()
    await site.put("normal_boluses", row("b1", "12:00", #""insulinDelivered":4.5,"programmedUnits":6"#), row("b2", "13:00", #""carbsInput":20,"insulinDelivered":0"#),
                   row("b3", "13:30", #""insulinDelivered":1,"softDeleted":true"#), row("e1", "14:00", #""insulinDelivered":3"#), row("b4", "11:00", #""programmedUnits":2"#))
    await site.put("extended_boluses", row("e1", "14:00", #""insulinDelivered":3,"initialDelivery":1,"extendedDelivery":2"#))
    await site.put("injection_boluses", row("k1", "10:00", #""insulinDelivered":5,"name":"Fiasp""#))
    await site.put("scheduled_basals", row("p1", "14:00", #""rate":0.8,"duration":5400"#))
    let log = try await site.day()
    #expect(log.boluses.map(\.id) == ["e1", "b1", "b4", "k1"])
    #expect(log.boluses.map(\.units) == [3, 4.5, nil, 5] && log.boluses.map(\.extended) == [true, false, false, false])
    // Z ile yazılan saat pompanın duvar saatidir.
    #expect(log.boluses[1].requested == 6 && log.boluses[1].time == utc("09:00"))
    #expect(log.basals.map(\.rate) == [.unitsPerHour(0.8)] && log.to == utc("12:30") && log.isLate(now: utc("13:00")))
    #expect(log.forDiary("Glooko")?.to == "2026-12-27T12:30:00.000Z")
    #expect(pumpResult(log, .glooko).contains("4 bolus") && pumpResult(log, .glooko).contains("27 Aralık \(formatClock(log.to))"))

    let requests = await site.requests
    #expect(requests[1].url?.absoluteString == "https://eu.api.glooko.com/api/v3/users/sign_in")
    #expect(requests.allSatisfy { $0.value(forHTTPHeaderField: "User-Agent") == nil })
    // Glooko'ya e-postanın kendisi değil, özeti sorulur.
    #expect(!requests[0].url!.absoluteString.contains("rnek"))
}

@Test func glookodaKayitYoksaGunlugeGonderilmez() async throws {
    let log = try await Site().day()
    #expect(log.to == log.from && log.forDiary("Glooko") == nil && pumpResult(log, .glooko).contains("insülin kaydı yok"))
}

@Test func glookoOnDakikaSaklanirSurenBazalIleriSayilmaz() async throws {
    let site = Site(), now = site.clock.now, day = 86_400.0
    await site.put("scheduled_basals", row("p1", "15:50", #""rate":0.8,"duration":3600"#))
    let client = site.client()
    _ = try await client.insulin(from: now.addingTimeInterval(-90 * day), to: now.addingTimeInterval(-89 * day))
    let asked = await site.requests.count
    #expect(try await client.insulin(from: now.addingTimeInterval(-day), to: now).to == now)
    let old = try await client.insulin(from: now.addingTimeInterval(-5 * day), to: now.addingTimeInterval(-4 * day))
    #expect(old.to == now.addingTimeInterval(-4 * day))
    #expect(await site.requests.count == asked)
    site.clock.now += 601
    _ = try await client.insulin(from: site.clock.now.addingTimeInterval(-day), to: site.clock.now)
    #expect(await site.requests.count == asked + 6)
}

@Test func glookodaUstUsteBinenBazallarIkiKezSayilmaz() async throws {
    let site = Site()
    await site.put("scheduled_basals", row("p", "10:00", #""rate":1,"duration":14400"#))
    await site.put("temporary_basals", row("t", "11:00", #""rate":0.5,"duration":3600"#), row("t2", "13:30", #""rate":2,"duration":7200"#))
    await site.put("suspend_basals", row("s", "11:30", #""duration":900"#))
    let basals = try await site.day().basals.sorted { $0.start < $1.start }
    #expect(basals.map { "\($0.id) \(formatClock($0.start, timeZone: zone))-\(formatClock($0.end!, timeZone: zone))" } == [
        "programli-p 10:00-11:00", "gecici-t 11:00-11:30", "durdurma-s 11:30-11:45", "gecici-t#1 11:45-12:00", "programli-p#1 12:00-13:30", "gecici-t2 13:30-15:30",
    ])
}

@Test func glookoSayfalariSonunaKadarOkur() async throws {
    let site = Site()
    await site.set("normal_boluses", pages: [
        #"{"normalBoluses":[\#(row("b1", "12:00", #""insulinDelivered":1"#))],"lastPage":false,"lastUpdatedAt":"2026-12-27T10:00:00.000Z","lastGuid":"b1"}"#,
        #"{"normalBoluses":[\#(row("b2", "13:00", #""insulinDelivered":2"#)),\#(row("b1", "12:00", #""insulinDelivered":1.5"#))]}"#,
    ])
    #expect(try await site.day().boluses.map(\.units) == [2, 1.5])
    #expect(await site.requests.contains { $0.url!.absoluteString.contains("lastUpdatedAt=2026-12-27T10%3A00%3A00.000Z&lastGuid=b1") })
    // İlerlemeyen sayfa sonsuza kadar sorulmaz.
    await site.set("normal_boluses", pages: [#"{"normalBoluses":[],"lastPage":false,"lastUpdatedAt":"2026-12-25T13:00:00Z","lastGuid":"00000000-0000-0000-0000-000000000000"}"#])
    await #expect(throws: SourceError.serviceChanged) { try await site.day() }
}

@Test func glookodaIleriSaatVeBozukKayitGosterilmez() async throws {
    let site = Site()
    await site.put("normal_boluses", row("b", "15:50", #""insulinDelivered":1"#, synced: "2026-12-27T12:30:00Z"))
    await #expect(throws: SourceError.pumpClock) { try await site.day() }
    await site.put("normal_boluses", row("b", "16:30", #""insulinDelivered":1"#))
    await #expect(throws: SourceError.pumpClock) { try await site.day() }
    await site.put("normal_boluses", #"{"guid":"b","insulinDelivered":1}"#)
    await #expect(throws: SourceError.serviceChanged) { try await site.day() }
    await site.set("normal_boluses", pages: ["<html>"])
    await #expect(throws: SourceError.serviceChanged) { try await site.day() }
}

@Test func glookoSekeriYuzKatiYazar() async throws {
    func egv(_ local: String, _ value: Int, _ rest: String = "") -> String {
        #"{"guid":"\#(local)","displayTime":"2026-12-27T\#(local):00.000Z","glucoseValue":\#(value),"trendArrow":"forty_five_up"\#(rest)}"#
    }
    let site = Site()
    await site.put("egvs", egv("12:00", 12_300), egv("12:05", 3_000), egv("12:10", 45_000), egv("12:15", 10_000, #","calculated":true"#))
    let readings = try await site.client().readings(minutes: 1440)
    #expect(readings.map(\.mgdl) == [123, 39, 401] && readings[0].trend == .slightUp && readings[0].time == utc("09:00"))
    await site.put("egvs", egv("12:00", 120_000))
    await #expect(throws: SourceError.serviceChanged) { try await site.client().readings(minutes: 1440) }
}

@Test func glookoGirisHatalariVeBolge() async throws {
    let site = Site()
    for (status, error) in [(401, SourceError.badLogin), (422, .badLogin), (429, .locked), (500, .serviceChanged)] {
        await site.set(signIn: "{}", status)
        await #expect(throws: error) { try await site.day() }
    }
    await site.set(signIn: #"{"twoFaRequired":true}"#, 200)
    await #expect(throws: SourceError.actionNeeded) { try await site.day() }
    await site.set(signIn: "{}", 200)
    // Şifre, yanıtta yazan yabancı bir adrese gitmez.
    for (base, host) in [("https://us.patient-api.glooko.com", "api"), ("https://api.glooko.com", "api"), ("https://de-fr.api.glooko.com", "de-fr.api"),
                         ("https://api.glooko.com.kotu.example", "eu.api")] {
        await site.set(region: #"{"urls":{"apiBase":"\#(base)"}}"#)
        _ = try await site.day()
        #expect(await site.requests[1].url?.absoluteString == "https://\(host).glooko.com/api/v3/users/sign_in")
    }
}

@Test func dunkuKayitBugunkuSanilmaz() {
    let now = Calendar.current.date(from: DateComponents(year: 2026, month: 12, day: 27, hour: 12))!
    #expect([1800.0, 86_340].map { formatRecent(now.addingTimeInterval(-$0), now: now) } == ["11:30", "26 Aralık 12:01"])
}

@Test func cihazListesiTutarlidir() {
    let all = KnownDevice.all
    #expect(Set(all.map(\.id)).count == all.count && all.allSatisfy { !$0.routes.isEmpty && !$0.title.isEmpty })
    // Doz getiren yol, istemcisi gerçekten doz okuyan kaynaktır.
    for vendor in Vendor.allCases {
        #expect(DataRoute(rawValue: vendor.rawValue) != nil)
        // Sağlık'ta önce uygulama seçilir; HealthSourceTests'te sınanır.
        guard vendor.givesInsulin, vendor != .health else { continue }
        var draft = SourceDraft()
        draft.choose(vendor)
        (draft.account, draft.secret) = ("a.example", "x")
        guard case .login(let login) = draft.request else { Issue.record("\(vendor)"); continue }
        #expect(login.makeSource() is any InsulinSource)
    }
}

// Pompa bağlantısı

private final class Memory: SourceStore, @unchecked Sendable {
    var saved: SavedSource?
    func load() -> SavedSource? { saved }
    func save(_ saved: SavedSource) throws { self.saved = saved }
    func delete() throws { saved = nil }
}

private actor FakePump: InsulinSource {
    var error: SourceError?
    private(set) var reads = 0
    func fail(_ error: SourceError?) { self.error = error }
    func readings(minutes: Int) async throws -> [GlucoseReading] { [] }
    func insulin(from: Date, to: Date) async throws -> InsulinLog {
        reads += 1
        if let error { throw error }
        let bolus = Bolus(id: "b", time: to.addingTimeInterval(-7200), units: 2, requested: nil, automatic: false, extended: false, enteredBy: nil)
        return InsulinLog(boluses: [bolus], basals: [], incomplete: false, from: from, to: bolus.time)
    }
}

@MainActor @Test func pompaSensordenAyriBaglanir() async throws {
    let store = Memory(), source = FakePump()
    let login = SourceLogin.account(AccountLogin(vendor: .glooko, email: "a@example.com", password: "x", us: false))
    let pump = PumpModel(store: store) { _ in source }
    await source.fail(.badLogin)
    await #expect(throws: SourceError.badLogin) { try await pump.signIn(login, name: nil) }
    #expect(store.saved == nil && pump.login == nil)

    await source.fail(nil)
    #expect(try await pump.check(login).hasPrefix("Bağlantı çalışıyor.") && store.saved == nil)
    try await pump.signIn(login, name: "Omnipod")
    #expect(pump.title == "Omnipod" && pump.insulin?.boluses.count == 1 && pump.export.choice == nil)
    pump.updateExport(login) { $0.choice = true }

    // Yeniden açılınca bağlantı ve seçim kalır; reddedilen giriş kendiliğinden yeniden denenmez.
    await source.fail(.locked)
    await pump.refresh()
    let again = PumpModel(store: store) { _ in source }
    #expect(again.error == .locked && again.export.choice == true && again.title == "Omnipod")
    let reads = await source.reads
    await again.poll()
    #expect(await source.reads == reads)
    await source.fail(nil)
    await again.refresh()
    #expect(again.error == nil && store.saved?.rejected == nil)

    // Başka hesabın dozları günlüğe kendiliğinden yazılmaz.
    try await again.signIn(.account(AccountLogin(vendor: .glooko, email: "b@example.com", password: "x", us: false)), name: nil)
    #expect(again.export.choice == false)
    try again.signOut()
    #expect(store.saved == nil && again.login == nil && again.insulin == nil)
}
