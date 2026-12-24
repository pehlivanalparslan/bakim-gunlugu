import Foundation
import Testing
@testable import BakimCore

private let settings = DoseSettings(periods: [.init(from: "00:00", gramsPerUnit: 12, mgDlPerUnit: 50)], targetMgDl: 100, actionHours: 5,
                                    stepUnits: 0.5, maxUnits: 10, automatic: false)

private func estimate() throws -> DoseEstimate {
    try JSONDecoder().decode(DoseEstimate.self, from: Data("""
    {"days":30,"from":"2026-11-24","to":"2026-12-23","now":"2026-12-23T14:00:00+03:00","rows":[
      {"id":"carbs-06:00","kind":"carbs","title":"K/İ, 06:00–11:00","unit":"g","current":12,"value":8.5,"offer":11.0,"text":"6 kayıttan.","records":[
        {"id":"a","at":"2026-12-22T08:00:00+03:00","name":"Yulaf","carbsG":40.0,"units":4.0,"startMgDl":110,"endMgDl":150,"value":8.1}]},
      {"id":"carbs-11:00","kind":"carbs","title":"K/İ, 11:00–17:00","unit":"g","current":12,"text":"şu an 0 var.","records":[]}],
     "skipped":[{"text":"Egzersiz","count":3}],"notes":["Not"],"previous":{"at":"2026-12-20T09:00:00+03:00","periods":[{"from":"00:00","gramsPerUnit":13,"mgDlPerUnit":55}]}}
    """.utf8))
}

private actor Calls {
    var applied: [DoseChanges] = []
    var restored = 0
    var rejects = false
    func reject() { rejects = true }
    func restore() { restored += 1 }
    func apply(_ changes: DoseChanges) throws {
        applied.append(changes)
        if rejects { throw DiaryError("Uygulanmadı: Kayıtlar değişti") }
    }
}

private struct EstimateDiary: Diary {
    let calls: Calls
    func signIn(name: String?, password: String) async throws {}
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { throw DiaryError("Beklenmeyen çağrı") }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func doseEstimate() async throws -> DoseEstimate { try estimate() }
    func applyEstimate(_ changes: DoseChanges) async throws -> DoseSettings {
        try await calls.apply(changes)
        return settings
    }
    func restoreRatios() async throws -> DoseSettings {
        await calls.restore()
        return settings
    }
}

private struct NoLogin: DiaryStore {
    func load() -> DiaryLogin? { nil }
    func save(_ login: DiaryLogin) throws {}
    func delete() throws {}
}

@MainActor struct EstimateTests {
    private func model(_ calls: Calls, changed: @escaping (DoseSettings) -> Void = { _ in }) -> EstimateModel {
        EstimateModel(day: DayModel(store: NoLogin(), sample: EstimateDiary(calls: calls), makeDiary: { _ in EstimateDiary(calls: calls) }), changed: changed)
    }

    @Test func yalnizSecilenUygulanir() async throws {
        let calls = Calls()
        var used: [DoseSettings] = []
        let model = model(calls) { used.append($0) }
        await model.load()
        #expect(model.offers.map(\.id) == ["carbs-06:00"] && model.selected.isEmpty)
        await model.apply()
        #expect(await calls.applied.isEmpty, "Seçilmeden hiçbir şey uygulanmaz")
        model.toggle("carbs-06:00")
        await model.apply()
        #expect(await calls.applied == [DoseChanges(changes: [.init(id: "carbs-06:00", from: 12, to: 11)])])
        #expect(used == [settings] && model.done != nil && model.error == nil && model.selected.isEmpty)
        await model.restore()
        #expect(await calls.restored == 1)
    }

    @Test func reddedilenDegisiklikUygulanmisGorunmez() async throws {
        let calls = Calls()
        await calls.reject()
        var used = 0
        let model = model(calls) { _ in used += 1 }
        await model.load()
        model.toggle("carbs-06:00")
        await model.apply()
        #expect(model.error == "Uygulanmadı: Kayıtlar değişti" && model.done == nil && used == 0)
        #expect(model.estimate != nil && model.selected.isEmpty && !model.busy)
    }

    @Test func satirMetniVeForm() throws {
        let row = try #require(try estimate().rows.first)
        #expect(row.line(row.records[0]) == "22 Aralık 08:00, Yulaf, 40 g, 4 ünite, şeker 110 → 150; tek başına 8,1 g")
        #expect(try estimate().rows.map(\.isEmpty) == [false, true])
        let drafts = try JSONDecoder().decode([DoseEstimate.Draft].self, from: Data(#"[{"from":"00:00"},{"from":"06:00","gramsPerUnit":8.5,"mgDlPerUnit":40}]"#.utf8))
        let draft = DoseSettingsDraft(nil, estimated: drafts)
        #expect(draft.periods.map(\.grams) == ["", "8,5"] && draft.periods.map(\.factor) == ["", "40"])
        #expect(throws: InvalidEntry.self) { try draft.settings() }
    }
}
