import Foundation
import Testing
@testable import BakimCore

private let fixture = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected/care.json").standardized
private func sampleView() throws -> CareView { try JSONDecoder().decode(CareView.self, from: Data(contentsOf: fixture)) }
private let now = date("2026-12-23T11:00:00Z")

private func message(_ draft: CareDraft) -> String? {
    do { _ = try draft.record(now: now); return nil } catch { return (error as? InvalidEntry)?.message }
}

@Test func bakimSozlesmesiOkunur() throws {
    let view = try sampleView()
    #expect(view.devices.first { $0.item == "set" }?.status == "due")
    #expect(view.nextSite == "armRight")
    #expect(view.ketone?.ketoneMmolL == 0.8)
    #expect(formatDate("2026-12-04T08:00:00+03:00") == "4 Aralık 2026")
    // Sunucunun gönderdiği her kodun ekranda bir adı olmalı.
    #expect(Set(careItems.map(\.code)) == Set(view.devices.map(\.item)))
    #expect(Set(careSites.map(\.code)) == Set(view.sites.map(\.site)))
    #expect(Set(careTests.map(\.code)) == Set(view.checkups.map(\.test)))
}

@Test func degisimSonSureyiOnerirVeYalnizGerekenAlanlariGonderir() throws {
    let view = try sampleView()
    var draft = CareDraft(.change, view, now: now)
    #expect(draft.days == "3")
    draft.site = "armRight"
    let sent = String(decoding: try JSONEncoder().encode(draft.record(now: now)), as: UTF8.self)
    #expect(try JSONDecoder().decode(CareRecord.self, from: Data(sent.utf8))
        == CareRecord(kind: "change", at: "2026-12-23T14:00:00+03:00", item: "set", lastsDays: 3, site: "armRight"))
    #expect(!sent.contains("null") && !sent.contains("vomiting"))
    // Rezervuar vücuda takılmaz; önce seçilen bölge gönderilmez.
    draft.choose(item: "reservoir", view)
    #expect(try draft.record(now: now).site == nil)
    draft.days = "üç"
    #expect(message(draft) == "Kaç gün kullanılacağını sayı olarak yazın, örneğin 3.")
    draft.days = "3"
    draft.time = "14:01"
    #expect(message(draft) == "Kayıt zamanı 14:00 saatinden sonra olamaz.")
}

@Test func bakimSayilariDenetlenir() throws {
    let view = try sampleView()
    var ketone = CareDraft(.ketone, view, now: now)
    for bad in ["", "0,8,1", "-1", "çok"] {
        ketone.ketone = bad
        #expect(message(ketone) == "Ketonu sayı olarak yazın, örneğin 0,8.")
    }
    ketone.ketone = "0,8"
    #expect(try ketone.record(now: now).ketoneMmolL == 0.8)
    var checkup = CareDraft(.checkup, view, now: now)
    checkup.value = "7,2"
    #expect(try checkup.record(now: now).valuePercent == 7.2)
    // Sonuç yalnız HbA1c içindir.
    checkup.choose(test: "eye", view)
    #expect(try checkup.record(now: now).valuePercent == nil)
    #expect(try checkup.record(now: now).everyMonths == 24)
}

@Test func stokKalanAdettenYenidenSayilir() throws {
    let view = try sampleView()
    let supply = try #require(view.supplies.first { $0.item == "sensor" })
    let record = try #require(view.records.first { $0.id == supply.recordId })
    let draft = try #require(CareDraft(record, view))
    #expect(draft.id == supply.recordId && draft.count == String(supply.remaining))
    #expect(try draft.record(now: now).at == "2026-12-23T14:00:00+03:00")
}

@Test func kartKisileriKorur() throws {
    let people = (0..<4).map { CareCard.Contact(name: "Kişi \($0)", phone: "0500 000 00 0\($0)") }
    var draft = CardDraft(CareCard(name: "Örnek", weightKg: 27.5, contacts: people))
    #expect(draft.weight == "27,5")
    #expect(try draft.card() == CareCard(name: "Örnek", weightKg: 27.5, contacts: people))
    draft.contacts[0] = CareCard.Contact()
    #expect(try draft.card().contacts == Array(people.dropFirst()))
    draft.contacts[0].name = "Ad"
    #expect(throws: InvalidEntry.self) { try draft.card() }
}

// MARK: Model

private actor CareServer {
    var saved: [String: CareRecord] = [:]
    var signedIn = true
    var offline = false
    func setSignedIn(_ value: Bool) { signedIn = value }
    func setOffline(_ value: Bool) { offline = value }
    func check() throws {
        if offline { throw DiaryError("Sunucuya ulaşılamadı.") }
        if !signedIn { throw DiaryError("Oturum kapandı.", .signedOut) }
    }
    func save(_ id: String, _ record: CareRecord) throws { try check(); saved[id] = record }
}

