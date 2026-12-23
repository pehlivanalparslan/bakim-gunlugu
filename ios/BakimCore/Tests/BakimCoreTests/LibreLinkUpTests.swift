import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import Testing
@testable import BakimCore

private let ada = "11111111-1111-1111-1111-111111111111"
private let deniz = "22222222-2222-2222-2222-22222222222a"
/// "abc" metninin bilinen SHA-256 özeti.
private let abcHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

private let loggedIn = (#"{"status":0,"data":{"user":{"id":"abc"},"authTicket":{"token":"anahtar","expires":1,"duration":1}}}"#, 200)
private let onePerson = (#"{"status":0,"data":[{"patientId":"\#(ada)","firstName":"Ada","lastName":"Örnek"}]}"#, 200)

private func redirect(_ region: String) -> (String, Int) {
    (#"{"status":0,"data":{"redirect":true,"region":"\#(region)"}}"#, 200)
}

private func signIn(_ fake: Fake) async throws -> [LibreLogin] {
    try await LibreLogin.signIn(email: "ornek@example.com", password: "gizli", send: { try await fake.reply($0) })
}

private func stamp(_ date: Date) -> String {
    let format = DateFormatter()
    format.locale = Locale(identifier: "en_US_POSIX")
    format.timeZone = TimeZone(secondsFromGMT: 0)
    format.dateFormat = "M/d/yyyy h:mm:ss a"
    return format.string(from: date)
}

private func item(_ time: String, _ value: Double, _ extra: String = "") -> String {
    #"{"FactoryTimestamp":"\#(time)","Timestamp":"1/1/2020 1:00:00 AM","ValueInMgPerDl":\#(value)\#(extra)}"#
}

private func parse(latest: String, graph: [String] = []) throws -> [GlucoseReading] {
    let text = #"{"connection":{"glucoseMeasurement":\#(latest)},"graphData":[\#(graph.joined(separator: ","))]}"#
    return try libreReadings(JSONDecoder().decode(LibreGraph.self, from: Data(text.utf8)))
}

@Test func libreBolgeyeYonlenirVeKisiyiBulur() async throws {
    let fake = Fake([redirect("de"), loggedIn, onePerson])
    let login = try #require(try await signIn(fake).first)
    #expect(login.person == "Ada Örnek")
    let requests = await fake.requests
    #expect(requests.map { $0.url!.absoluteString } == [
        "https://api-eu.libreview.io/llu/auth/login", "https://api-de.libreview.io/llu/auth/login",
        "https://api-de.libreview.io/llu/connections",
    ])
    #expect(try JSONDecoder().decode([String: String].self, from: try #require(requests[1].httpBody))
        == ["email": "ornek@example.com", "password": "gizli"])
    #expect(requests[2].value(forHTTPHeaderField: "Authorization") == "Bearer anahtar")
    #expect(requests[2].value(forHTTPHeaderField: "Account-Id") == abcHash)
    #expect(requests.allSatisfy { $0.value(forHTTPHeaderField: "version") != nil && $0.value(forHTTPHeaderField: "product") != nil })

    // Saklanan kayıtta şifre yoktur; hesap ve kişi adı görünür.
    let saved = try JSONEncoder().encode(SourceLogin.libre(login))
    #expect(try JSONDecoder().decode(SourceLogin.self, from: saved) == .libre(login))
    #expect(!String(decoding: saved, as: UTF8.self).contains("gizli"))
    #expect(SourceLogin.libre(login).account == "ornek@example.com")
    #expect(SourceLogin.libre(login).person == "Ada Örnek")
}

@Test(arguments: ["kotu.example/", "de.kotu", "", "x@y", "çok"])
func libreSifresiBaskaAlanAdinaGitmez(region: String) async {
    let fake = Fake([redirect(region), loggedIn, onePerson])
    await #expect(throws: SourceError.serviceChanged) { try await signIn(fake) }
    #expect(await fake.requests.count == 1)
}

@Test func libreYonlendirmeDonguyeGirmez() async {
    let fake = Fake(Array(repeating: redirect("eu"), count: 9))
    await #expect(throws: SourceError.serviceChanged) { try await signIn(fake) }
    #expect(await fake.requests.count == 3)
}

