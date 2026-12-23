import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import Testing
@testable import BakimCore

private let now = date("2026-12-23T12:00:00Z")
private let dayAgo = now.addingTimeInterval(-86_400)

private func log(_ json: String, limit: Int = 2000) throws -> InsulinLog {
    try parseTreatments(Data("[\(json)]".utf8), since: dayAgo, now: now, limit: limit)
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
    #expect(try await source.insulin(minutes: 1440) == InsulinLog(boluses: [], basals: [], incomplete: false))
    let request = await fake.requests[0]
    #expect(request.httpMethod == "GET")
    #expect(request.url!.absoluteString.hasPrefix("https://ornek.example/api/v1/treatments.json?"))
    let query = request.url!.query()!
    #expect(query.contains("token=okuma-1") && query.contains("created_at") && query.contains("count=2000"))
    await #expect(throws: SourceError.badLogin) { try await source.insulin(minutes: 1440) }
}

@Test func yalnizNightscoutInsulinVerir() throws {
    let nightscout = SourceLogin.nightscout(try #require(NightscoutLogin(site: "ornek.example", token: "")))
    #expect(nightscout.makeSource() is any InsulinSource)
    let dexcom = SourceLogin.dexcom(DexcomCredentials(username: "a", password: "b", region: .outsideUS))
    #expect(!(dexcom.makeSource() is any InsulinSource))
}
