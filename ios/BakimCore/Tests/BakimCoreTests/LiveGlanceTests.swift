import Foundation
import Testing
@testable import BakimCore

private let now = Date(timeIntervalSince1970: 1_798_020_300)

private func readings(_ count: Int, every minutes: Double) -> [GlucoseReading] {
    (0..<count).reversed().map { GlucoseReading(time: now.addingTimeInterval(Double(-$0) * minutes * 60), mgdl: 100 + $0 % 300, trend: .slightUp) }
}

@Test func canliIcerikSonUcSaatiTasir() throws {
    let state = try #require(LiveState(readings(288, every: 5)))
    #expect(state.reading == GlucoseReading(time: now, mgdl: 100, trend: .slightUp))
    #expect(state.recent.count == 37)
    #expect(state.recent.first?.time == now.addingTimeInterval(-180 * 60))
    #expect(!state.reading.isStale(now: state.staleDate.addingTimeInterval(-2)) && state.reading.isStale(now: state.staleDate))
    #expect(LiveState([]) == nil)
}

@Test func canliIcerikDortKilobaytiAsmaz() throws {
    let state = try #require(LiveState(readings(1440, every: 1)))
    let data = try JSONEncoder().encode(state)
    #expect(data.count < 3000)
    #expect(try JSONDecoder().decode(LiveState.self, from: data) == state)
    #expect(state.recent.count > 40)
}

@Test func canliEtkinlikYalnizIzinVerilenAndaBaslar() throws {
    let state = try #require(LiveState(readings(3, every: 5))), old = try #require(LiveState(Array(readings(3, every: 5).dropLast())))
    func next(_ state: LiveState?, current: LiveState? = nil, startedAgo: Double? = nil, canStart: Bool, shown: Bool = true) -> LiveAction {
        .next(shown: shown, state: state, current: current, startedAt: startedAgo.map { now.addingTimeInterval(-$0) }, canStart: canStart, now: now)
    }
    #expect(next(state, canStart: true) == .start)
    #expect(next(state, canStart: false) == .none)
    #expect(next(state, current: old, startedAgo: 600, canStart: true) == .update)
    #expect(next(state, current: old, startedAgo: 7 * 3600, canStart: false) == .update)
    #expect(next(state, current: state, startedAgo: 600, canStart: true) == .none)
    #expect(next(state, current: state, startedAgo: 3601, canStart: true) == .restart)
    #expect(next(state, current: state, startedAgo: 600, canStart: true, shown: false) == .end)
    #expect(next(nil, current: old, startedAgo: 600, canStart: false) == .end)
    #expect(next(state, canStart: true, shown: false) == .none)
}

@Test func yalnizSensorlerListelenir() {
    #expect(NearbySensor(name: "DXCMAb") == .dexcom && NearbySensor(name: "DX02xy") == .dexcom)
    #expect(NearbySensor(name: "ABBOTT3MH0012345") == .libre)
    #expect(NearbySensor(name: "Omnipod") == nil && NearbySensor(name: "Kulaklık") == nil)
}

@Test func uyaninsaYalnizYeniOlcumBeklenirkenSorulur() {
    #expect(wakeDue(lastReading: nil, lastTry: nil, now: now))
    #expect(wakeDue(lastReading: now.addingTimeInterval(-300), lastTry: nil, now: now))
    #expect(!wakeDue(lastReading: now.addingTimeInterval(-120), lastTry: nil, now: now))
    #expect(!wakeDue(lastReading: now.addingTimeInterval(-600), lastTry: now.addingTimeInterval(-30), now: now))
    #expect(wakeWaits.reduce(0, +) < 28)
}

/// Arka uç aynı dosyayla sınanır; iki tarafın yazdığı içerik ayrışmasın.
@Test func canliIcerikSozlesmeyeUyar() throws {
    struct Contract: Decodable {
        struct Reading: Decodable { let at: Double; let mgdl: Int; let trend: String? }
        let readings: [Reading]
        let state: LiveState
    }
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/live-state.json").standardized
    let contract = try JSONDecoder().decode(Contract.self, from: Data(contentsOf: file))
    #expect(LiveState(contract.readings.map {
        GlucoseReading(time: Date(timeIntervalSince1970: $0.at), mgdl: $0.mgdl, trend: $0.trend.flatMap(GlucoseReading.Trend.init(name:)))
    }) == contract.state)
}

@Test func uzaktanGuncellemeIstegiYalnizKaynaginAlanlariniTasir() throws {
    let dexcom = try #require(LivePushRequest(.dexcom(DexcomCredentials(username: "ornek", password: "x", region: .outsideUS)), startToken: "ab"))
    let body = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(dexcom)) as? [String: Any])
    #expect(body["login"] as? [String: String] == ["vendor": "dexcom", "username": "ornek", "password": "x", "region": "outsideUS"])
    #expect(body["startToken"] as? String == "ab" && body["person"] == nil)
    let nightscout = try #require(NightscoutLogin(site: "ornek.example", token: ""))
    let site = try #require(LivePushRequest(.nightscout(nightscout), startToken: nil))
    let login = try #require((JSONSerialization.jsonObject(with: JSONEncoder().encode(site)) as? [String: Any])?["login"] as? [String: String])
    #expect(login == ["vendor": "nightscout", "site": "https://ornek.example"])
}

@Test func kilitEkranindaEskiIobYazilmaz() throws {
    func line(insulin: Double?, carbs: Double?) throws -> String? {
        var state = try #require(LiveState(readings(3, every: 5)))
        func reported(_ value: Double, _ minutes: Double?) -> LoopStatus.Reported? { minutes.map { .init(value: value, time: now.addingTimeInterval(-$0 * 60)) } }
        state.add(LoopStatus(lastRun: now, failedSince: false, insulin: reported(1.25, insulin), carbs: reported(20, carbs), sensorAt: nil, setAt: nil), now: now)
        #expect(try JSONDecoder().decode(LiveState.self, from: JSONEncoder().encode(state)) == state)
        return state.loopLine
    }
    #expect(try line(insulin: 5, carbs: 5) == "IOB 1,25 ünite · COB 20 g")
    #expect(try line(insulin: 11, carbs: 5) == "COB 20 g")
    #expect(try line(insulin: nil, carbs: 20) == nil)
}