@Test(arguments: [
    (#"{"status":2,"error":{"message":"notAuthenticated"}}"#, 200, SourceError.badLogin),
    (#"{"status":429,"data":{"code":60,"data":{"failures":3,"interval":60,"lockout":300},"message":"locked"}}"#, 200, .locked),
    ("", 429, .locked),
    (#"{"status":4,"data":{"step":{"type":"tou","componentName":"AcceptDocument"}}}"#, 200, .actionNeeded),
    (#"{"status":920,"data":{"minimumVersion":"9.0.0"}}"#, 403, .serviceChanged),
    (#"{"status":0,"data":{}}"#, 200, .serviceChanged),
    ("<html>", 200, .serviceChanged),
]) func libreGirisHatalari(body: String, http: Int, expected: SourceError) async {
    let fake = Fake([(body, http), loggedIn])
    await #expect(throws: expected) { try await signIn(fake) }
    #expect(await fake.requests.count == 1)
}

@Test func libreTakipEdilenKisiler() async throws {
    await #expect(throws: SourceError.noPerson) { try await signIn(Fake([loggedIn, (#"{"status":0,"data":[]}"#, 200)])) }
    let two = #"{"status":0,"data":[{"patientId":"\#(ada)","firstName":"Ada"},{"patientId":"\#(deniz)","firstName":"Deniz"}]}"#
    let people = try await signIn(Fake([loggedIn, (two, 200)]))
    #expect(people.map(\.person) == ["Ada", "Deniz"])

    // Yalnız seçilen kişinin verisi istenir, yeniden giriş yapılmaz.
    let now = Date.now
    let reply = #"{"status":0,"data":{"connection":{"glucoseMeasurement":\#(item(stamp(now), 110, #","TrendArrow":3"#))},"graphData":[\#(item(stamp(now.addingTimeInterval(-7200)), 90))]}}"#
    let fake = Fake([(reply, 200), (reply, 200)])
    let source = LibreLinkUpClient(login: people[1]) { try await fake.reply($0) }
    #expect(try await source.readings(minutes: 1440).map(\.mgdl) == [90, 110])
    #expect(try await source.readings(minutes: 60).map(\.mgdl) == [110])
    let requests = await fake.requests
    #expect(requests.map { $0.url!.path } == Array(repeating: "/llu/connections/\(deniz)/graph", count: 2))
    #expect(requests[0].value(forHTTPHeaderField: "Authorization") == "Bearer anahtar")
    #expect(requests[0].value(forHTTPHeaderField: "Account-Id") == abcHash)
}

@Test(arguments: [(401, SourceError.sessionEnded, true), (429, .serviceChanged, false), (403, .serviceChanged, false)])
func libreOkumaHatalari(http: Int, expected: SourceError, stops: Bool) async throws {
    let login = try #require(try await signIn(Fake([loggedIn, onePerson])).first)
    let fake = Fake([("{}", http)])
    await #expect(throws: expected) { try await LibreLinkUpClient(login: login) { try await fake.reply($0) }.readings(minutes: 60) }
    #expect(expected.needsSignIn == stops)
}

@Test func libreOlcumleri() throws {
    let readings = try parse(
        latest: item("12/23/2025 2:00:00 PM", 145, #","TrendArrow":1"#),
        graph: [item("12/23/2025 2:00:00 PM", 145), item("12/23/2025 12:05:00 PM", 40, #","isLow":true"#),
                item("12/23/2025 12:05:00 AM", 400, #","isHigh":true"#), item("12/23/2025 1:00:00 PM", 60, #","isLow":true"#)])
    // Aynı ölçüm iki kez gelirse yönü olan kalır. Saat UTC'dir; telefonun saati kullanılmaz.
    #expect(readings.map(\.mgdl) == [401, 39, 60, 145])
    #expect(readings.map(\.trend) == [nil, nil, nil, .down])
    #expect(readings[3].time == Date(timeIntervalSince1970: 1_766_498_400))
    #expect(readings[0].time == Date(timeIntervalSince1970: 1_766_448_300))

    let arrows = try (0...6).map { try parse(latest: item("12/23/2025 2:00:00 PM", 100, #","TrendArrow":\#($0)"#))[0].trend }
    #expect(arrows == [nil, .down, .slightDown, .flat, .slightUp, .up, nil])
    #expect(try parse(latest: "null").isEmpty)
    #expect(throws: SourceError.serviceChanged) { try parse(latest: item("2025-12-23T14:00:00Z", 100)) }
    #expect(throws: SourceError.serviceChanged) { try parse(latest: item("12/23/2025 2:00:00 PM", 0)) }
}
