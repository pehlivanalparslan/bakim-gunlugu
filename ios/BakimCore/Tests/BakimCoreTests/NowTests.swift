import Foundation
import Testing
@testable import BakimCore

private let settings = DoseSettings(periods: [.init(from: "00:00", gramsPerUnit: 10, mgDlPerUnit: 50)], targetMgDl: 100, actionHours: 5,
                                    stepUnits: 0.5, maxUnits: 10, automatic: false)

private func advice(_ level: String = "HIGH", mgDl: Int = 200, dose: Bool = false, active: String = "[]", basis: String = "a") throws -> NowAdvice {
    let result = #","dose":{"units":7,"mealUnits":6,"correctionUnits":2,"activeSubtracted":1,"steps":["Öğün"],"validUntil":"2026-12-23T14:07:00+03:00"}"#
    return try JSONDecoder().decode(NowAdvice.self, from: Data("""
    {"now":"2026-12-23T14:00:00+03:00","glucose":{"mgDl":\(mgDl),"at":"2026-12-23T13:57:00+03:00","source":"Sensör"},"level":"\(level)",
     "title":"Başlık","action":"Yapılacak","activeDoses":\(active)\(dose ? result : ""),"noDose":\(dose ? "[]" : #"["Neden"]"#),"notes":[],"basis":"\(basis)"}
    """.utf8))
}

/// Yalnız öneri isteklerini yanıtlar.
private actor Asked {
    var questions: [NowQuestion] = []
    var saved: DoseSettings?
    var level = "HIGH"
    var active = "[]"
    var basis = "a"
    var mgDl = 200
    var down = false
    init(saved: DoseSettings?) { self.saved = saved }
    func set(level: String) { self.level = level }
    func set(active: String) { self.active = active }
    func set(basis: String) { self.basis = basis }
    func set(mgDl: Int) { self.mgDl = mgDl }
    func set(down: Bool) { self.down = down }
    func save(_ next: DoseSettings) { saved = next }
    func answer(_ question: NowQuestion) throws -> NowAdvice {
        if down { throw DiaryError("Sunucuya ulaşılamadı.") }
        questions.append(question)
        return try advice(level, mgDl: mgDl, dose: question.dosesComplete == true, active: active, basis: basis)
    }
}

private struct AdviceDiary: Diary {
    let asked: Asked
    func signIn(name: String?, password: String) async throws {}
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { throw DiaryError("Beklenmeyen çağrı") }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func saveGlucose(_ glucose: GlucoseUpload) async throws {}
    func savePumpEvents(_ events: PumpEvents) async throws {}
    func report(days: Int) async throws -> Report { throw DiaryError("Beklenmeyen çağrı") }
    func saveTarget(_ target: Target) async throws {}
    func doseSettings() async throws -> DoseSettings? { await asked.saved }
    func saveDoseSettings(_ settings: DoseSettings) async throws { await asked.save(settings) }
    func now(_ question: NowQuestion) async throws -> NowAdvice { try await asked.answer(question) }
}

private struct Saved: DiaryStore {
    let login: DiaryLogin?
    func load() -> DiaryLogin? { login }
    func save(_ login: DiaryLogin) throws {}
    func delete() throws {}
}

@MainActor private func model(_ asked: Asked, personal: Bool = true) throws -> NowModel {
    let login = personal ? try DiaryLogin(address: "ev", code: "ABCDEFGHJKLMNP23", password: nil) : nil
    return NowModel(day: DayModel(store: Saved(login: login), sample: AdviceDiary(asked: asked), makeDiary: { _ in AdviceDiary(asked: asked) }))
}

@MainActor struct NowTests {
    @Test func hesapGosterilirGirdiDegisinceKalkar() async throws {
        let asked = Asked(saved: settings), now = try model(asked)
        now.refresh()
        await now.task?.value
        #expect(now.canCalculate && !now.calculated && now.advice?.dose == nil && now.lifetime == 60)
        now.carbs = "60"
        now.dosesComplete = true
        now.calculate()
        await now.task?.value
        #expect(now.calculated && now.advice?.dose?.units == 7)
        #expect(await asked.questions.last == NowQuestion(carbsG: 60, dosesComplete: true))
        // Rakam yalnız ölçüm eskiyene kadar kalır.
        #expect(now.lifetime == 420)
        now.carbs = "6"
        #expect(!now.calculated)
        #expect(now.lifetime == 60)
    }

