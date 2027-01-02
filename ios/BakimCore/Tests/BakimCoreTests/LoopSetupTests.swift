import Foundation
import Testing
@testable import BakimCore

private func sample() throws -> LoopSetup {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/loop-setup.json").standardized
    return try JSONDecoder().decode(LoopSetup.self, from: Data(contentsOf: file))
}

private actor LoopServer {
    private(set) var sent: [LoopSetupInput] = []
    private(set) var checks = 0
    func save(_ input: LoopSetupInput) { sent.append(input) }
    func check() { checks += 1 }
}

private struct LoopFake: Diary {
    let server: LoopServer
    func signIn(name: String?, password: String) async throws {}
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { throw DiaryError("Beklenmeyen çağrı") }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func loopSetup() async throws -> LoopSetup { try sample() }
    func saveLoopSetup(_ input: LoopSetupInput) async throws -> LoopSetup { await server.save(input); return try sample() }
    func checkLoopSetup() async throws -> LoopSetup { await server.check(); throw DiaryError("GitHub yanıt vermiyor.") }
}

private final class NoLogin: DiaryStore {
    func load() -> DiaryLogin? { nil }
    func save(_ login: DiaryLogin) throws {}
    func delete() throws {}
}

@Test func loopSozlesmesiOkunur() throws {
    let view = try sample()
    #expect(view.name == "Loop" && view.progress == "9/14 adım tamam")
    #expect(view.build?.text == "Derleme 8 Ocak gününe kadar açılır, 11 gün kaldı." && view.build?.urgent == true)
    #expect(view.steps.first?.statusText == "Tamam, siz işaretlediniz")
    #expect(view.steps.filter(\.needsLook).map(\.code) == ["testflight", "build"])
    #expect(view.steps.flatMap(\.links).allSatisfy { URL(string: $0.url)?.scheme == "https" })
}

@Test func loopIsaretiEklenirKalkarVeUygulamaDegisinceYalnizHesaplarKalir() throws {
    let view = try sample()
    #expect(view.marking("build").done == view.done + ["build"])
    #expect(view.marking("team").done == view.done.filter { $0 != "team" })
    let next = view.choosing("trio")
    #expect(next.app == "trio" && next.github == view.github && next.done == ["apple"] && next.builtOn == nil)
    #expect(view.built(on: "2026-12-01").builtOn == "2026-12-01")
}

@Test @MainActor func loopDenetimiOnceAdiSaklarHataAdimlariSilmez() async throws {
    let server = LoopServer()
    let model = LoopSetupModel(day: DayModel(store: NoLogin(), sample: LoopFake(server: server), makeDiary: { _ in LoopFake(server: server) }))
    await model.check(github: "erken")
    #expect(await server.sent.isEmpty)
    await model.load()
    await model.check(github: " baska-ad ")
    #expect(await server.sent.map(\.github) == ["baska-ad"])
    #expect(await server.checks == 1)
    #expect(model.message == "GitHub yanıt vermiyor." && model.view?.accepted == true && !model.busy)
}
