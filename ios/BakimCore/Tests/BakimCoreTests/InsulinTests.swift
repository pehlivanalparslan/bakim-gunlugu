import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import Testing
@testable import BakimCore

private let now = date("2026-12-23T12:00:00Z")
private let dayAgo = now.addingTimeInterval(-86_400)

private func log(_ json: String, limit: Int = 2000) throws -> InsulinLog {
    try parseTreatments(Data("[\(json)]".utf8), since: dayAgo, to: now, now: now, limit: limit)
}

@Test func bolusVerilenIstenenVeOtomatik() throws {
    let result = try log("""
    {"_id":"a","eventType":"Correction Bolus","created_at":"2026-12-23T11:00:00.000Z","insulin":1.8,"programmed":5,"enteredBy":"loop://iPhone","carbs":null},
    {"_id":"b","eventType":"Correction Bolus","created_at":"2026-12-23T14:30:00+03:00","insulin":0.15,"programmed":0.15,"automatic":true},
    {"_id":"c","eventType":"Correction Bolus","created_at":"2026-12-23T10:00:00Z","insulin":0.2,"type":"SMB","isSMB":true},
    {"_id":"d","eventType":"Combo Bolus","created_at":"2026-12-23T09:00:00Z","insulin":"2.5"}
    """)
    #expect(result.boluses.map(\.id) == ["b", "a", "c", "d"])
    #expect(result.boluses.map(\.title) == ["Otomatik bolus", "Bolus", "Otomatik bolus", "Yayma bolus"])
    #expect(result.boluses.map(\.amountText) == [
        "0,15 ünite", "1,8 ünite (5 ünite istenmişti)", "0,2 ünite", "2,5 ünite · yayılan kısım dahil olmayabilir",
    ])
    #expect(result.boluses[1].enteredBy == "loop://iPhone")
    #expect(!result.incomplete)
}

@Test func bilinmeyenMiktarSifirGosterilmez() throws {
    let result = try log("""
    {"_id":"a","eventType":"Correction Bolus","created_at":"2026-12-23T11:00:00Z","insulin":null,"programmed":3},
    {"_id":"b","eventType":"Bolus","created_at":"2026-12-23T10:00:00Z","insulin":0},
    {"_id":"c","eventType":"Meal Bolus","created_at":"2026-12-23T09:00:00Z","insulin":null,"carbs":40},
    {"_id":"d","eventType":"Note","created_at":"2026-12-23T08:00:00Z","insulin":null}
    """)
    #expect(result.boluses.map(\.units) == [nil, nil])
    #expect(result.boluses[0].amountText == "Verilen miktar bilinmiyor (3 ünite istenmişti)")
}

@Test func silinenTekrarlananVeGelecektekiKayit() throws {
    let result = try log("""
    {"_id":"1","syncIdentifier":"x","eventType":"Bolus","created_at":"2026-12-23T11:00:00Z","insulin":1},
    {"_id":"2","syncIdentifier":"x","eventType":"Bolus","created_at":"2026-12-23T11:00:00Z","insulin":1},
    {"_id":"3","eventType":"Bolus","created_at":"2026-12-23T10:00:00Z","insulin":4,"isValid":false},
    {"_id":"4","eventType":"Bolus","created_at":"2026-12-23T13:00:00Z","insulin":4},
    {"_id":"5","eventType":"Bolus","created_at":"2026-12-22T11:59:00Z","insulin":4}
    """)
    #expect(result.boluses.map(\.id) == ["x"])
}

@Test func yeniBazalEskisininYerineGecer() throws {
    let result = try log("""
    {"_id":"a","eventType":"Temp Basal","created_at":"2026-12-23T11:50:00Z","absolute":0,"duration":30},
    {"_id":"b","eventType":"Temp Basal","created_at":"2026-12-23T11:30:00Z","rate":1.25,"duration":30},
    {"_id":"c","eventType":"Temp Basal","created_at":"2026-12-23T10:00:00Z","percent":-50,"duration":30},
    {"_id":"d","eventType":"Temp Basal","created_at":"2026-12-22T11:45:00Z","absolute":0.8,"duration":30},
    {"_id":"e","eventType":"Temp Basal","created_at":"2026-12-22T11:00:00Z","absolute":0.8,"duration":30}
    """)
    #expect(result.basals.map(\.id) == ["a", "b", "c", "d"])
    #expect(result.basals.map(\.rateText) == ["0 ünite/saat", "1,25 ünite/saat", "programlı bazalın %50 kadarı", "0,8 ünite/saat"])
    #expect(result.basals[1].end == date("2026-12-23T11:50:00Z"))
    #expect(result.currentBasal(now: now)?.id == "a")
    #expect(result.currentBasal(now: now.addingTimeInterval(20 * 60)) == nil)
    #expect(result.boluses.isEmpty)
}