    @Test func butunDozlarOnayiHerHesaptaYenidenIstenir() async throws {
        let asked = Asked(saved: settings), now = try model(asked)
        now.refresh()
        await now.task?.value
        now.dosesComplete = true
        now.calculate()
        await now.task?.value
        // Sonuç kalır, onay düşer.
        #expect(now.calculated && now.advice?.dose?.units == 7 && !now.dosesComplete)
        now.calculate()
        await now.task?.value
        #expect(await asked.questions.last?.dosesComplete == false)
        #expect(now.advice?.dose == nil)
        // Ekran her açılışta yeni modelle başlar.
        #expect(try !model(asked).dosesComplete)
    }

    @Test func butunDozlarOnayiSureVeDozDegisinceDuser() async throws {
        let asked = Asked(saved: settings), now = try model(asked)
        await asked.set(active: #"[{"at":"2026-12-23T13:00:00+03:00","units":2,"remainingUnits":1.5}]"#)
        now.refresh()
        await now.task?.value
        now.dosesComplete = true
        // Yalnız kalan etkinin azalması yeni doz değildir.
        await asked.set(active: #"[{"at":"2026-12-23T13:00:00+03:00","units":2,"remainingUnits":1.4}]"#)
        now.refresh()
        await now.task?.value
        now.dropOldConfirmation()
        #expect(now.dosesComplete)
        await asked.set(active: "[]")
        now.refresh()
        await now.task?.value
        #expect(!now.dosesComplete)
        now.dosesComplete = true
        now.confirmedAt = .now - .seconds(301)
        now.calculate()
        await now.task?.value
        #expect(await asked.questions.last?.dosesComplete == false)
        now.dosesComplete = true
        now.confirmedAt = .now - .seconds(301)
        now.dropOldConfirmation()
        #expect(!now.dosesComplete)
    }

    @Test func gecikenYanitinGecerliligiSorudanSayilir() async throws {
        let asked = Asked(saved: settings), now = try model(asked)
        let start = ContinuousClock.now
        var passed = 0.0
        now.clock = { start + .seconds(passed) }
        now.refresh()
        await now.task?.value
        now.dosesComplete = true
        now.calculate()
        passed = 20
        await now.task?.value
        #expect(now.calculated && now.remaining == 400)
        passed = 420
        await now.watch()
        await now.task?.value
        #expect(!now.calculated)
        now.dosesComplete = true
        now.calculate()
        passed = 460
        await now.task?.value
        #expect(!now.calculated && now.gone?.contains("geç geldiği") == true)
    }

    @Test func kayitlarDegisinceRakamKalkar() async throws {
        let asked = Asked(saved: settings), now = try model(asked)
        now.refresh()
        await now.task?.value
        func calculate() async {
            now.dosesComplete = true
            now.calculate()
            await now.task?.value
        }
        await calculate()
        #expect(await now.check())
        #expect(now.calculated && now.gone == nil)
        await asked.set(basis: "b")
        #expect(await !now.check())
        #expect(!now.calculated && now.gone?.contains("Yeniden hesaplayın") == true)
        await calculate()
        #expect(now.calculated && now.gone == nil)
        await asked.set(mgDl: 190)
        #expect(await !now.check())
        #expect(!now.calculated)
        await calculate()
        // Denetlenemeyen rakam kalmaz.
        await asked.set(down: true)
        #expect(await !now.check())
        #expect(now.advice == nil && !now.calculated && now.error == "Sunucuya ulaşılamadı.")
    }

    @Test func gizlenenKetonSecimiGonderilmez() async throws {
        let asked = Asked(saved: settings), now = try model(asked)
        func answered(_ mgDl: Int) async {
            await asked.set(mgDl: mgDl)
            now.refresh()
            await now.task?.value
        }
        await answered(300)
        now.ketones = "none"
        await answered(240)
        #expect(!now.asksKetones && now.ketones == nil)
        await answered(300)
        now.ketones = "present"
        await answered(240)
        // "Var" hesabı durdurur; kişi görüp değiştirebilmelidir.
        #expect(now.asksKetones && now.ketones == "present")
        now.calculate()
        await now.task?.value
        #expect(await asked.questions.last?.ketones == "present")
    }

    @Test func eskiYanitYenisininYerineGecmez() {
        var order = Newest()
        let old = order.start(), next = order.start()
        #expect(order.accept(next) && !order.accept(old))
        let slow = order.start(), last = order.start()
        #expect(order.accept(slow) && order.accept(last))
    }

    @Test func bekleyenHesapGirdiDegisinceGosterilmez() async throws {
        let asked = Asked(saved: settings), now = try model(asked)
        now.refresh()
        await now.task?.value
        let shown = now.answers
        now.dosesComplete = true
        now.calculate()
        let pending = now.task
        now.carbs = "30"
        await pending?.value
        #expect(!now.calculated && !now.busy && now.advice?.dose == nil)
        #expect(now.answers > shown, "Durumun yenilenme süresi yeniden başlamalı")
    }

    @Test func dusukteVeAyarYokkenHesapAcilmaz() async throws {
        let low = Asked(saved: settings)
        await low.set(level: "LOW")
        let now = try model(low)
        now.refresh()
        await now.task?.value
        #expect(!now.canCalculate && !now.needsSettings)
        let empty = try model(Asked(saved: nil))
        empty.refresh()
        await empty.task?.value
        #expect(!empty.canCalculate && empty.needsSettings)
        #expect(await empty.save(settings) == nil)
        await empty.task?.value
        #expect(empty.canCalculate)
    }

    @Test func hataliKarbonhidratVeBaglantiHatasi() async throws {
        let asked = Asked(saved: settings), now = try model(asked, personal: false)
        now.refresh()
        await now.task?.value
        #expect(now.lifetime == nil)
        now.carbs = "altmış"
        now.calculate()
        #expect(now.error?.contains("sayı olarak") == true)
        #expect(await asked.questions.count == 1)
        await asked.set(down: true)
        now.carbs = ""
        now.calculate()
        await now.task?.value
        #expect(now.advice == nil && now.error == "Sunucuya ulaşılamadı.")
    }

    @Test func ayarlarVarsayilanOlmadanOkunur() throws {
        var draft = DoseSettingsDraft(nil)
        #expect(draft.periods.map(\.grams) == [""] && draft.step == nil && draft.automatic == nil && draft.target.isEmpty)
        #expect(throws: InvalidEntry.self) { try draft.settings() }
        draft.periods[0].grams = "10"
        draft.periods[0].factor = "50"
        (draft.target, draft.hours, draft.max, draft.step) = ("100", "5", "10", 0.5)
        #expect(throws: InvalidEntry.self) { try draft.settings() }
        draft.automatic = false
        #expect(try draft.settings() == settings)
        #expect(try DoseSettingsDraft(settings).settings() == settings)
        draft.periods.append(.init(from: nil))
        #expect(throws: InvalidEntry.self) { try draft.settings() }
    }

    @Test func yonMetni() {
        #expect([nil, -2, -1, 0, 1, 2].map(trendText) == ["yönü bilinmiyor", "hızlı düşüyor", "düşüyor", "dengeli", "yükseliyor", "hızlı yükseliyor"])
    }
}

@Test func raporSozlesmesi() throws {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/report-14.json").standardized
    let report = try JSONDecoder().decode(Report.self, from: Data(contentsOf: file))
    #expect(report.bands.count == 5 && report.daily.count == 14 && report.advice.first?.kind == "LOW")
    #expect(report.bands.map(\.limits) == ["54 mg/dL altı", "54–69 mg/dL", "70–180 mg/dL", "181–250 mg/dL", "250 mg/dL üstü"])
    #expect(report.changeText?.hasPrefix("Önceki 14 güne göre ") == true)
    #expect(formatDayMonth("2026-12-23") == "23 Aralık")
    #expect(perDay(5) == "1 saat 12 dakika" && perDay(0) == "0 dakika" && perDay(100) == "24 saat")
    let hour = try #require(report.hours.first)
    #expect(hourText(hour).hasPrefix("00:00–01:00: tipik "))
    #expect(hourRuns(report.hours).count == 1)
    #expect(hourRuns(report.hours.filter { $0.hour != 5 }).map(\.count) == [5, 18])
    let empty = try JSONDecoder().decode(ReportDay.self, from: Data(#"{"day":"2026-12-22","measuredMinutes":0}"#.utf8))
    #expect(dayText(empty) == "22 Aralık: ölçüm yok")
}
