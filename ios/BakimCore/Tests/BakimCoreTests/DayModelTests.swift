import Foundation
import Testing
@testable import BakimCore

private let password = "uzun deneme sifresi"
private let signedOut = DiaryError("Oturum kapandı. Yeniden giriş yapın.", .signedOut)

/// Bellekteki sahte günlük sunucusu; oturum her bağlantıda ayrıdır.
private actor Server {
    var entries: [String: Entry] = [:]
    var sessions: Set<UUID> = []
    var ownFoods: [String: OwnFood] = [:]
    var pumpEvents: [PumpEvents] = []
    var glucose: [GlucoseUpload] = []
    var password = BakimCoreTests.password
    var signIns = 0
    var loseReply = false
    var down = false

    func setPassword(_ value: String) { password = value }
    func setLoseReply(_ value: Bool) { loseReply = value }
    func setDown(_ value: Bool) { down = value }
    func put(_ id: String, _ entry: Entry) { entries[id] = entry }
    func save(_ session: UUID, _ id: String, _ food: OwnFood?) throws {
        try check(session)
        ownFoods[id] = food
    }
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

    func save(_ session: UUID, _ upload: GlucoseUpload) throws {
        try check(session)
        glucose.append(upload)
    }

    func save(_ session: UUID, _ events: PumpEvents) throws {
        try check(session)
        pumpEvents.append(events)
    }

    func delete(_ session: UUID, _ id: String) throws {
        try check(session)
        entries[id] = nil
    }
}

private struct FakeDiary: Diary {
    let server: Server
    let id = UUID()
    func signIn(name: String?, password: String) async throws { try await server.signIn(id, password) }
    func signOut() async throws { await server.signOut(id) }
    func day(_ day: String) async throws -> DayView { try await server.day(id, day) }
    func saveEntry(id entry: String, _ value: Entry) async throws { try await server.save(id, entry, value) }
    func deleteEntry(id entry: String) async throws { try await server.delete(id, entry) }
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func saveGlucose(_ glucose: GlucoseUpload) async throws { try await server.save(id, glucose) }
    func savePumpEvents(_ events: PumpEvents) async throws { try await server.save(id, events) }
    func report(days: Int) async throws -> Report { throw DiaryError("Beklenmeyen çağrı") }
    func saveTarget(_ target: Target) async throws { throw DiaryError("Beklenmeyen çağrı") }
    func doseSettings() async throws -> DoseSettings? { throw DiaryError("Beklenmeyen çağrı") }
    func saveDoseSettings(_ settings: DoseSettings) async throws { throw DiaryError("Beklenmeyen çağrı") }
    func now(_ question: NowQuestion) async throws -> NowAdvice { throw DiaryError("Beklenmeyen çağrı") }
    func foods() async throws -> FoodTable { try contractTable() }
    func saveFood(id food: String, _ value: OwnFood) async throws { try await server.save(id, food, value) }
    func deleteFood(id food: String) async throws { try await server.save(id, food, nil as OwnFood?) }
    func readPhoto(_ jpeg: Data) async throws -> PhotoResult {
        try await server.check(id)
        return PhotoResult(test: true, items: jpeg.isEmpty ? [] : [ricePhoto])
    }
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
        try await sample.signIn(name: nil, password: password)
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

    @Test func gunlugeBaglanmadanKayitEklenmezNedeniYazar() async throws {
        await phone.sampleServer.setDown(true)
        try await phone.start()
        #expect(model.needsConnection && !model.canAdd)
        guard case .entry(let said) = understand("4 ünite insülin yaptım") else { throw InvalidEntry(message: "anlaşılmadı") }
        #expect(model.problem(adding: said) == "Önce Günlük sekmesinden kişisel günlüğe bağlanın.")
        try await phone.connect()
        #expect(!model.needsConnection && model.canAdd)
    }