@Test func sifirSureliKayitVePompaDurdurmaBazaliBitirir() throws {
    let cancelled = try log("""
    {"_id":"a","eventType":"Temp Basal","created_at":"2026-12-23T11:55:00Z","duration":0},
    {"_id":"b","eventType":"Temp Basal","created_at":"2026-12-23T11:40:00Z","absolute":2,"duration":60}
    """)
    #expect(cancelled.currentBasal(now: now) == nil)
    #expect(cancelled.basals.map(\.end) == [date("2026-12-23T11:55:00Z")])

    let suspended = """
    {"_id":"b","eventType":"Suspend Pump","created_at":"2026-12-23T11:50:00Z"},
    {"_id":"a","eventType":"Temp Basal","created_at":"2026-12-23T11:40:00Z","absolute":2,"duration":60}
    """
    #expect(try log(suspended).currentBasal(now: now)?.rate == .suspended)
    let resumed = try log(#"{"_id":"c","eventType":"Resume Pump","created_at":"2026-12-23T11:58:00Z"},"# + suspended)
    #expect(resumed.currentBasal(now: now) == nil)
    #expect(resumed.basals.first?.end == date("2026-12-23T11:58:00Z"))
}

@Test func eksikListeBelirtilir() throws {
    let bolus = #"{"_id":"a","eventType":"Bolus","created_at":"2026-12-23T11:00:00Z","insulin":1}"#
    #expect(try log(bolus, limit: 1).incomplete)
    let undated = try log(#"{"_id":"a","eventType":"Bolus","created_at":"dün","insulin":1}"#)
    #expect(undated.incomplete && undated.boluses.isEmpty)
    #expect(throws: SourceError.serviceChanged) { try log("<") }
}

@Test func insulinIstegiVeYetki() async throws {
    let fake = Fake([("[]", 200), ("", 401)])
    let login = try #require(NightscoutLogin(site: "ornek.example", token: "okuma-1"))
    let source = NightscoutClient(login: login) { try await fake.reply($0) }
    let to = now.addingTimeInterval(1)
    #expect(try await source.insulin(from: now, to: to) == InsulinLog(boluses: [], basals: [], incomplete: false, from: now, to: to))
    let request = await fake.requests[0]
    #expect(request.httpMethod == "GET")
    #expect(request.url!.absoluteString.hasPrefix("https://ornek.example/api/v1/treatments.json?"))
    let query = request.url!.query()!
    #expect(query.contains("token=okuma-1") && query.contains("2026-12-23T00:00:00Z") && query.contains("2026-12-24T00:00:01Z") && query.contains("count=2000"))
    await #expect(throws: SourceError.badLogin) { try await source.insulin(from: now, to: to) }
}

@Test func siteyeYazanUygulamaDurduysaSonrasiBilinmiyorSayilir() async throws {
    let now = Date(timeIntervalSince1970: Date.now.timeIntervalSince1970.rounded(.down))
    let login = try #require(NightscoutLogin(site: "ornek.example", token: ""))
    func ago(_ minutes: Double) -> Date { now.addingTimeInterval(-minutes * 60) }
    func status(_ minutes: Double) -> (String, Int) { (#"[{"created_at":"\#(ago(minutes).formatted(.iso8601))","loop":{}}]"#, 200) }
    func sugar(_ minutes: Double) -> (String, Int) { (#"[{"date":\#(Int(ago(minutes).timeIntervalSince1970) * 1000),"sgv":120}]"#, 200) }
    func bolus(_ minutes: Double) -> (String, Int) { (#"[{"_id":"a","eventType":"Bolus","created_at":"\#(ago(minutes).formatted(.iso8601))","insulin":1}]"#, 200) }
    let none = ("[]", 200)
    func until(_ replies: (String, Int)...) async throws -> Date {
        let fake = Fake(replies)
        return try await NightscoutClient(login: login) { try await fake.reply($0) }.insulin(from: ago(1440), to: now).to
    }
    #expect(try await until(none, status(4), none) == now)
    // Döngü durduysa şekerin sürmesi dozların geldiğini göstermez.
    #expect(try await until(none, status(40), none) == ago(40))
    #expect(try await until(bolus(20), none, status(40)) == ago(20))
    // Köprüyle gelen kayıtta durum yazılmaz.
    #expect(try await until(bolus(200), none, none, sugar(6)) == now)
    #expect(try await until(bolus(200), none, none, sugar(50)) == ago(50))
    #expect(try await until(none, none, none, none) == ago(1440))
}

@Test func yalnizNightscoutInsulinVerir() throws {
    let nightscout = SourceLogin.nightscout(try #require(NightscoutLogin(site: "ornek.example", token: "")))
    #expect(nightscout.makeSource() is any InsulinSource)
    let dexcom = SourceLogin.dexcom(DexcomCredentials(username: "a", password: "b", region: .outsideUS))
    #expect(!(dexcom.makeSource() is any InsulinSource))
}

@Test func gunlugeKesinOlmayanMiktarGonderilmez() throws {
    let records = """
    {"_id":"a","eventType":"Correction Bolus","created_at":"2026-12-23T11:00:00Z","insulin":1.8,"programmed":5},
    {"_id":"b","eventType":"Correction Bolus","created_at":"2026-12-23T10:30:00Z","insulin":0.15,"automatic":true},
    {"_id":"c","eventType":"Combo Bolus","created_at":"2026-12-23T10:00:00Z","insulin":2.5},
    {"_id":"d","eventType":"Bolus","created_at":"2026-12-23T09:00:00Z","programmed":3},
    {"_id":"e","eventType":"Bolus","created_at":"2026-12-23T12:03:00Z","insulin":1},
    {"_id":"f","eventType":"Temp Basal","created_at":"2026-12-23T11:30:00Z","absolute":1.25,"duration":20},
    {"_id":"g","eventType":"Temp Basal","created_at":"2026-12-22T11:50:00Z","absolute":1,"duration":30},
    {"_id":"h","eventType":"Suspend Pump","created_at":"2026-12-23T11:55:00Z"},
    {"_id":"i","eventType":"Temp Basal","created_at":"2026-12-23T08:00:00Z","percent":-50,"duration":30}
    """
    let sent = try #require(try log(records).forDiary("Nightscout"))
    #expect(sent.source == PumpEvents.Source(kind: "loop", name: "Nightscout"))
    #expect(sent.from == "2026-12-22T12:00:00.000Z" && sent.to == "2026-12-23T12:00:00.000Z")
    #expect(sent.events == [
        .init(id: "a", delivery: "bolus", at: "2026-12-23T11:00:00.000Z", requestedUnits: 5, deliveredUnits: 1.8),
        .init(id: "b", delivery: "microbolus", at: "2026-12-23T10:30:00.000Z", deliveredUnits: 0.15),
        .init(id: "c", delivery: "bolus", at: "2026-12-23T10:00:00.000Z", requestedUnits: 2.5),
        .init(id: "d", delivery: "bolus", at: "2026-12-23T09:00:00.000Z", requestedUnits: 3),
        .init(id: "h", delivery: "basal", at: "2026-12-23T11:55:00.000Z", rateUnitsPerHour: 0),
        .init(id: "f", delivery: "basal", at: "2026-12-23T11:30:00.000Z", endsAt: "2026-12-23T11:50:00.000Z", rateUnitsPerHour: 1.25),
        .init(id: "i", delivery: "basal", at: "2026-12-23T08:00:00.000Z", endsAt: "2026-12-23T08:30:00.000Z"),
    ])
    #expect(try log(records, limit: 9).forDiary("Nightscout") == nil)
    // Bilinmeyen alan JSON'a yazılmaz; sıfır gibi okunmasın.
    let json = String(decoding: try JSONEncoder().encode(sent.events[3]), as: UTF8.self)
    #expect(!json.contains("deliveredUnits") && !json.contains("null"))
}
