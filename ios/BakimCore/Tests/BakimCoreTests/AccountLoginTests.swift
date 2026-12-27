import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import Testing
@testable import BakimCore

// Uydurma yanıtlar; biçimleri açık kaynaklı projelerden alındı, gerçek bir hesapla denenmedi.

private func login(_ vendor: Vendor, _ personId: String? = nil, us: Bool = false) -> AccountLogin {
    AccountLogin(vendor: vendor, email: "ornek@example.com", password: "gizli+&ş", us: us, person: personId.map { _ in "Ada" }, personId: personId)
}
private func find(_ vendor: Vendor, _ fake: Fake) async throws -> [SourceLogin] {
    try await AccountLogin.findPeople(vendor, email: "ornek@example.com", password: "gizli+&ş", us: false) { try await fake.reply($0) }
}
private let now = Date(timeIntervalSince1970: Date.now.timeIntervalSince1970.rounded(.down))
private func ago(_ minutes: Double) -> Date { now.addingTimeInterval(-minutes * 60) }
private func stamp(_ time: Date) -> String { utcFormat("yyyy-MM-dd'T'HH:mm:ss").string(from: time) }
private func body(_ request: URLRequest) -> String { String(decoding: request.httpBody ?? Data(), as: UTF8.self) }

// Eversense

