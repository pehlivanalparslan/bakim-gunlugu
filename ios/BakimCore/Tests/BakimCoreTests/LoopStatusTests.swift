import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import Testing
@testable import BakimCore

// Android'deki LoopStatusTest.kt ile aynı kayıtlar.

private let now = date("2026-12-23T12:00:00Z")

private func status(_ json: String, changes: String = "") throws -> LoopStatus {
    try parseLoopStatus([Data("[\(json)]".utf8)], changes: Data("[\(changes)]".utf8), now: now)
}

@Test func loopKaydiOkunur() throws {
    let result = try status("""
    {"device":"loop://iPhone","created_at":"2026-12-23T11:52:01Z","loop":{"name":"Loop","timestamp":"2026-12-23T11:52:00Z","iob":{"timestamp":"2026-12-23T11:50:00Z","iob":2.5},"cob":{"timestamp":"2026-12-23T11:52:00Z","cob":30}}},
    {"device":"loop://iPhone","created_at":"2026-12-23T11:57:01Z","pump":{"iob":{"iob":9}},"loop":{"name":"Loop","timestamp":"2026-12-23T11:57:00Z","iob":{"timestamp":"2026-12-23T11:55:00Z","iob":-0.35},"cob":{"timestamp":"2026-12-23T11:57:00Z","cob":0},"enacted":{"rate":0,"received":true},"predicted":{"values":[100,101]}}},
    {"device":"uploader","created_at":"2026-12-23T11:59:00Z","uploader":{"battery":80}}
    """)
    #expect(result.lastRun == date("2026-12-23T11:57:00Z"))
    #expect(result.insulin == LoopStatus.Reported(value: -0.35, time: date("2026-12-23T11:55:00Z")))
    // Sıfır "bilinmiyor" değildir.
    #expect(result.carbs?.value == 0)
    #expect(!result.failedSince && !result.stopped(now: now))
}

@Test func onBesDakikadanUzunAraDurduSayilir() throws {
    let result = try status("""
    {"created_at":"2026-12-23T11:45:00Z","loop":{"timestamp":"2026-12-23T11:45:00Z","iob":{"timestamp":"2026-12-23T11:45:00Z","iob":1}}}
    """)
    #expect(!result.stopped(now: now))
    #expect(result.stopped(now: now.addingTimeInterval(1)))
    #expect(result.insulin?.isStale(now: now.addingTimeInterval(1)) == true)
}

@Test func hataliDenemeCalismaSayilmaz() throws {
    let result = try status("""
    {"created_at":"2026-12-23T11:40:00Z","loop":{"timestamp":"2026-12-23T11:40:00Z"}},
    {"created_at":"2026-12-23T11:50:00Z","loop":{"timestamp":"2026-12-23T11:50:00Z","enacted":{"received":false}}},
    {"created_at":"2026-12-23T11:55:00Z","loop":{"timestamp":"2026-12-23T11:55:00Z","failureReason":"pumpError"}}
    """)
    #expect(result.lastRun == date("2026-12-23T11:40:00Z"))
    #expect(result.failedSince && result.stopped(now: now))
    let recovered = try status("""
    {"created_at":"x","loop":{"timestamp":"2026-12-23T11:58:00Z"}},{"loop":{"timestamp":"2026-12-23T11:55:00Z","failureReason":"x"}}
    """)
    #expect(!recovered.failedSince)
    let never = try status("""
    {"loop":{"timestamp":"2026-12-23T11:55:00Z","failureReason":"x"}}
    """)
    #expect(never.lastRun == nil && never.stopped(now: now))
}

@Test func openapsTurevleriOkunur() throws {
    // AndroidAPS önerinin saatini yazmaz; kaydın saati kullanılır.
    let android = try status("""
    {"device":"openaps://AndroidAPS","created_at":"2026-12-23T11:56:00Z","openaps":{"suggested":{"COB":12.5},"iob":{"iob":"1.4","time":"2026-12-23T11:55:30Z"}}}
    """)
    #expect(android.lastRun == date("2026-12-23T11:56:00Z"))
    #expect(android.carbs?.value == 12.5 && android.insulin?.value == 1.4)
    let list = try status("""
    {"created_at":"2026-12-23T11:56:00Z","openaps":{"iob":[{"iob":0.7,"timestamp":"2026-12-23T11:56:00Z"},{"iob":0.6}],"enacted":{"timestamp":"2026-12-23T11:51:00Z","received":true,"COB":5}}}
    """)
    #expect(list.insulin?.value == 0.7)
    #expect(list.lastRun == date("2026-12-23T11:51:00Z"))
}

@Test func gelecektekiBosVeBozukLoopKaydi() throws {
    let future = try status("""
    {"created_at":"2026-12-23T13:00:00Z","loop":{"timestamp":"2026-12-23T13:00:00Z","iob":{"iob":3}}}
    """)
    #expect(future.lastRun == nil && future.insulin == nil)
    let empty = try status("")
    #expect(empty == LoopStatus(lastRun: nil, failedSince: false, insulin: nil, carbs: nil, sensorAt: nil, setAt: nil))
    #expect(!empty.stopped(now: now))
    #expect(throws: SourceError.serviceChanged) { try parseLoopStatus([Data("{".utf8)], changes: Data("[]".utf8), now: now) }
}

@Test func sensorVeSetYasi() throws {
    let result = try status("", changes: """
    {"eventType":"Sensor Start","created_at":"2026-12-13T08:00:00Z"},{"eventType":"Sensor Change","created_at":"2026-12-20T08:00:00.000Z"},
    {"eventType":"Site Change","created_at":"2026-12-23T01:30:00+03:00"},{"eventType":"Site Change","created_at":"2026-12-23T10:00:00Z","isValid":false},{"eventType":"Sensor Stop","created_at":"2026-12-22T10:00:00Z"}
    """)
    #expect(formatDays(from: try #require(result.sensorAt), now: now) == "3 gün 4 saat")
    #expect(formatDays(from: try #require(result.setAt), now: now) == "13 saat")
}

@Test func loopDurumuYalnizOkumaIstegidir() async throws {
    let fake = Fake([(#"[{"loop":{"timestamp":"2026-12-23T11:59:00Z"}}]"#, 200), ("[]", 200), ("[]", 200), ("", 401)])
    let login = try #require(NightscoutLogin(site: "ornek.example", token: "okuma-1"))
    let source = NightscoutClient(login: login) { try await fake.reply($0) }
    #expect(try await source.loopStatus(now: now).lastRun == date("2026-12-23T11:59:00Z"))
    let requests = await fake.requests
    #expect(requests.allSatisfy { $0.httpMethod == "GET" && $0.httpBody == nil })
    let items = requests.map { URLComponents(url: $0.url!, resolvingAgainstBaseURL: false)!.queryItems! }
    #expect(requests.map { $0.url!.lastPathComponent } == ["devicestatus.json", "devicestatus.json", "treatments.json"])
    #expect(items[0] == [
        URLQueryItem(name: "find[created_at][$gte]", value: "2026-12-22T12:00:00Z"), URLQueryItem(name: "find[loop][$exists]", value: "true"),
        URLQueryItem(name: "count", value: "36"), URLQueryItem(name: "token", value: "okuma-1"),
    ])
    #expect(items[1].contains { $0.name == "find[openaps][$exists]" })
    #expect(items[2].contains(URLQueryItem(name: "find[eventType]", value: "/^(Sensor|Site) /")))
    await #expect(throws: SourceError.badLogin) { try await source.loopStatus(now: now) }
}
