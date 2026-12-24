import Foundation
import Testing
@testable import BakimCore

private func contract<T: Decodable>(_ name: String) throws -> T {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/\(name).json").standardized
    return try JSONDecoder().decode(T.self, from: Data(contentsOf: file))
}
private let now = date("2026-12-23T11:00:00Z")

@Test func gunlukYasamSozlesmesiOkunur() throws {
    let view: CareView = try contract("care")
    #expect(view.supplies.compactMap(\.place).allSatisfy { place in carePlaces.contains { $0.code == place } })
    #expect(try #require(view.card.card).contacts.allSatisfy { contact in contactRoles.contains { $0.code == contact.role } })
    #expect(view.stocks?.first { $0.item == "sensor" }?.note?.hasPrefix("Tahmin yapılamıyor") == true)
    #expect(view.trips?.first?.items.first { $0.code == "set" }?.label == "İnfüzyon seti: 4 adet (çantada 1)")
    let sleep: SleepReport = try contract("sleep-report-7")
    var group = try #require(sleep.groups.first)
    #expect(group.text == "Hedefte %100, altında %0, üstünde %0")
    #expect(group.about == "Ortalama 119 mg/dL, 9 saat 5 dakika ölçüm")
    group.averageMgDl = nil
    #expect(group.text == "Ölçüm yok" && group.about == nil)
    let visit: VisitSummary = try contract("visit-summary-14")
    #expect(visit.shareText.contains("1. Yüzme günlerinde bazalı azaltalım mı?") && !visit.shareText.contains("ÇÖZGER"))
    let meals: MealOutcomes = try contract("meals-7")
    var similar = try #require(meals.similar?[1])
    #expect(similar.rise == "ortanca +60 mg/dL" && similar.range == "+41 ile +79 arası")
    similar.medianRiseMgDl = nil
    #expect(similar.rise == "veri yetersiz")
    #expect([0, 60, 61].map(formatLength) == ["0 dakika", "1 saat", "1 saat 1 dakika"])
}

@Test func uykuGeceYarisiniAsarGelecekteBitemez() throws {
    let view: CareView = try contract("care")
    var draft = CareDraft(.sleep, view, now: now)
    #expect(try draft.record(now: now) == CareRecord(kind: "sleep", at: "2026-12-22T23:00:00+03:00", minutes: 480))
    draft.time = "23:30"
    var record = try draft.record(now: now)
    #expect(record == CareRecord(kind: "sleep", at: "2026-12-22T23:30:00+03:00", minutes: 450))
    record.id = "a"
    #expect(CareDraft(record, view)?.until == "07:00")
    draft.until = "23:30"
    #expect(throws: InvalidEntry.self) { try draft.record(now: now) }
    (draft.date, draft.time, draft.until) = ("2026-12-23", "13:00", "15:00")
    #expect(throws: InvalidEntry.self) { try draft.record(now: now) }
}

@Test func notSecilmedikcePaylasilmazSeyahatIsaretleriKorunur() throws {
    let view: CareView = try contract("care")
    var note = CareDraft(.note, view, now: now)
    note.text = " Zor gün "
    #expect(try note.record(now: now) == CareRecord(kind: "note", at: "2026-12-23T14:00:00+03:00", text: "Zor gün"))
    let trip = try #require(view.records.first { $0.kind == "trip" })
    var draft = try #require(CareDraft(trip, view))
    draft.name = "Kamp"
    #expect(try draft.record(now: now).done == trip.done && trip.done?.isEmpty == false)
    draft.endsOn = "2027-01-01"
    #expect(throws: InvalidEntry.self) { try draft.record(now: now) }
}

@Test func tasimaAdediSinirlidir() throws {
    var draft = MoveDraft(from: "a", place: "home", left: 3)
    #expect(try draft.move() == SupplyMove(newId: draft.newId, to: "school", count: 1))
    for bad in ["0", "4", "", "iki"] {
        draft.count = bad
        #expect(throws: InvalidEntry.self) { try draft.move() }
    }
}