private let token = (#"{"access_token":"anahtar","expires_in":43199}"#, 200)
private func followed(_ value: Int, trend: Int = 4) -> (String, Int) {
    (#"[{"UserID":7,"UserName":"ada@example.com","firstName":"Ada","lastName":"Örnek","CurrentGlucose":\#(value),"GlucoseTrend":\#(trend),"CGTime":"\#(stamp(ago(1)))"}]"#, 200)
}
private func event(_ value: Double, _ minutes: Double, type: Int = 1) -> String {
    #"{"EventTypeID":\#(type),"Value":\#(value),"EventDate":"\#(stamp(ago(minutes)))"}"#
}
private func eversense(_ fake: Fake, us: Bool = false) -> EversenseClient { EversenseClient(login: login(.eversense, "7", us: us)) { try await fake.reply($0) } }

@Test func eversenseKisiyiBulurVeOlcumuOkur() async throws {
    var ada = login(.eversense, "7")
    ada.person = "Ada Örnek"
    #expect(try await find(.eversense, Fake([token, followed(120)])) == [.account(ada)])

    let events = [event(118, 6), event(119.6, 1), event(90, 11, type: 2), event(65535, 16), event(30, 21), event(450, 26)]
    let fake = Fake([token, followed(120), ("[\(events.joined(separator: ","))]", 200)])
    let readings = try await eversense(fake).readings(minutes: 1440)
    #expect(readings.map(\.mgdl) == [401, 39, 118, 120])
    #expect(readings.map(\.trend) == [nil, nil, nil, .slightUp])
    #expect(readings.last?.time == ago(1))
    let requests = await fake.requests
    #expect(requests[0].url?.absoluteString == "https://ousiamapialpha.eversensedms.com/connect/token")
    #expect(body(requests[0]).contains("password=gizli%2B%26%C5%9F"))
    #expect(requests[2].url!.absoluteString.hasPrefix("https://ousalphaapiservices.eversensedms.com/api/care/GetFollowingUserSensorGlucose?UserID=7&startDate="))
    #expect(requests.dropFirst().allSatisfy { $0.value(forHTTPHeaderField: "Authorization") == "Bearer anahtar" })

    let us = Fake([token, followed(120), ("[]", 200)])
    _ = try await eversense(us, us: true).readings(minutes: 60)
    #expect(await us.requests.prefix(2).map { $0.url?.host } == ["usiamapi.eversensedms.com", "usapialpha.eversensedms.com"])
}

@Test func eversenseBelirsizDegeriGostermez() async throws {
    let empty = ("[]", 200)
    for value in [0, 65535] { #expect(try await eversense(Fake([token, followed(value), empty])).readings(minutes: 1440).isEmpty) }
    await #expect(throws: SourceError.serviceChanged) { try await eversense(Fake([token, followed(1200), empty])).readings(minutes: 1440) }
    // 6 ve 7'nin yönü bölgeye göre ters olabilir.
    for trend in [0, 6, 7] { #expect(try await eversense(Fake([token, followed(120, trend: trend), empty])).readings(minutes: 1440).map(\.trend) == [nil]) }
    // Geçmiş bozuksa son ölçüm yine görünür; internet yoksa hata verilir.
    #expect(try await eversense(Fake([token, followed(120), ("<html>", 200)])).readings(minutes: 1440).map(\.mgdl) == [120])
    await #expect(throws: SourceError.offline) { try await eversense(Fake([token, followed(120)])).readings(minutes: 1440) }
    await #expect(throws: SourceError.noPerson) { try await eversense(Fake([token, empty])).readings(minutes: 1440) }
}

@Test func eversenseGirisHatalariVeOturum() async throws {
    let answers: [(String, Int, SourceError)] = [
        (#"{"error":"invalid_grant"}"#, 400, .badLogin), (#"{"error":"invalid_grant","error_code":5005}"#, 400, .locked),
        (#"{"error":"invalid_client"}"#, 400, .serviceChanged), ("", 503, .serviceChanged),
    ]
    for (text, status, expected) in answers {
        let fake = Fake([(text, status), token])
        await #expect(throws: expected) { try await find(.eversense, fake) }
        #expect(await fake.requests.count == 1)
    }
    await #expect(throws: SourceError.noPerson) { try await find(.eversense, Fake([token, ("[]", 200)])) }

    let client = eversense(Fake([token, ("", 401), token, followed(120), ("[]", 200), followed(121), ("[]", 200)]))
    #expect(try await client.readings(minutes: 60).map(\.mgdl) == [120])
    #expect(try await client.readings(minutes: 60).map(\.mgdl) == [121])
    let looping = Fake([token, ("", 401), token, ("", 401), token])
    await #expect(throws: SourceError.serviceChanged) { try await eversense(looping).readings(minutes: 60) }
    #expect(await looping.requests.count == 4)
}

// Medtrum

private let accepted = (#"{"res":"OK","uid":1}"#, 200)
private func status(_ glucose: Double, status: Int = 3) -> (String, Int) {
    (#"{"res":"OK","monitorlist":[{"username":"ada","alias":"","real_name":"Ada Örnek","sensor_status":{"glucose":\#(glucose),"glucoseRate":5,"status":\#(status),"updateTime":\#(Int(ago(1).timeIntervalSince1970))}}]}"#, 200)
}
private func history(_ records: String...) -> (String, Int) { (#"{"res":"OK","data":[\#(records.joined(separator: ","))]}"#, 200) }
private func record(_ minutes: Double, _ glucose: Double, _ status: String = "C") -> String {
    #"["1-2-3-4",\#(ago(minutes).timeIntervalSince1970),1.5,\#(glucose),"\#(status)",0]"#
}
private func medtrum(_ fake: Fake) -> MedtrumClient { MedtrumClient(login: login(.medtrum, "ada")) { try await fake.reply($0) } }

@Test func medtrumMmolDegeriniCevirir() async throws {
    var ada = login(.medtrum, "ada")
    ada.person = "Ada Örnek"
    #expect(try await find(.medtrum, Fake([accepted, status(6.2)])) == [.account(ada)])

    let fake = Fake([accepted, status(6.2), history(
        record(11, 10), record(6, 6.5), record(16, 5, "H"), record(21, 5, "XC"), record(26, 0), record(31, 2), record(36, 22.4), record(1, 6.2))])
    let readings = try await medtrum(fake).readings(minutes: 1440)
    #expect(readings.map(\.mgdl) == [401, 39, 180, 117, 112])
    #expect(readings.last?.trend == .down)
    let requests = await fake.requests
    #expect(requests[0].url?.absoluteString == "https://easyview.medtrum.eu/mobile/ajax/login")
    #expect(requests[2].url!.absoluteString.hasPrefix("https://easyview.medtrum.eu/mobile/ajax/download?flag=sg&st="))
    #expect(requests[2].url!.absoluteString.hasSuffix("&user_name=ada"))
}

@Test func medtrumBirimiBelirsizDegeriGostermez() async throws {
    // 112 mg/dL'yi mmol sanıp 2016 yapmaz.
    await #expect(throws: SourceError.serviceChanged) { try await medtrum(Fake([accepted, status(112), history()])).readings(minutes: 1440) }
    #expect(try await medtrum(Fake([accepted, status(6.2), history(record(6, 112))])).readings(minutes: 1440).map(\.mgdl) == [112])
    #expect(try await medtrum(Fake([accepted, status(6.2), (#"{"res":"ERR"}"#, 200)])).readings(minutes: 1440).map(\.mgdl) == [112])
    // Isınan veya kalibrasyon bekleyen sensör.
    for state in [2, 10] { #expect(try await medtrum(Fake([accepted, status(6.2, status: state), history()])).readings(minutes: 1440).isEmpty) }
}

@Test func medtrumGirisVeOturum() async throws {
    let refused = Fake([(#"{"res":"ERR","msg":"x"}"#, 200), accepted])
    await #expect(throws: SourceError.badLogin) { try await find(.medtrum, refused) }
    #expect(await refused.requests.count == 1)
    await #expect(throws: SourceError.noPerson) { try await find(.medtrum, Fake([accepted, (#"{"res":"OK","monitorlist":[]}"#, 200)])) }
    let renewed = Fake([accepted, (#"{"res":"ERR"}"#, 200), accepted, status(6.2), history()])
    #expect(try await medtrum(renewed).readings(minutes: 60).count == 1)
}

// twiist

private let signedIn = (#"{"AuthenticationResult":{"AccessToken":"anahtar","ExpiresIn":3600},"ChallengeParameters":{}}"#, 200)
private let adaId = "1111aaaa-1111-1111-1111-111111111111"
/// 2025-12-23 14:00 UTC
private let pumpNow = Date(timeIntervalSince1970: 1_766_498_400)
/// Python'un zlib ve struct modülleriyle üretildi: 14:00'te 123,45; 5 dakika arayla geriye 39, 0 ve 401 mg/dL.
private let records = "eyB7UdHSgIFhi8xFRRt+BoYO6YuKDEAQI3VRcckcBgYA"
private func packet(_ data: String, _ summary: String = "{}") -> Data {
    Data(#"{"status":{"glucoseHistory":{"data":"\#(data)"},"summary":\#(summary)}}"#.utf8)
}

@Test func twiistSikistirilmisGecmisiOkur() async throws {
    let overview = (#"[{"pwdId":"\#(adaId.uppercased())","pwdNickname":"Ada"}]"#, 200)
    let fake = Fake([signedIn, overview])
    #expect(try await find(.twiist, fake) == [.account(login(.twiist, adaId))])
    let sent = try #require(JSONSerialization.jsonObject(with: await fake.requests[0].httpBody!) as? [String: Any])
    #expect((sent["AuthParameters"] as? [String: String]) == ["USERNAME": "ornek@example.com", "PASSWORD": "gizli+&ş"])

    let readings = try twiistReadings(packet(records, #"{"lastGlucoseTrend":"FORTY_FIVE_DOWN","lastGlucoseDate":"2025-12-23T14:00:00.000Z"}"#))
    #expect(readings.map(\.mgdl) == [401, 39, 123])
    #expect(readings.map(\.trend) == [nil, nil, .slightDown])
    #expect(readings.last?.time == pumpNow)
}

@Test func twiistBozukVeriyiVeBelirsizYonuGostermez() throws {
    for blob in ["%%%", "AAAA", "eyB7UVFAnYEhMSk5BQA=", "eyB7UTGHiYEBAA==", "eyB7UdGBl5kBAA=="] {
        #expect(throws: SourceError.serviceChanged) { try twiistReadings(packet(blob)) }
    }
    #expect(try twiistReadings(packet("")).isEmpty)
    func trend(_ name: String, _ at: String) throws -> GlucoseReading.Trend? {
        try twiistReadings(packet(records, #"{"lastGlucoseTrend":"\#(name)","lastGlucoseDate":"\#(at)"}"#)).last?.trend
    }
    #expect(try trend("SingleUp", "2025-12-23T14:00:00") == .up)
    #expect(try trend("UP", "2025-12-23T17:00:00+03:00") == .up)
    for (name, at) in [("UP", "2025-12-23T13:50:00Z"), ("UP", "dün"), ("?", "2025-12-23T14:00:00Z")] { #expect(try trend(name, at) == nil) }
}

@Test func twiistGirisHatalari() async {
    let answers: [(String, Int, SourceError)] = [
        (#"{"__type":"com.amazon#NotAuthorizedException","message":"Incorrect username or password."}"#, 400, .badLogin),
        (#"{"__type":"NotAuthorizedException","message":"Password attempts exceeded"}"#, 400, .locked),
        (#"{"__type":"UserNotFoundException"}"#, 400, .badLogin), (#"{"__type":"PasswordResetRequiredException"}"#, 400, .actionNeeded),
        (#"{"__type":"ResourceNotFoundException"}"#, 400, .serviceChanged), (#"{"ChallengeName":"NEW_PASSWORD_REQUIRED"}"#, 200, .actionNeeded),
    ]
    for (text, status, expected) in answers { await #expect(throws: expected) { try await find(.twiist, Fake([(text, status)])) } }
    await #expect(throws: SourceError.serviceChanged) { try await find(.twiist, Fake([signedIn, (#"[{"pwdId":"../x"}]"#, 200)])) }
}

// Tandem

private actor Pages {
    private(set) var requests: [URLRequest] = []
    private var replies: [(String, Int, String?)]
    var now = pumpNow
    init(_ replies: [(String, Int, String?)]) { self.replies = replies }
    func reply(_ request: URLRequest) throws -> (Data, Int, URL?) {
        requests.append(request)
        guard !replies.isEmpty else { throw URLError(.notConnectedToInternet) }
        let next = replies.removeFirst()
        return (Data(next.0.utf8), next.1, next.2.flatMap(URL.init(string:)) ?? request.url)
    }
}
private final class Clock: @unchecked Sendable { var now = pumpNow }

private let istanbul = TimeZone(identifier: "Europe/Istanbul")!
private let claims = Data(#"{"pumperId":"p-1"}"#.utf8).base64EncodedString().replacingOccurrences(of: "=", with: "")
private let tandemSignIn: [(String, Int, String?)] = [
    ("<html>", 200, nil), (#"{"status":"SUCCESS"}"#, 200, nil),
    ("<html>", 200, "https://source.eu.tandemdiabetes.com/authorize/callback?code=k%2Bod&state=x"),
    (#"{"access_token":"anahtar","id_token":"x.\#(claims).y","expires_in":3600}"#, 200, nil),
]
private func pumps(newest: String = "2025-12-23T16:40:00", uploaded: String = "\"2025-12-23T13:41:00.1234567Z\"") -> (String, Int, String?) {
    (#"{"pumps":[{"assignmentId":"\#(adaId.replacingOccurrences(of: "a", with: "b"))","maxDateOfEvents":"2024-01-01T10:00:00","lastUploadDate":"2024-01-01T07:00:00Z"},{"assignmentId":"\#(adaId)","maxDateOfEvents":"\#(newest)","lastUploadDate":\#(uploaded)}]}"#, 200, nil)
}
private func cgm(_ sequence: Int, _ local: String, _ value: Int, status: Int = 0, rate: Int = 0, code: Int = 399, seconds: Int = 0) -> String {
    #"{"eventCode":\#(code),"sequenceGroup":0,"sequenceNumber":"\#(sequence)","pumpDateTime":"\#(local)","eventProperties":{"glucoseValueStatus":\#(status),"currentGlucoseDisplayValue":\#(value),"egvTimeStamp":\#(seconds),"rate":\#(rate)}}"#
}
private func logs(_ events: String..., changes: String = "") -> String { #"{"events":[\#(events.joined(separator: ","))],"clockChanges":[\#(changes)]}"# }
private func parseLogs(_ text: String) throws -> [GlucoseReading] { try tandemReadings(Fields(json: Data(text.utf8)), zone: istanbul) }
private func tandem(_ pages: Pages, _ clock: Clock = Clock()) -> TandemClient {
    TandemClient(login: login(.tandem), zone: istanbul, clock: { clock.now }) { try await pages.reply($0) }
}

@Test func tandemGirisYapipSonYuklenenOlcumleriOkur() async throws {
    let body = (logs(cgm(1, "2025-12-23T16:35:00", 110), cgm(2, "2025-12-23T16:40:00", 121, rate: 12), cgm(3, "2025-12-22T10:00:00", 90)), 200, nil as String?)
    let pages = Pages(tandemSignIn + [pumps(), body, pumps(), body]), clock = Clock()
    let client = tandem(pages, clock)
    let readings = try await client.readings(minutes: 1440)
    #expect(readings.map(\.mgdl) == [110, 121])
    #expect(readings.last?.trend == .slightUp)
    #expect(readings.last?.time == Date(timeIntervalSince1970: 1_766_497_200))
    // Yirmi dakikalık ölçüm güncel gösterilmez.
    #expect(readings.last?.isStale(now: clock.now) == true)
    let requests = await pages.requests
    #expect(String(decoding: requests[3].httpBody!, as: UTF8.self).contains("&code=k%2Bod&"))
    #expect(requests[2].url!.absoluteString.hasPrefix("https://tdcservices.eu.tandemdiabetes.com/accounts/api/connect/authorize?client_id=1519e414"))
    #expect(requests[4].url?.absoluteString == "https://source.eu.tandemdiabetes.com/api/reports/bff/pumper/p-1")
    #expect(requests[5].url!.absoluteString.contains("/pump-logs/\(adaId)?pumperId=p-1&startDate=2025-12-22T00"))

    // Site her dakika okunmaz.
    clock.now = pumpNow.addingTimeInterval(300)
    #expect(try await client.readings(minutes: 1440) == readings)
    #expect(await pages.requests.count == 6)
    clock.now = pumpNow.addingTimeInterval(601)
    _ = try await client.readings(minutes: 1440)
    #expect(await pages.requests.count == 8)
}

@Test func tandemSaatiBelirsizOlcumuGostermez() async throws {
    #expect(try await tandem(Pages(tandemSignIn + [pumps(), (logs(), 200, nil)])).readings(minutes: 1440).isEmpty)
    // Pompanın saati 20 dakika ileri: eski ölçüm yeni görünürdü.
    await #expect(throws: SourceError.pumpClock) { try await tandem(Pages(tandemSignIn + [pumps(newest: "2025-12-23T17:01:00")])).readings(minutes: 60) }
    await #expect(throws: SourceError.serviceChanged) { try await tandem(Pages(tandemSignIn + [pumps(uploaded: "null")])).readings(minutes: 60) }
    #expect(!SourceError.pumpClock.needsSignIn)
    // Saat değişikliğinden önceki kayıtlar okunmaz.
    let changed = logs(cgm(1, "2025-12-23T16:35:00", 110), cgm(5, "2025-12-23T16:40:00", 121), changes: #"{"sequenceNumber":3}"#)
    #expect(try parseLogs(changed).map(\.mgdl) == [121])
}

@Test func tandemOlcumBicimleri() throws {
    func one(_ value: Int, status: Int = 0, rate: Int = 0, code: Int = 399, seconds: Int = 0) throws -> GlucoseReading? {
        try parseLogs(logs(cgm(1, "2025-12-23T16:40:00", value, status: status, rate: rate, code: code, seconds: seconds))).first
    }
    #expect(try [one(0, status: 1), one(0, status: 2), one(30), one(420), one(100, status: 3)].map { $0?.mgdl } == [401, 39, 39, 401, nil])
    #expect(try one(100, code: 16) == nil)
    #expect(throws: SourceError.serviceChanged) { try one(4000) }
    let trends = try [30, 20, 10, -9, -10, -20, -30, 127].map { try one(100, rate: $0)?.trend }
    #expect(trends == [.doubleUp, .up, .slightUp, .flat, .slightDown, .down, .doubleDown, nil])
    // 2008'den beri, pompanın duvar saatiyle: 16:30. Sonradan tamamlanan ölçüm kendi saatine yazılır.
    let local = 1_766_507_400 - 1_199_145_600
    #expect(try one(100, seconds: local)?.time == Date(timeIntervalSince1970: 1_766_496_600))
    #expect(try one(100, seconds: local + 3600)?.time == Date(timeIntervalSince1970: 1_766_497_200))
}

@Test func tandemGirisHatalari() async {
    let page = tandemSignIn[0]
    let cases: [([(String, Int, String?)], SourceError)] = [
        ([page, ("", 401, nil)], .badLogin), ([page, (#"{"status":"FAILED"}"#, 200, nil)], .badLogin),
        ([page, (#"{"status":"LOCKED_OUT"}"#, 200, nil)], .locked), ([page, ("<html>", 200, nil)], .serviceChanged),
        ([page, tandemSignIn[1], ("<html>", 200, nil)], .serviceChanged),
    ]
    for (replies, expected) in cases {
        let pages = Pages(replies)
        await #expect(throws: expected) { try await tandem(pages).readings(minutes: 60) }
        #expect(await pages.requests.count == replies.count)
    }
}

// Ortak

@Test func hesapGirisiSaklanirFormYalnizAyniHesaptaKullanir() throws {
    let ada = SourceLogin.account(login(.eversense, "7", us: true))
    #expect(try JSONDecoder().decode(SavedSource.self, from: JSONEncoder().encode(SavedSource(login: ada))).login == ada)

    var draft = SourceDraft(saved: ada, name: "Kızım")
    #expect(draft.region == .us && draft.request == .login(ada))
    #expect(draft.chosenName(for: ada) == "Kızım")
    #expect(draft.chosenName(for: .account(login(.eversense, "8", us: true))) == nil)
    // Şifre başka bölgenin sunucusuna veya başka hesaba gitmez.
    draft.region = .outsideUS
    #expect(!draft.complete)
    draft.region = .us
    draft.account = "baska@example.com"
    #expect(!draft.complete)
    draft.choose(.medtrum)
    #expect(!draft.complete)

    var fresh = SourceDraft()
    fresh.choose(.tandem)
    (fresh.account, fresh.secret) = (" a@example.com ", "x")
    #expect(fresh.request == .login(.account(AccountLogin(vendor: .tandem, email: "a@example.com", password: "x", us: false))))
    fresh.choose(.eversense)
    (fresh.account, fresh.secret, fresh.region) = ("a@example.com", "x", .us)
    #expect(fresh.request == .people(.eversense, email: "a@example.com", password: "x", us: true))
}

@Test func denenmemisKaynakBunuYazarVeGirisiSunucuyaGitmez() {
    for vendor in Vendor.allCases {
        let untried = [.eversense, .medtrum, .twiist, .tandem, .glooko].contains(vendor)
        #expect((vendor.untriedNote != nil) == untried && vendor.via.contains("henüz denenmedi") == untried)
        #expect(vendor.updatesRemotely != untried)
        if untried { #expect(LivePushRequest(.account(login(vendor)), startToken: nil) == nil) }
    }
}
