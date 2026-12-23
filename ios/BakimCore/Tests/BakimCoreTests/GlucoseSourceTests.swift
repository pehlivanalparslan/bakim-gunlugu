import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import Testing
@testable import BakimCore

private let account = "11111111-1111-1111-1111-111111111111"
private let credentials = DexcomCredentials(username: "ornek", password: "gizli+&\"ş", region: .outsideUS)

/// Yanıtları sırayla veren ve istekleri saklayan sahte sunucu.
private actor Fake {
    private(set) var requests: [URLRequest] = []
    private var replies: [(String, Int)]
    init(_ replies: [(String, Int)]) { self.replies = replies }
    func reply(_ request: URLRequest) throws -> (Data, Int) {
        requests.append(request)
        guard !replies.isEmpty else { throw URLError(.notConnectedToInternet) }
        let next = replies.removeFirst()
        return (Data(next.0.utf8), next.1)
    }
    var paths: [String] { requests.map { $0.url!.lastPathComponent } }
}

private func client(_ fake: Fake) -> DexcomShareClient {
    DexcomShareClient(credentials: credentials) { try await fake.reply($0) }
}

private func session(_ digit: String) -> (String, Int) {
    ("\"22222222-2222-2222-2222-22222222222\(digit)\"", 200)
}
private let accountReply = ("\"\(account)\"", 200)
private let one = (#"[{"WT":"Date(1766498400000)","ST":"Date(1766498400000)","DT":"Date(1766498400000+0300)","Value":112,"Trend":"Flat"}]"#, 200)
private let expired = (#"{"Code":"SessionIdNotFound","Message":"x"}"#, 500)

@Test func girisYapipOlcumuOkur() async throws {
    let fake = Fake([accountReply, session("1"), one])
    let readings = try await client(fake).readings(minutes: 1440)
    #expect(readings == [GlucoseReading(time: Date(timeIntervalSince1970: 1_766_498_400), mgdl: 112, trend: .flat)])
    #expect(await fake.paths == ["AuthenticatePublisherAccount", "LoginPublisherAccountById", "ReadPublisherLatestGlucoseValues"])
    let requests = await fake.requests
    #expect(requests.allSatisfy { $0.url?.host == "shareous1.dexcom.com" && $0.url?.scheme == "https" && $0.httpMethod == "POST" })
    // Şifre yalnız gövdede gider, adreste görünmez.
    #expect(requests.allSatisfy { !$0.url!.absoluteString.contains("gizli") })
    let body = try JSONDecoder().decode([String: String].self, from: try #require(requests[0].httpBody))
    #expect(body["password"] == credentials.password)
    #expect(body["accountName"] == "ornek")
    #expect(requests[2].url!.query!.contains("maxCount=288"))
}

@Test func oturumYenidenKullanilirSuresiDolarsaBirKezYenilenir() async throws {
    let fake = Fake([accountReply, session("1"), one, one, expired, accountReply, session("2"), one])
    let share = client(fake)
    for _ in 0..<3 { #expect(try await share.readings(minutes: 1440).count == 1) }
    #expect(await fake.requests.count == 8)
    #expect(await fake.requests.last!.url!.query!.contains("222222222222"))
}

@Test func yeniOturumDaGecersizseDonguyeGirmez() async {
    let fake = Fake([accountReply, session("1"), expired, accountReply, session("2"), expired, one])
    await #expect(throws: SourceError.serviceChanged) { try await client(fake).readings(minutes: 1440) }
    #expect(await fake.requests.count == 6)
}

@Test func yanlisSifreTekrarDenenmez() async {
    let fake = Fake([(#"{"Code":"AccountPasswordInvalid","Message":"x"}"#, 500), accountReply])
    await #expect(throws: SourceError.badLogin) { try await client(fake).readings(minutes: 1440) }
    #expect(await fake.requests.count == 1)
}

@Test func sifirKimlikVeKopukBaglanti() async {
    let zero = Fake([("\"00000000-0000-0000-0000-000000000000\"", 200)])
    await #expect(throws: SourceError.badLogin) { try await client(zero).readings(minutes: 1440) }
    await #expect(throws: SourceError.offline) { try await client(Fake([])).readings(minutes: 1440) }
}

@Test(arguments: [
    (#"{"Code":"SSO_AuthenticateMaxAttemptsExceeded","Message":""}"#, SourceError.locked),
    (#"{"Code":"SSO_InternalError","Message":"Cannot Authenticate by AccountName"}"#, .badLogin),
    (#"{"Code":"SSO_InternalError","Message":"geçici"}"#, .serviceChanged),
    ("<html>", .serviceChanged),
]) func hataKodlari(body: String, expected: SourceError) async {
    await #expect(throws: expected) { try await client(Fake([(body, 500)])).readings(minutes: 1440) }
}

@Test func yanitBicimleri() throws {
    let text = #"[{"DT":"/Date(1766498700000+0300)/","Value":401,"Trend":3},{"WT":"Date(1766498400000)","Value":39,"Trend":"NotComputable"}]"#
    let readings = try parseShareReadings(Data(text.utf8))
    #expect(readings.map(\.mgdl) == [39, 401])
    #expect(readings[0].valueText == "DÜŞÜK (40 altı)")
    #expect(readings[0].trend == nil)
    #expect(readings[1].valueText == "YÜKSEK (400 üstü)")
    #expect(readings[1].trend?.arrow == "↗")
    #expect(try parseShareReadings(Data("[]".utf8)).isEmpty)
    #expect(throws: SourceError.serviceChanged) { try parseShareReadings(Data(#"[{"Value":100,"Trend":"Flat"}]"#.utf8)) }
}

@Test func eskiOlcumGuncelSayilmaz() {
    let now = Date(timeIntervalSince1970: 1_766_498_400)
    let reading = GlucoseReading(time: now.addingTimeInterval(-15 * 60), mgdl: 100, trend: nil)
    #expect(!reading.isStale(now: now))
    #expect(reading.isStale(now: now.addingTimeInterval(1)))
    #expect(reading.isStale(now: now.addingTimeInterval(-3600)))
}

@Test func sorguAraligi() {
    let now = Date(timeIntervalSince1970: 1_766_498_400)
    #expect(nextPoll(lastReading: now.addingTimeInterval(-120), now: now, failures: 0) == 195)
    #expect(nextPoll(lastReading: now.addingTimeInterval(-900), now: now, failures: 0) == 60)
    #expect(nextPoll(lastReading: nil, now: now, failures: 0) == 60)
    #expect((1...6).map { nextPoll(lastReading: now, now: now, failures: $0) } == [30, 60, 120, 240, 300, 300])
}

@Test func nightscoutOkur() async throws {
    let reply = """
    [{"sgv":145,"date":1766498700000,"direction":"SingleDown","type":"sgv"},{"sgv":145,"date":1766498700000,"direction":"SingleDown"},
     {"sgv":9,"date":1766498500000},{"sgv":150,"date":1766498400000,"direction":"NOT COMPUTABLE"}]
    """
    let fake = Fake([(reply, 200), ("", 401)])
    let login = try #require(NightscoutLogin(site: " ornek.example/ ", token: "okuma-1"))
    let source = NightscoutClient(login: login) { try await fake.reply($0) }
    let readings = try await source.readings(minutes: 1440)
    #expect(readings.map(\.mgdl) == [150, 145])
    #expect(readings.map(\.trend) == [nil, .down])
    let url = try #require(await fake.requests[0].url)
    #expect(url.absoluteString.hasPrefix("https://ornek.example/api/v1/entries/sgv.json?"))
    #expect(url.query()!.contains("token=okuma-1"))
    await #expect(throws: SourceError.badLogin) { try await source.readings(minutes: 1440) }
}

@Test func nightscoutAdresi() {
    #expect(NightscoutLogin(site: "http://ornek.example", token: "") == nil)
    #expect(NightscoutLogin(site: "", token: "") == nil)
    #expect(NightscoutLogin(site: "https://ornek.example/?token=x", token: " ")?.site.absoluteString == "https://ornek.example/")
    #expect(NightscoutLogin(site: "ornek.example", token: " ")?.token == nil)
}

@Test func girisSaklanipGeriOkunur() throws {
    for login in [SourceLogin.dexcom(credentials), .nightscout(try #require(NightscoutLogin(site: "ornek.example", token: "gizli")))] {
        #expect(try JSONDecoder().decode(SourceLogin.self, from: JSONEncoder().encode(login)) == login)
        #expect(!login.account.contains("gizli"))
    }
}

private final class StubSource: GlucoseSource {
    let result: Result<[GlucoseReading], SourceError>
    init(_ result: Result<[GlucoseReading], SourceError>) { self.result = result }
    func readings(minutes: Int) async throws -> [GlucoseReading] { try result.get() }
}

private func reading(_ minutesAgo: Double, _ now: Date, _ value: Int = 100) -> GlucoseReading {
    GlucoseReading(time: now.addingTimeInterval(-minutesAgo * 60), mgdl: value, trend: .flat)
}

@Test func kilitEkraniYeniOlcumuGosterirSonraEskiyeDoner() async {
    let now = Date(timeIntervalSince1970: 1_766_498_400)
    let fresh = reading(2, now)
    var saved = SavedSource(login: .dexcom(credentials), last: reading(7, now))
    let plan = await GlancePlan.make(saved: saved, source: { _ in StubSource(.success([fresh])) }, update: { $1(&saved) }, now: now)
    #expect(plan.entries.map(\.glance) == [.current(fresh), .stale(fresh)])
    #expect(plan.entries[1].date == fresh.time.addingTimeInterval(901))
    #expect(fresh.isStale(now: plan.entries[1].date))
    #expect(plan.refresh == now.addingTimeInterval(300))
    #expect(saved.last == fresh)
}

@Test func kilitEkraniBaglantiYoksaSonOlcumuKorur() async {
    let now = Date(timeIntervalSince1970: 1_766_498_400)
    var saved = SavedSource(login: .dexcom(credentials), last: reading(20, now))
    let offline = await GlancePlan.make(saved: saved, source: { _ in StubSource(.failure(.offline)) }, update: { $1(&saved) }, now: now)
    #expect(offline.entries.map(\.glance) == [.stale(reading(20, now))])
    #expect(offline.refresh != nil && saved.rejected == nil)
    saved.last = nil
    let empty = await GlancePlan.make(saved: saved, source: { _ in StubSource(.success([])) }, update: { $1(&saved) }, now: now)
    #expect(empty.entries.map(\.glance) == [.noData])
}

@Test func kilitEkraniReddedilenGirisiTekrarDenemez() async throws {
    var saved = SavedSource(login: .dexcom(credentials))
    var asked = 0
    for _ in 0..<3 {
        let plan = await GlancePlan.make(saved: saved, source: { _ in asked += 1; return StubSource(.failure(.badLogin)) }, update: { $1(&saved) })
        #expect(plan.entries.map(\.glance) == [.needsApp])
        #expect(plan.refresh == nil)
    }
    #expect(asked == 1)
    #expect(try JSONDecoder().decode(SavedSource.self, from: JSONEncoder().encode(saved)) == saved)
    let none = await GlancePlan.make(saved: nil, source: { _ in asked += 1; return StubSource(.success([])) }, update: { _, _ in })
    #expect(none.entries.map(\.glance) == [.needsApp] && asked == 1)
}

@Test func saatIkiHanelidir() throws {
    let time = Date(timeIntervalSince1970: 1_798_020_300)
    #expect(formatClock(time, timeZone: try #require(TimeZone(secondsFromGMT: 3 * 3600))) == "13:05")
    #expect(formatClock(time, timeZone: try #require(TimeZone(secondsFromGMT: -4 * 3600))) == "06:05")
}
