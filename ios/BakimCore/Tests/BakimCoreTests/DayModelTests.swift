import Foundation
import Testing
@testable import BakimCore

private let password = "uzun deneme sifresi"
private let signedOut = DiaryError("Oturum kapandı. Yeniden giriş yapın.", .signedOut)

/// Bellekteki sahte günlük sunucusu; oturum her bağlantıda ayrıdır.
private actor Server {
    var entries: [String: Entry] = [:]
    var sessions: Set<UUID> = []
    var password = BakimCoreTests.password
    var signIns = 0
    var loseReply = false
    var down = false

    func setPassword(_ value: String) { password = value }
    func setLoseReply(_ value: Bool) { loseReply = value }
    func setDown(_ value: Bool) { down = value }
    func put(_ id: String, _ entry: Entry) { entries[id] = entry }
    func endSessions() { sessions = [] }

    func signIn(_ id: UUID, _ given: String) throws {
        signIns += 1
        if given != password { throw DiaryError("Şifre yanlış.", .wrongPassword) }
        sessions.insert(id)
    }
    func signOut(_ id: UUID) { sessions.remove(id) }

    func check(_ id: UUID) throws {
        if down { throw DiaryError("Sunucuya ulaşılamadı.") }
        if !sessions.contains(id) { throw signedOut }
    }

    func day(_ id: UUID, _ day: String) throws -> DayView {
        try check(id)
        let date = day == "today" ? "2026-12-23" : day
        let events = entries.filter { $0.value.effectiveAt.hasPrefix(date) }.map { id, entry in
            var fields: [String: Any] = [
                "type": entry.type, "id": id, "sourceEventId": id, "source": ["kind": "manual", "name": "Elle giriş"],
                "effectiveAt": entry.effectiveAt, "receivedAt": entry.effectiveAt, "verification": "verified", "editable": true,
            ]
            fields["name"] = entry.mealName
            if let carbs = entry.carbsG { fields["consumedCarbsG"] = NSDecimalNumber(decimal: carbs).doubleValue }
            if let units = entry.units {
                let units = NSDecimalNumber(decimal: units).doubleValue
                fields.merge(["delivery": "bolus", "status": "completed", "deliveredUnits": units, "countedUnits": units]) { $1 }
            }
            return fields
        }
        return try parseDay(JSONSerialization.data(withJSONObject: [
            "day": date, "today": "2026-12-23", "now": "2026-12-23T18:30:00+03:00", "summary": ["gaps": []], "events": events,
        ] as [String: Any]))
    }

    func save(_ session: UUID, _ id: String, _ entry: Entry) throws {
        try check(session)
        entries[id] = entry
        if loseReply { throw DiaryError("Kaydedildiği doğrulanamadı.") }
    }

    func delete(_ session: UUID, _ id: String) throws {
        try check(session)
        entries[id] = nil
    }
}

private struct FakeDiary: Diary {
    let server: Server
    let id = UUID()
    func signIn(password: String) async throws { try await server.signIn(id, password) }
    func signOut() async throws { await server.signOut(id) }
    func day(_ day: String) async throws -> DayView { try await server.day(id, day) }
    func saveEntry(id entry: String, _ value: Entry) async throws { try await server.save(id, entry, value) }
    func deleteEntry(id entry: String) async throws { try await server.delete(id, entry) }
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
}

private final class MemoryStore: DiaryStore {
    struct Full: Error {}
    var saved: DiaryLogin?
    var full = false
    func load() -> DiaryLogin? { saved }
    func save(_ login: DiaryLogin) throws {
        if full { throw Full() }
        saved = login
    }
    func delete() throws { saved = nil }
}

@MainActor
private final class Phone {
    let server = Server()
    let sampleServer = Server()
    let store = MemoryStore()
    var clock = date("2026-12-23T15:30:20Z")
    private(set) var model: DayModel!

