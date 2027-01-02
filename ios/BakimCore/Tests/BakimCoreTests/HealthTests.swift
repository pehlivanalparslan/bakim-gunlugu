import Foundation
import Testing
@testable import BakimCore

private let contract = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../contract/expected").standardized
private func sampleView() throws -> HealthView {
    try JSONDecoder().decode(HealthView.self, from: Data(contentsOf: contract.appendingPathComponent("health.json")))
}
private func pdf(_ name: String = "rapor.pdf", bytes: Int = 1) -> NewFile { NewFile(name: name, type: NewFile.pdf, data: Data(count: bytes)) }

@Test func saglikSozlesmesiOkunur() throws {
    let view = try sampleView()
    #expect(view.documents.map(\.validity) == ["16 gün kaldı", "50 gün kaldı", nil, "Geçerli"])
    let hba1c = try #require(view.series.first { $0.type == "hba1c" })
    #expect(hba1c.latest == "%7,2" && hba1c.about == "14 Eylül 2026\nönceki %7,6 (10 Haziran 2026)")
    #expect(view.series.first { $0.type == "bloodPressure" }?.latest == "102/64 mmHg")
    #expect(view.series.first { $0.type == "steps" }?.about == "23 Aralık 2026\n7 günlük ortalama 9300 adım")
    let vitamin = try #require(view.series.first { $0.type == "vitaminD" })
    #expect(vitamin.outside && vitamin.values.first?.limits == "Rapordaki aralık 20–50")
    // Sunucunun gönderdiği her grubun ekranda bir adı olmalı.
    #expect(Set(measureGroups.map(\.code)) == Set(view.measureTypes.map(\.group)))
}

@Test func belgeTaslagiSinirlariSoyler() throws {
    let view = try sampleView()
    var draft = DocumentDraft(try #require(view.documents.first { $0.type == "cozger" }), view)
    // Ad, türün adıyla aynıysa ayrıca gönderilmez.
    #expect(try draft.input() == DocumentInput(type: "cozger", issued: "2025-02-12", validUntil: "2027-02-11", institution: "Örnek Devlet Hastanesi"))
    let kind = view.documentType("cozger")
    #expect(noticeOptions(kind, chosen: 45).map(\.code) == ["", "7", "14", "30", "45", "60", "120", "180"])
    #expect(noticeOptions(kind, chosen: nil).first?.name == "90 gün önce (önerilen)")
    #expect(noticeOptions(view.documentType("labResult"), chosen: nil).first?.name == "Hatırlatma yok")
    draft.noticeDays = 180
    #expect(try draft.input().noticeDays == 180)
    try draft.add((0..<10).map { _ in pdf() })
    #expect(throws: InvalidEntry.self) { try draft.add([pdf()]) }
    var other = DocumentDraft(view)
    #expect(throws: InvalidEntry.self) { try other.add([pdf(bytes: DocumentDraft.maxBytes + 1)]) }
    #expect(throws: InvalidEntry.self) { try other.add((0..<3).map { _ in pdf(bytes: DocumentDraft.maxBytes) }) }
    #expect(other.added.isEmpty)
    draft.validUntil = "2025-02-11"
    #expect(throws: InvalidEntry.self) { try draft.input() }
}

@Test func dosyaIcerigineGoreTaninir() throws {
    #expect(try NewFile(name: "a", data: Data("%PDF-1.7".utf8), shrink: { _ in nil }).type == NewFile.pdf)
    let photo = try NewFile(name: "a", data: Data([1, 2]), shrink: { _ in Data([9]) })
    #expect(photo.type == NewFile.jpeg && photo.data == Data([9]))
    #expect(throws: InvalidEntry.self) { try NewFile(name: "a.txt", data: Data("metin".utf8), shrink: { _ in nil }) }
    #expect(throws: InvalidEntry.self) { try NewFile(name: "a", data: nil, shrink: { $0 }) }
}

@Test func olcuYalnizTurununAlanlariniGonderir() throws {
    let view = try sampleView()
    var draft = MeasureDraft(view, type: "weight")
    (draft.value, draft.value2, draft.low, draft.name) = ("27,5", "9", "1", "x")
    let weight = try #require(view.measureType("weight")), tsh = try #require(view.measureType("tsh")), other = try #require(view.measureType("otherLab"))
    #expect(try draft.input(weight) == MeasureInput(type: "weight", day: "2026-12-23", value: 27.5))
    draft.type = "tsh"
    #expect(try draft.input(tsh) == MeasureInput(type: "tsh", day: "2026-12-23", value: 27.5, low: 1))
    draft.type = "otherLab"
    #expect(throws: InvalidEntry.self) { try draft.input(other) }
    draft.type = "bloodPressure"
    draft.value2 = "x"
    #expect(throws: InvalidEntry.self) { try draft.input(weight) }
}

@Test func aktarilanDegerYuvarlanirSinirDisindakiAtlanir() throws {
    let view = try sampleView()
    func one(_ type: String, _ value: Double, _ value2: Double? = nil, day: String = "2026-12-22") -> DailyValue? {
        importable([DailyValue(type: type, day: day, value: value, value2: value2)], view).first
    }
    #expect(one("weight", 30.2513)?.value == 30.3)
    #expect(one("bloodPressure", 102.6, 64.5) == DailyValue(type: "bloodPressure", day: "2026-12-22", value: 103, value2: 65))
    #expect(one("bloodPressure", 102) == nil && one("bloodPressure", 60, 80) == nil)
    #expect(one("weight", 0.2) == nil && one("weight", .nan) == nil && one("bilinmeyen", 1) == nil)
    #expect(one("steps", 10, day: "2026-12-24") == nil)
}

@Test func uykuUyanilanGuneYazilirVeCakismaBirKezSayilir() {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "Europe/Istanbul")!
    func sleep(_ from: String, _ to: String) -> DateInterval { DateInterval(start: date("2026-12-\(from):00+03:00"), end: date("2026-12-\(to):00+03:00")) }
    let nights = sleepHours([
        sleep("21T22:00", "22T02:00"), sleep("22T01:00", "22T07:00"), sleep("22T03:00", "22T04:00"), // telefon ve saat
        sleep("22T13:00", "22T14:30"), // öğle uykusu
        sleep("22T23:00", "23T06:00"),
    ], calendar: calendar)
    #expect(nights == [DailyValue(type: "sleepHours", day: "2026-12-22", value: 10.5), DailyValue(type: "sleepHours", day: "2026-12-23", value: 7)])
}

