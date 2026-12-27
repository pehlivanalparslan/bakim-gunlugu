import Foundation
import Testing
@testable import BakimCore

private actor Service {
    var on: Bool
    var fails = false
    var asked = 0
    var repeated = 0
    var basis: String? = "a"
    var applied: [DoseChanges] = []
    let service: String, mayChange: Bool
    init(on: Bool, service: String = "claude", mayChange: Bool = true) { (self.on, self.service, self.mayChange) = (on, service, mayChange) }
    func set(fails: Bool) { self.fails = fails }
    func set(basis: String?) { self.basis = basis }
    func view(_ on: Bool? = nil) -> AiView {
        if let on { self.on = on }
        return AiView(service: service, on: self.on, mayChange: mayChange, consent: ["Bilgi"])
    }
    func answer(again: Bool, _ proposals: [AiAnswer.Proposal] = []) throws -> AiAnswer {
        asked += 1
        if again { repeated += 1 }
        if fails { throw DiaryError("x") }
        return AiAnswer(by: "ai", test: false, note: nil, summary: "Şeker durağan.", points: [], proposals: proposals, retry: false, basis: proposals.isEmpty ? basis : nil)
    }
    func apply(_ changes: DoseChanges) { applied.append(changes) }
}

private struct AiDiary: Diary {
    let service: Service
    func signIn(name: String?, password: String) async throws {}
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { throw DiaryError("Beklenmeyen çağrı") }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func ai() async throws -> AiView { await service.view() }
    func saveAi(on: Bool) async throws -> AiView { await service.view(on) }
    func askAiNow(again: Bool) async throws -> AiAnswer { try await service.answer(again: again) }
    func askAiEstimate(again: Bool) async throws -> AiAnswer { try await service.answer(again: again, [.init(id: "carbs-06:00", from: 12, to: 11.5, reason: "Kayıtlar dağınık.")]) }
    func applyEstimate(_ changes: DoseChanges) async throws -> DoseSettings {
        await service.apply(changes)
        return DoseSettings(periods: [], targetMgDl: 100, actionHours: 5, stepUnits: 0.5, maxUnits: 10, automatic: false)
    }
    func doseEstimate() async throws -> DoseEstimate {
        try JSONDecoder().decode(DoseEstimate.self, from: Data(#"""
        {"days":30,"rows":[{"id":"carbs-06:00","title":"K/İ","unit":"g","current":12,"value":8.5,"offer":11,"text":"6 kayıttan.","records":[]}],"skipped":[],"notes":[]}
        """#.utf8))
    }
}

private struct NoLogin: DiaryStore {
    func load() -> DiaryLogin? { nil }
    func save(_ login: DiaryLogin) throws {}
    func delete() throws {}
}

@MainActor struct AiTests {
    private func day(_ service: Service) -> DayModel {
        DayModel(store: NoLogin(), sample: AiDiary(service: service), makeDiary: { _ in AiDiary(service: service) })
    }
    private func model(_ service: Service) -> AiModel { AiModel(day: day(service)) { try await $0.askAiNow(again: $1) } }

    @Test func onaydanOnceSorulmazKapatilincaKalkar() async {
        let service = Service(on: false), model = model(service)
        model.update(state: "HIGH", basis: "a")
        await model.load()
        #expect(model.visible() && !model.visible(quiet: true))
        #expect(await service.asked == 0)
        await model.turn(on: true)
        await model.task?.value
        #expect(model.answer?.summary == "Şeker durağan." && !model.busy && model.mayAskAgain)
        await model.turn(on: false)
        #expect(model.answer == nil && !model.stale)
        #expect(await service.asked == 1)
    }

    @Test func bagliDegilseVeyaAcamiyorsaGorunmez() async {
        for service in [Service(on: false, service: "none"), Service(on: false, mayChange: false)] {
            let model = model(service)
            model.update(state: "HIGH")
            await model.load()
            #expect(!model.visible())
            #expect(await service.asked == 0)
        }
    }

    @Test func ulasilamazsaNedeniYazar() async {
        let service = Service(on: true), model = model(service)
        await service.set(fails: true)
        await model.load()
        #expect(await service.asked == 0, "Ekranın kendi sonucu gelmeden sorulmaz")
        model.update(state: "HIGH", basis: "a")
        await model.task?.value
        #expect(model.answer?.written == false && model.answer?.note?.contains("uygulamanın kendi hesabıdır") == true && model.mayAskAgain)
    }

    @Test func kayitlarDegisinceKalkarYenidenSorulmaz() async {
        let service = Service(on: true), model = model(service)
        model.update(state: "HIGH", basis: "a")
        await model.load()
        await model.task?.value
        model.update(state: "HIGH", basis: "a")
        #expect(model.answer != nil)
        model.update(state: "HIGH", basis: "b")
        #expect(model.answer == nil && model.stale && model.mayAskAgain)
        #expect(await service.asked == 1)
        await service.set(basis: "b")
        model.ask(again: true)
        await model.task?.value
        // Yorum dururken de yeniden istenebilir.
        #expect(model.answer != nil && model.mayAskAgain)
        #expect(await service.repeated == 1)
    }

    /// Keton kaydedilince önceki yorum kalkar; sorulmayacağı için düğme çıkmaz.
    @Test func sorulmayacakDurumdaYenidenYorumlaYoktur() async {
        let service = Service(on: true), model = model(service)
        model.update(state: "IN_RANGE false", basis: "a")
        await model.load()
        await model.task?.value
        model.update(state: "IN_RANGE true", basis: "a", never: true)
        #expect(model.answer == nil && model.stale && !model.mayAskAgain)
        model.update(state: "HIGH false", basis: "b")
        #expect(model.mayAskAgain)
    }

    @Test func yapayZekaninDegeriAyriSecilir() async throws {
        let service = Service(on: true)
        let model = EstimateModel(day: day(service)) { _ in }
        await model.load()
        await model.ai.load()
        await model.ai.task?.value
        let row = try #require(model.estimate?.rows.first)
        #expect(model.proposal(row)?.to == 11.5 && model.selected.isEmpty)
        model.toggle(row.id)
        model.toggle(row.id, .ai)
        #expect(model.selected.count == 1)
        // Yeniden sorulunca yapay zekanın değeri yeniden seçilmelidir.
        model.ai.ask(again: true)
        await model.ai.task?.value
        #expect(model.proposal(row) != nil && model.selected.isEmpty)
        model.toggle(row.id, .ai)
        await model.apply()
        #expect(await service.applied == [DoseChanges(changes: [.init(id: "carbs-06:00", from: 12, to: 11.5, ai: true)])])
        // Değerler yenilendi: eski yorum kalkar, kendiliğinden yeniden sorulmaz.
        #expect(model.ai.answer == nil && model.ai.stale && model.selected.isEmpty)
        #expect(await service.asked == 2)
    }
}