    func start() async throws {
        let sample = FakeDiary(server: sampleServer)
        try await sample.signIn(password: password)
        model = DayModel(store: store, sample: sample, makeDiary: { [server] _ in FakeDiary(server: server) }, clock: { [unowned self] in clock })
        model.load("today")
        await model.task?.value
    }

    func connect(keep: Bool = false) async throws {
        try await start()
        model.openConnect()
        await model.connect(address: "192.168.1.20", code: "abcd-efgh-jklm-np23", password: password, keep: keep)
        await model.task?.value
        #expect(model.personal && !model.connecting && model.view != nil)
    }

    func write(_ change: (inout EntryDraft) -> Void) {
        var draft = model.draft!
        change(&draft)
        model.change(draft)
    }

    func save() async -> Bool {
        let saved = await model.save()
        await model.task?.value
        return saved
    }
}

@MainActor struct DayModelTests {
    private let phone = Phone()
    private var model: DayModel { phone.model }

    @Test func baglanirVeUcTurKayitEkler() async throws {
        try await phone.connect()
        #expect(phone.store.saved == (try DiaryLogin(address: "192.168.1.20:8443", code: "ABCDEFGHJKLMNP23", password: nil)))
        model.add(today: false)
        #expect(model.draft?.time == "18:30")
        #expect(await phone.save() == false)
        #expect(model.message == "Ne yendiğini yazın.")
        phone.write { $0.mealName = "Mercimek çorbası"; $0.carbs = "22,5" }
        #expect(model.message == nil)
        #expect(await phone.save())
        #expect(model.draft == nil)
        #expect(model.notice == "Kaydedildi: 23 Aralık 18:30, Öğün: Mercimek çorbası, 22,5 g karbonhidrat.")
        model.add(today: false)
        #expect(model.notice == nil)
        phone.write { $0.type = .fingerstick; $0.glucose = "112" }
        #expect(await phone.save())
        model.add(today: false)
        phone.write { $0.type = .insulin; $0.units = "2,5" }
        #expect(await phone.save())
        #expect(model.notice == "Kaydedildi: 23 Aralık 18:30, Elle girilen bolus, 2,5 ünite verildi.")
        let at = "2026-12-23T18:30:00+03:00"
        let entries = await phone.server.entries.values.sorted { $0.type < $1.type }
        #expect(entries == [Entry(type: "fingerstick", effectiveAt: at, glucoseMgDl: 112), Entry(type: "insulin", effectiveAt: at, units: 2.5),
                            Entry(type: "meal", effectiveAt: at, mealName: "Mercimek çorbası", carbsG: 22.5)])
        // Kişisel kayıt örnek sunucuya gitmez.
        #expect(await phone.sampleServer.entries.isEmpty)
    }

    @Test func eklenenGunDogrudur() async throws {
        try await phone.connect()
        model.load("2026-12-22")
        await model.task?.value
        model.add(today: false)
        #expect(model.draft?.date == "2026-12-22" && model.draft?.time == nil)
        model.add(today: true)
        #expect(model.draft?.date == "2026-12-23" && model.draft?.time == "18:30")
        phone.write { $0.mealName = "Elma" }
        #expect(await phone.save())
        #expect(model.view?.day == "2026-12-23")
    }

    @Test func duzeltirVeSiler() async throws {
        await phone.server.put("a", Entry(type: "insulin", effectiveAt: "2026-12-23T12:00:00+03:00", units: 2))
        try await phone.connect()
        model.edit(try #require(model.view?.events.first))
        phone.write { $0.units = "3" }
        #expect(await phone.save())
        #expect(await phone.server.entries == ["a": Entry(type: "insulin", effectiveAt: "2026-12-23T12:00:00+03:00", units: 3)])
        model.edit(try #require(model.view?.events.first))
        #expect(await model.delete())
        await model.task?.value
        #expect(model.notice == "Kayıt silindi.")
        #expect(await phone.server.entries.isEmpty)
    }

    @Test func yanitKaybolunceIkinciKayitOlusmaz() async throws {
        try await phone.connect()
        model.add(today: false)
        phone.write { $0.mealName = "Elma" }
        await phone.server.setLoseReply(true)
        #expect(await phone.save() == false)
        #expect(model.message == "Kaydedildiği doğrulanamadı." && model.draft != nil)
        await phone.server.setLoseReply(false)
        #expect(await phone.save())
        #expect(await phone.server.entries.count == 1)
    }

    @Test func oturumKapanincaYazilanlarKaybolmaz() async throws {
        try await phone.connect()
        model.add(today: false)
        phone.write { $0.mealName = "Elma" }
        await phone.server.endSessions()
        #expect(await phone.save() == false)
        #expect(model.signedOut && model.message == signedOut.message && model.draft?.mealName == "Elma")
        await model.signIn(password: "yanlış şifre", keep: false)
        #expect(model.signedOut && model.message == "Şifre yanlış.")
        await model.signIn(password: password, keep: false)
        #expect(await phone.save())
        #expect(await phone.server.entries.values.map(\.mealName) == ["Elma"])
    }

    @Test func saklanmayanSifreSorulurSaklananSorulmaz() async throws {
        try await phone.connect()
        try await phone.start()
        #expect(model.signedOut && !model.canAdd)
        await model.signIn(password: password, keep: true)
        try await phone.start()
        #expect(model.view != nil)

        // Şifre değiştiyse eskisi yalnız bir kez denenir; sunucu girişi kilitlemesin.
        await phone.server.setPassword("yeni şifre")
        await phone.server.endSessions()
        let before = await phone.server.signIns
        try await phone.start()
        #expect(model.signedOut && model.message == "Şifre yanlış.")
        #expect(await phone.server.signIns == before + 1)
        #expect(phone.store.saved != nil && phone.store.saved?.password == nil)
    }

    @Test func cikisSifreyiBaglantiyiKaldirmakHerSeyiSiler() async throws {
        try await phone.connect(keep: true)
        #expect(phone.store.saved?.password == password)
        model.signOut()
        #expect(model.signedOut && phone.store.saved != nil && phone.store.saved?.password == nil)
        for _ in 0..<200 where await !phone.server.sessions.isEmpty { try await Task.sleep(for: .milliseconds(5)) }
        #expect(await phone.server.sessions.isEmpty)
        try model.disconnect()
        await model.task?.value
        #expect(!model.personal && model.view != nil && phone.store.saved == nil)
    }

    @Test func kaydedilemeyenBaglantiKullanilmaz() async throws {
        try await phone.start()
        phone.store.full = true
        model.openConnect()
        await model.connect(address: "ev.local", code: "ABCDEFGHJKLMNP23", password: password, keep: true)
        #expect(!model.personal && model.connecting && model.message?.contains("kaydedilemedi") == true)
        await model.connect(address: "ev.local", code: "ABCD", password: password, keep: true)
        #expect(model.message?.contains("16 harf") == true)
    }

    @Test func eskiyenGunYenilenirVeUlasilamayanSunucuGizlenmez() async throws {
        try await phone.connect()
        await phone.server.setDown(true)
        model.refresh()
        await model.task?.value
        #expect(model.view != nil)
        phone.clock += 60
        model.refresh()
        await model.task?.value
        guard case .failed("Sunucuya ulaşılamadı.") = model.state else { Issue.record("\(model.state)"); return }
        await phone.server.setDown(false)
        phone.clock += 60
        model.refresh()
        await model.task?.value
        #expect(model.view != nil)
    }

    @Test func ornekKipteSaatSunucudanGelir() async throws {
        try await phone.start()
        phone.clock = date("2030-01-01T00:00:00Z")
        model.add(today: true)
        #expect(model.draft?.date == "2026-12-23" && model.draft?.time == "18:30")
    }
}