// MARK: Model

private actor HealthServer {
    var calls: [String] = []
    var failing: String?
    var signedIn = true
    func set(failing: String?) { self.failing = failing }
    func set(signedIn: Bool) { self.signedIn = signedIn }
    func call(_ name: String) throws {
        if !signedIn { throw DiaryError("Oturum kapandı.", .signedOut) }
        calls.append(name)
        if let failing, name.contains(failing) { throw DiaryError("Yüklendiği doğrulanamadı.") }
    }
}

private struct HealthFake: Diary {
    let server: HealthServer
    func signIn(name: String?, password: String) async throws { await server.set(signedIn: true) }
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { try parseDay(Data(contentsOf: contract.appendingPathComponent("day-2026-12-23.json"))) }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func health() async throws -> HealthView {
        guard await server.signedIn else { throw DiaryError("Oturum kapandı.", .signedOut) }
        return try sampleView()
    }
    func saveDocument(id: String, _ document: DocumentInput) async throws { try await server.call("belge \(id)") }
    func saveFile(document: String, _ file: NewFile) async throws { try await server.call("dosya \(file.name) \(file.id)") }
    func importHealth(_ data: HealthImport) async throws { try await server.call("aktar \(data.source) \(data.measures.count)") }
}

private final class OneLogin: DiaryStore {
    var login: DiaryLogin?
    init(_ login: DiaryLogin?) { self.login = login }
    func load() -> DiaryLogin? { login }
    func save(_ login: DiaryLogin) throws { self.login = login }
    func delete() throws { login = nil }
}

@MainActor
private func healthModel(_ server: HealthServer) async throws -> HealthModel {
    let login = try DiaryLogin(address: "ev", code: "ABCDEFGHJKLMNP23", password: nil)
    let day = DayModel(store: OneLogin(login), sample: HealthFake(server: HealthServer()), makeDiary: { _ in HealthFake(server: server) })
    let model = HealthModel(day: day, shrink: { _ in nil })
    await model.load()
    return model
}

@MainActor @Test func yaridaKalanYuklemeAyniKimlikleSurer() async throws {
    let server = HealthServer()
    let model = try await healthModel(server)
    model.addDocument()
    let content = Data("%PDF-1".utf8)
    await model.add { [PickedFile(name: "bir", data: content), PickedFile(name: "iki", data: content)] }
    await server.set(failing: "iki")
    await model.save()
    #expect(model.message == "Yüklendiği doğrulanamadı.")
    guard case .document(let draft) = model.form else { Issue.record("form kapandı"); return }
    #expect(draft.stored.count == 1 && draft.added.map(\.name) == ["iki"])
    await server.set(failing: nil)
    await model.save()
    #expect(model.form == nil && model.notice == "Belge kaydedildi.")
    let calls = await server.calls
    // Ulaşan dosya yeniden gönderilmez; kalan aynı kimlikle yinelenir.
    #expect(calls.count == 5 && calls[0] == calls[3] && calls[2] == calls[4])
    #expect(calls.filter { $0.contains("bir") }.count == 1)
}

@MainActor @Test func paylasilanBelgeGiristenSonraAcilirKaydetmedenGitmez() async throws {
    let server = HealthServer()
    await server.set(signedIn: false)
    let model = try await healthModel(server)
    model.receive([PickedFile(name: "rapor.pdf", data: Data("%PDF-1".utf8))])
    await model.openWaiting()
    #expect(model.day.signedOut && model.form == nil && model.waitingCount == 1)
    await model.day.signIn(password: "x", keep: false)
    await model.load()
    await model.openWaiting()
    guard case .document(let draft) = model.form else { Issue.record("form açılmadı"); return }
    #expect(draft.added.map(\.name) == ["rapor.pdf"] && model.waitingCount == 0)
    #expect(await server.calls.isEmpty)
    // Bağlantı kalkınca belge örnek sunucuya taşınmaz.
    try model.day.disconnect()
    #expect(model.form == nil && model.view == nil)
}

@MainActor @Test func saglikUygulamasindanAktarir() async throws {
    let server = HealthServer()
    let model = try await healthModel(server)
    await model.importFrom("Apple Sağlık", days: 90) { [DailyValue(type: "steps", day: "2026-12-22", value: 9100), DailyValue(type: "weight", day: "2026-12-22", value: 0)] }
    #expect(await server.calls == ["aktar Apple Sağlık 1"])
    #expect(model.notice == "Apple Sağlık: 1 günlük değer aktarıldı.")
    await model.importFrom("Apple Sağlık", days: 90) { nil }
    #expect(model.message == "Apple Sağlık okunamadı. Yeniden deneyin.")
    await model.importFrom("Apple Sağlık", days: 90) { [] }
    #expect(model.message?.hasPrefix("Son 90 günde") == true)
}