    @Test func soylenenDozOnaylanmadanKaydedilmez() async throws {
        try await phone.connect()
        guard case .entry(let said) = understand("20 dakika önce 4 ünite insülin yaptım") else { throw InvalidEntry(message: "anlaşılmadı") }
        #expect(model.problem(adding: said) == nil)
        model.add(said, text: "söz")
        #expect(model.draft?.units == "4" && model.draft?.time == "18:10")
        #expect(model.heard?.read.hasPrefix("Anlaşılan: Hızlı etkili insülin, 4 ünite, saat 18:10. Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin. Henüz kaydedilmedi.") == true)
        #expect(await phone.server.entries.isEmpty)
        model.dictate("3 ya da 5 ünite yaptım")
        #expect(model.draft?.units == "")
        model.dictate("lahana")
        #expect(model.message == "\"lahana\" kayıt olarak anlaşılamadı." && model.heard == nil)
        model.dictate("5 ünite yaptım")
        phone.write { $0.units = "3" }
        #expect(model.heard == nil)
        #expect(await phone.save())
        #expect(await phone.server.entries.values.map(\.units) == [3])
    }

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

    @Test func tahminFormaYazilirVeOnaylanincaKaydedilir() async throws {
        try await phone.connect()
        model.add(today: false)
        await model.openMeal()
        await model.readPhoto { nil }
        #expect(model.message == "Fotoğraf açılamadı. Başka bir fotoğraf deneyin." && model.meal?.photo == nil)
        await model.readPhoto { Data([1]) }
        let bread = try #require(model.meal?.table.foods.first { $0.id == "ekmek" })
        model.change(picks: (model.meal?.picks ?? []) + [FoodPick(bread)])
        // Yeni fotoğraf eskisinin sonucunu değiştirir, listeden ekleneni değil.
        await model.readPhoto { Data([2]) }
        #expect(model.meal?.picks.map(\.name) == ["Beyaz ekmek", "Pirinç pilavı"] && model.meal?.test == true)
        // Bağlantı koparsa seçilenler kalır.
        await phone.server.setDown(true)
        await model.readPhoto { Data([3]) }
        #expect(model.message == "Sunucuya ulaşılamadı." && model.meal?.picks.count == 1)
        await phone.server.setDown(false)
        await model.readPhoto { Data() }
        #expect(model.message == "Fotoğrafta yiyecek bulunamadı. Listeden seçebilirsiniz.")
        model.useMeal()
        #expect(model.meal == nil && model.draft?.carbs == "13" && model.draft?.mealName == "Beyaz ekmek")
        // Yeniden açılınca seçilenler durur ve düzeltilebilir.
        await model.openMeal()
        let slice = try #require(model.meal?.picks.first)
        model.put(try #require(slice.stepped(up: true)))
        #expect(model.meal?.picks.count == 1 && model.meal?.total?.amount == "19")
        model.remove(slice)
        #expect(model.meal?.picks.isEmpty == true)
        model.put(slice)
        model.useMeal()
        #expect(await phone.server.entries.isEmpty)
        #expect(await phone.save())
        #expect(model.notice == "Kaydedildi: 23 Aralık 18:30, Öğün: Beyaz ekmek, 13 g karbonhidrat.")
    }

    @Test func etikettenOkunanBesinOnaylanincaEklenir() async throws {
        try await phone.connect()
        model.add(today: false)
        await model.openMeal()
        model.openLabel()
        func edit(_ change: (inout LabelEntry) -> Void) throws {
            var label = try #require(model.meal?.label)
            change(&label)
            model.change(label: label)
        }
        try edit { $0.draft.name = "Yulaflı bisküvi" }
        func word(_ text: String, _ x: Double, _ y: Double) -> LabelWord { LabelWord(text, x0: x, y0: y, x1: x + 15 * Double(text.count), y1: y, h: 24) }
        let words = [word("100 g", 420, 50), word("Porsiyon (25 g)", 560, 50), word("Karbonhidrat", 20, 110), word("62 g", 420, 110)]
        await model.readLabel { LabelPhoto(words: words) { $0 == nil ? nil : Data([1]) } }
        #expect(model.meal?.label?.draft.carbs == "62" && model.meal?.label?.draft.basis == .per100 && model.meal?.label?.draft.portion == "25")
        #expect(model.meal?.label?.strip == Data([1]) && model.meal?.label?.reading?.line == "Karbonhidrat 62 g" && model.message == nil)
        // Okunamayan yeni fotoğraf öncekinin sayısını bırakmaz; yazılan ad kalır.
        await model.readLabel { nil }
        #expect(model.message?.hasPrefix("Fotoğraf okunamadı.") == true)
        #expect(model.meal?.label?.draft.carbs == "" && model.meal?.label?.strip == nil && model.meal?.label?.draft.name == "Yulaflı bisküvi")
        await model.readLabel { LabelPhoto(words: words) { _ in nil } }
        try edit { $0.draft.carbs = "62,5" }
        await phone.server.setDown(true)
        await model.addLabel()
        #expect(model.message == "Sunucuya ulaşılamadı." && model.meal?.label != nil && model.meal?.picks.isEmpty == true)
        model.clearMessage()
        #expect(model.message == nil && model.meal?.label?.draft.carbs == "62,5")
        await phone.server.setDown(false)
        await model.addLabel()
        #expect(await phone.server.ownFoods.values.map(\.self) == [OwnFood(name: "Yulaflı bisküvi", carbsPer100g: 62.5, portion: 25, measure: .g)])
        #expect(model.meal?.label == nil && model.meal?.total?.range == "13–19")
        await model.delete(food: try #require(model.meal?.table.own.first))
        #expect(await phone.server.ownFoods.isEmpty)
        #expect(model.meal?.table.own.isEmpty == true && model.meal?.picks.count == 1)

        // Kaydedilmesi istenmeyen besin yalnız bu tahmine girer.
        model.openLabel()
        try edit { ($0.draft.name, $0.draft.carbs, $0.draft.basis, $0.keep) = ("Süt", "10", .per100, false) }
        await model.addLabel()
        #expect(await phone.server.ownFoods.isEmpty)
        #expect(model.meal?.table.own.isEmpty == true && model.meal?.picks.last?.name == "Süt")
        model.openLabel()
        model.closeMeal()
        #expect(model.meal != nil && model.meal?.label == nil)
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

/// Her gün için bir bolus verir; `broken` ile başlayan günde liste eksiktir. Eski ölçümler dakikada birdir.
private final class FakeSource: InsulinSource {
    let to: Date
    let broken: Date?
    init(to: Date, broken: Date? = nil) {
        self.to = to
        self.broken = broken
    }
    func readings(minutes: Int) async throws -> [GlucoseReading] {
        (1...4500).reversed().map { GlucoseReading(time: to.addingTimeInterval(-60.0 * Double($0)), mgdl: $0 == 1 ? 700 : 120, trend: nil) }
    }
    func insulin(from: Date, to: Date) async throws -> InsulinLog {
        let bolus = Bolus(id: "\(from)", time: from, units: 1, requested: nil, automatic: false, extended: false, enteredBy: nil)
        return InsulinLog(boluses: [bolus], basals: [], incomplete: from == broken, from: from, to: to)
    }
}

/// Kayıtları yalnız `until` anına kadar gelmiş kaynak.
private actor LateSource: InsulinSource {
    private var until: Date
    init(until: Date) { self.until = until }
    func set(_ until: Date) { self.until = until }
    func readings(minutes: Int) async throws -> [GlucoseReading] { [] }
    func insulin(from: Date, to: Date) async throws -> InsulinLog { InsulinLog(boluses: [], basals: [], incomplete: false, from: from, to: min(to, until)) }
}

@MainActor struct DiaryExportTests {
    private let phone = Phone()
    private let day: TimeInterval = 86_400
    private let nightscout = SourceLogin.nightscout(NightscoutLogin(site: "ornek.example", token: "")!)
    private var state = ExportState()

    @Test mutating func insulinSonGundenBaslayipAcikKalanGunlerleAktarilir() async throws {
        try await phone.connect(keep: true)
        let export = DiaryExport(diary: phone.model)
        let to = phone.clock
        let source = FakeSource(to: to, broken: to.addingTimeInterval(-5 * day))
        let latest = try await source.insulin(from: to.addingTimeInterval(-day), to: to)
        // Sunucu kapalıyken hiçbir gün gönderilmiş sayılmaz.
        await phone.server.setDown(true)
        await export.sendInsulin(latest, from: source, nightscout, state) { $0(&state) }
        #expect(state.insulinSentTo == nil && export.insulinProblem(state) == "İnsülin: Sunucuya ulaşılamadı.")

        // Son gün, sonra 89 eski gün; eksik olan bir gün hariç. Kapanan oturum saklı şifreyle yeniden açılır.
        await phone.server.setDown(false)
        await phone.server.endSessions()
        await export.sendInsulin(latest, from: source, nightscout, state) { $0(&state) }
        var sent = await phone.server.pumpEvents
        #expect(sent.count == 89 && state.insulinSentTo == to && export.insulinProblem(state) == nil)
        #expect(sent[0].from == "2026-12-22T15:30:20.000Z" && sent[0].to == "2026-12-23T15:30:20.000Z")
        #expect(sent[1].from == "2026-09-24T15:30:20.000Z")

        // Son gün yine gönderilir, eski günler gönderilmez. Üç gün açılmadıysa ara tamamlanır.
        await export.sendInsulin(latest, from: source, nightscout, state) { $0(&state) }
        sent = await phone.server.pumpEvents
        #expect(sent.count == 90)
        state.insulinSentTo = to.addingTimeInterval(-3 * day)
        await export.sendInsulin(latest, from: source, nightscout, state) { $0(&state) }
        sent = await phone.server.pumpEvents
        #expect(sent.count == 93)
    }

    /// Kaynağın henüz ulaşmadığı günler gönderilmiş sayılmaz; kayıtlar günler sonra yüklenince ara tamamlanır.
    @Test mutating func gecGelenInsulinSonradanTamamlanir() async throws {
        try await phone.connect(keep: true)
        let export = DiaryExport(diary: phone.model)
        let now = phone.clock
        let glooko = SourceLogin.account(AccountLogin(vendor: .glooko, email: "a@example.com", password: "x", us: false))
        let source = LateSource(until: now.addingTimeInterval(-3.5 * day))
        state.insulinSentTo = now.addingTimeInterval(-5 * day)
        func send() async throws {
            let latest = try await source.insulin(from: now.addingTimeInterval(-day), to: now)
            await export.sendInsulin(latest, from: source, glooko, state) { $0(&state) }
        }
        try await send()
        var sent = await phone.server.pumpEvents
        #expect(sent.count == 2 && state.insulinSentTo == now.addingTimeInterval(-3.5 * day) && export.insulinProblem(state) == nil)
        #expect(sent.map(\.from) == ["2026-12-18T15:30:20.000Z", "2026-12-19T15:30:20.000Z"] && sent[1].to == "2026-12-20T03:30:20.000Z")

        await source.set(now.addingTimeInterval(-3600))
        try await send()
        sent = await phone.server.pumpEvents
        // Son 24 saat, sonra aradaki 2,5 gün.
        #expect(sent.count == 6 && sent[2].to == "2026-12-23T14:30:20.000Z" && sent[3].from == "2026-12-20T03:30:20.000Z")
        #expect(state.insulinSentTo == now.addingTimeInterval(-3600))
    }

    @Test mutating func eksikInsulinListesiAktarilmaz() async throws {
        try await phone.connect()
        let export = DiaryExport(diary: phone.model)
        let to = phone.clock, from = to.addingTimeInterval(-day)
        let source = FakeSource(to: to, broken: from)
        await export.sendInsulin(try await source.insulin(from: from, to: to), from: source, nightscout, state) { $0(&state) }
        #expect(export.insulinProblem(state) == "İnsülin kaydedilemiyor: Nightscout bazı kayıtları eksik gönderdi.")
        #expect(await phone.server.pumpEvents.isEmpty && state.insulinSentTo == nil)
    }

    @Test mutating func olcumlerBirKezGonderilir() async throws {
        try await phone.connect()
        let export = DiaryExport(diary: phone.model)
        let source = FakeSource(to: phone.clock)
        var latest = [GlucoseReading(time: phone.clock.addingTimeInterval(0.7), mgdl: 130, trend: nil)]
        // İlk seferde Nightscout'taki eski ölçümler; sınır dışı değer gönderilmez.
        await export.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        var sent = await phone.server.glucose
        #expect(sent.map(\.readings.count) == [2000, 2000, 499] && state.historySent)
        #expect(sent[0].source == "Nightscout")
        // Sonra yalnız yeni ölçüm.
        await export.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        await export.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        latest.append(GlucoseReading(time: phone.clock.addingTimeInterval(300), mgdl: 135, trend: nil))
        await export.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        sent = await phone.server.glucose
        #expect(sent.dropFirst(3).map(\.readings) == [[.init(at: "2026-12-23T15:30:20Z", mgDl: 130)], [.init(at: "2026-12-23T15:35:20Z", mgDl: 135)]])
        #expect(export.status(state).hasPrefix("Son kayıt "))
    }

    /// Bağlı sensör, kişi bir şey seçmeden günlüğe yazılır; Günlük ekranı neyin elle ekleneceğini söyler.
    @Test mutating func gunlukKayitlarinNeredenGeldiginiSoyler() async throws {
        try await phone.connect()
        let export = DiaryExport(diary: phone.model)
        #expect(export.summary(state, source: nil, insulin: false, failed: false).hasPrefix("Sensör bağlı değil."))
        #expect(export.summary(state, source: .dexcom, insulin: false, failed: true) == "Dexcom okunamıyor. Nedeni Canlı sekmesinde yazar. Bu kaynaktan insülin gelmez; dozları \"+\" ile ekleyin.")
        let source = FakeSource(to: phone.clock)
        let arrivals = phone.model.arrivals
        let latest = [GlucoseReading(time: phone.clock, mgdl: 130, trend: nil)]
        await export.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        #expect(phone.model.arrivals == arrivals + 1)
        let text = export.summary(state, source: .nightscout, insulin: true, failed: false)
        #expect(text.hasPrefix("Şeker otomatik kaydediliyor. Son ölçüm ") && text.hasSuffix("onları elle yazmayın."))
        // Yeni ölçüm yoksa gün yeniden istenmez.
        await export.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        await export.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        #expect(phone.model.arrivals == arrivals + 2)
        state.choice = false
        #expect(export.summary(state, source: .dexcom, insulin: false, failed: false).hasPrefix("Otomatik kayıt kapalı."))
    }

    @Test func eskiSurumunSecimiOkunur() throws {
        func read(_ text: String) throws -> ExportState { try JSONDecoder().decode(ExportState.self, from: Data(text.utf8)) }
        #expect(try read(#"{"on":true,"historySent":true}"#) == { var s = ExportState(choice: true); s.historySent = true; return s }())
        // Eski sürüm dokunulmamış anahtarı da kapalı yazıyordu.
        #expect(try read(#"{"on":false,"historySent":false}"#).choice == nil)
        #expect(try JSONDecoder().decode(ExportState.self, from: JSONEncoder().encode(ExportState(choice: false))).choice == false)
    }

    /// Yüklü eski sürümün üstüne kurulunca sensör girişi kalır, dokunulmamış anahtar günlük sahibinde açılır.
    @Test func guncellemedenSonraGirisKalirVeOtomatikKayitAcilir() async throws {
        let login = SourceLogin.dexcom(DexcomCredentials(username: "ornek", password: "dogru", region: .outsideUS))
        let json = String(decoding: try JSONEncoder().encode(SavedSource(login: login, export: ExportState(choice: false))), as: UTF8.self)
        // Eski sürümün yazdığı alan.
        let old = json.replacingOccurrences(of: #""choice":false"#, with: #""on":false"#)
        #expect(old != json)
        let saved = try JSONDecoder().decode(SavedSource.self, from: Data(old.utf8))
        try await phone.connect()
        #expect(saved.login == login && DiaryExport(diary: phone.model).isOn(saved.export ?? ExportState()))
    }

    @Test mutating func kapaliykenVeOrnekGunlukteGonderilmez() async throws {
        try await phone.start()
        let export = DiaryExport(diary: phone.model)
        let source = FakeSource(to: phone.clock)
        let latest = [GlucoseReading(time: phone.clock, mgdl: 130, trend: nil)]
        await export.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        #expect(!export.isOn(state) && export.status(state).contains("Önce Günlük sekmesinden"))
        #expect(await phone.sampleServer.glucose.isEmpty)

        try await phone.connect()
        state.choice = false
        let personal = DiaryExport(diary: phone.model)
        await personal.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        #expect(await phone.server.glucose.isEmpty)

        // Şifre saklanmadıysa kapanan oturum yeniden giriş ister.
        state.choice = nil
        await phone.server.endSessions()
        await personal.sendGlucose(latest, from: source, nightscout, state) { $0(&state) }
        #expect(personal.status(state) == "Kaydedilemiyor. Günlük sekmesinden giriş yapın." && phone.model.signedOut && !state.historySent)
    }
}