@Test func telefondakiKartSureyleAcilirVeDolanPlaniSoyler() throws {
    let view: CareView = try contract("care")
    var saved = OfflineCard(address: "a", syncedAt: "2026-12-23T14:00:00+03:00", card: view.card)
    #expect(try JSONDecoder().decode(OfflineCard.self, from: JSONEncoder().encode(saved)) == saved)
    #expect(saved.canOpen(now) && saved.canOpen(date("2027-01-06T10:59:59Z")))
    #expect(!saved.canOpen(date("2027-01-06T11:00:00Z")))
    #expect(saved.clockWrong(now.addingTimeInterval(-3600)) && !saved.clockWrong(now))
    saved.card.card?.validUntil = "2026-12-24"
    #expect(saved.status(now) == "ok" && saved.status(date("2026-12-24T21:00:00Z")) == "expired")
    saved.card.offlineUntil = nil
    #expect(!saved.canOpen(now))
}

@Test func denemeYalnizSesDuyuluncaGecerVeDegisiklikteYinelenir() {
    var trial = AlertTrial(startedAt: now, system: "26.1", output: "Hoparlör")
    func state(_ trial: AlertTrial?, system: String = "26.1", output: String = "Hoparlör", after: TimeInterval = 60) -> AlertResult.State {
        alertResult(trial, system: system, output: output, now: now.addingTimeInterval(after)).state
    }
    #expect(state(nil) == .never)
    #expect(state(trial, after: 5) == .waiting)
    #expect(state(trial) == .ask && state(trial, after: 2 * 86_400) == .ask)
    for heard in Heard.allCases {
        trial.heard = heard
        #expect((state(trial) == .passed) == (heard == .sound))
    }
    trial.heard = .sound
    #expect(state(trial, system: "26.2") == .again)
    #expect(state(trial, output: "Bluetooth") == .again)
    #expect(state(trial, after: 30 * 86_400) == .again)
    #expect(state(trial, after: -600) == .again)
    trial.inApp = true
    #expect(state(trial) == .again)
}

private actor TripServer {
    var saved: [CareRecord] = []
    func save(_ record: CareRecord) { saved.append(record) }
}

private struct TripDiary: Diary {
    let server: TripServer
    func signIn(name: String?, password: String) async throws {}
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { try contract("day-2026-12-23") }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func care() async throws -> CareView {
        // Kişinin kendi kaydı düzeltilebilir.
        let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/care.json").standardized
        var json = try JSONSerialization.jsonObject(with: Data(contentsOf: file)) as! [String: Any]
        json["records"] = (json["records"] as! [[String: Any]]).map { $0.merging(["editable": true]) { $1 } }
        return try JSONDecoder().decode(CareView.self, from: JSONSerialization.data(withJSONObject: json))
    }
    func saveCare(id: String, _ record: CareRecord) async throws { await server.save(record) }
}

private struct NoLogin: DiaryStore {
    func load() -> DiaryLogin? { nil }
    func save(_ login: DiaryLogin) throws {}
    func delete() throws {}
}

@MainActor @Test func seyahatMaddesiIsaretlenirVeKaldirilir() async throws {
    let server = TripServer()
    let day = DayModel(store: NoLogin(), sample: TripDiary(server: server))
    let model = CareModel(day: day)
    await model.load()
    let trip = try #require(model.view?.trips?.first)
    let before = trip.items.filter(\.done).map(\.code)
    await model.toggle(trip: trip.recordId, "pen")
    await model.toggle(trip: trip.recordId, try #require(before.first))
    let saved = await server.saved
    #expect(saved.map { $0.done?.sorted() } == [(before + ["pen"]).sorted(), []])
    #expect(saved.allSatisfy { $0.id == nil && $0.editable == nil && $0.name == "Kayak gezisi" })
}