private struct CareDiary: Diary {
    let server: CareServer
    func signIn(name: String?, password: String) async throws { await server.setSignedIn(true) }
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView {
        try await server.check()
        return try parseDay(Data(contentsOf: fixture.deletingLastPathComponent().appendingPathComponent("day-2026-12-23.json")))
    }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func care() async throws -> CareView { try await server.check(); return try sampleView() }
    func saveCare(id: String, _ record: CareRecord) async throws { try await server.save(id, record) }
    func deleteCare(id: String) async throws {}
    func saveCard(_ card: CareCard) async throws { try await server.check() }
    func checkExercise(_ check: ExerciseCheck) async throws -> CareAdvice { CareAdvice(level: "ok", title: "Başlayabilir", steps: []) }
}

private final class OneLogin: DiaryStore {
    var login: DiaryLogin?
    init(_ login: DiaryLogin?) { self.login = login }
    func load() -> DiaryLogin? { login }
    func save(_ login: DiaryLogin) throws { self.login = login }
    func delete() throws { login = nil }
}

@MainActor
private func careModel(_ server: CareServer, sample: CareServer = CareServer(), personal: Bool = false) async throws -> CareModel {
    let login = personal ? try DiaryLogin(address: "ev", code: "ABCDEFGHJKLMNP23", password: nil) : nil
    let day = DayModel(store: OneLogin(login), sample: CareDiary(server: sample), makeDiary: { _ in CareDiary(server: server) })
    let model = CareModel(day: day, clock: { date("2026-12-23T15:30:20Z") })
    await model.load()
    return model
}

@MainActor @Test func dogrulanamayanKaydetmeAyniKimlikleYinelenir() async throws {
    let server = CareServer()
    let model = try await careModel(server, personal: true)
    model.add(.ketone)
    guard case .record(var draft) = model.form else { Issue.record("form açılmadı"); return }
    #expect(draft.time == "18:30")
    await model.save()
    #expect(model.message == "Ketonu sayı olarak yazın, örneğin 0,8.")
    draft.ketone = "1,7"
    model.change(.record(draft))
    #expect(model.message == nil)
    await server.setOffline(true)
    await model.save()
    #expect(model.message == "Sunucuya ulaşılamadı." && model.form != nil)
    await server.setOffline(false)
    await model.save()
    #expect(model.form == nil && model.notice == "Kaydedildi.")
    #expect(await server.saved.keys.map { $0 } == [draft.id])
}

@MainActor @Test func oturumKapaninaYazilanlarDururBaglantiKalkincaGider() async throws {
    let server = CareServer(), sample = CareServer()
    let model = try await careModel(server, sample: sample, personal: true)
    model.editCard()
    let form = model.form
    #expect(form != nil)
    await server.setSignedIn(false)
    await model.save()
    #expect(model.day.signedOut && model.form == form)
    // Yeniden girişten sonra form kaldığı yerden kaydedilir.
    await model.day.signIn(password: "x", keep: false)
    #expect(!model.day.signedOut && model.form == form && model.view != nil)
    await model.save()
    #expect(model.form == nil)
    model.editCard()
    // Kişisel kart örnek sunucuya gönderilmez ve örnek kipte görünmez.
    try model.day.disconnect()
    #expect(model.form == nil && model.view == nil)
}

@MainActor @Test func egzersizYanitiDegerDegisinceKalkar() async throws {
    let model = try await careModel(CareServer())
    #expect(model.now == date("2026-12-23T11:00:00Z"))
    model.openCheck()
    var draft = CheckDraft()
    draft.glucose = "150"
    model.change(.check(draft))
    await model.save()
    #expect(model.advice?.title == "Başlayabilir")
    draft.falling = true
    model.change(.check(draft))
    #expect(model.advice == nil)
}

@Test func ilacVeDusukSekerBelirtisiKaydaCevrilir() throws {
    let view = try sampleView()
    #expect(view.medicineNames == ["Örnek vitamin"])
    #expect(message(CareDraft(.medicine, view, now: now)) == "İlacın adını yazın.")
    var hypo = CareDraft(.hypo, view, now: now)
    #expect(try hypo.record(now: now) == CareRecord(kind: "hypo", at: "2026-12-23T14:00:00+03:00"))
    hypo.severe = true
    hypo.text = " Titreme "
    var record = try hypo.record(now: now)
    #expect(record.severe == true && record.text == "Titreme")
    record.id = "h"
    #expect(CareDraft(record, view)?.severe == true)
}
