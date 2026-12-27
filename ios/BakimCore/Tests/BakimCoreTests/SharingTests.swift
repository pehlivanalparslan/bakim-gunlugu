import Foundation
import Testing
@testable import BakimCore

private let moment = "2026-12-23T18:30:00+03:00"
private func parse<T: Decodable>(_ json: String) -> T { try! JSONDecoder().decode(T.self, from: Data(json.utf8)) }

private func careTask(version: Int = 1, status: String = "waiting", closed: Bool = false) -> CareTask {
    parse("""
    {"id":"t1","version":\(version),"kind":"insulin","title":"Öğle dozu","createdBy":"Anne","audience":["Anne","Teyze"],
     "status":"\(status)","statusText":"","closed":\(closed),"stages":[],"actions":["take","report"]}
    """)
}

private let membersView: MembersView = parse("""
{"now":"\(moment)","ownerName":"Anne","members":[],
 "roles":[{"code":"school","name":"Okul","days":120,"maxDays":366,"permissions":["card","tasks"]}],
 "permissions":[{"code":"glucose","name":"","description":"","action":false},
                {"code":"insulin","name":"","description":"","action":false},
                {"code":"dose","name":"","description":"","action":true,"needs":["glucose","insulin"]},
                {"code":"card","name":"","description":"","action":false}]}
""")

private func person(_ permissions: String..., owner: Bool = false) -> Me {
    Me(id: "x", name: "Teyze", roleName: "Geçici refakatçi", owner: owner, permissions: permissions, until: nil)
}

private actor Home {
    var me: Me?
    var ended = false
    var loseReply = false
    var calls: [String] = []
    var requests: [String] = []
    var actions: [TaskAction] = []

    init(_ me: Me?) { self.me = me }
    func end() { ended = true }
    func lose(_ value: Bool) { loseReply = value }
    func add(_ call: String) { calls.append(call) }
    func check() throws { if ended { throw DiaryError("Oturum kapandı.", .signedOut) } }
    func act(_ request: String, _ action: TaskAction) throws {
        requests.append(request)
        actions.append(action)
        if loseReply { throw DiaryError("Yanıt alınamadı.") }
    }
}

private struct HomeDiary: Diary {
    let home: Home
    func signIn(name: String?, password: String) async throws {
        await home.add("giriş \(name ?? "sahip")")
        if await home.ended { throw DiaryError("Erişiminiz sona erdi.", .wrongPassword) }
    }
    func join(invite: String, password: String) async throws -> String { await home.add("katıl \(invite)"); return "Teyze" }
    func signOut() async throws {}
    func me() async throws -> Me? { try await home.check(); return await home.me }
    func day(_ day: String) async throws -> DayView {
        await home.add("gün")
        return parse(#"{"day":"2026-12-23","today":"2026-12-23","now":"\#(moment)","summary":{"gaps":[]},"events":[],"hidden":["insulin","meals"]}"#)
    }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func tasks() async throws -> TasksView {
        try await home.check()
        return TasksView(now: moment, people: [TaskPerson(id: "owner", name: "Anne"), TaskPerson(id: "x", name: "Teyze")], tasks: [careTask()])
    }
    func readTask(id: String) async throws { await home.add("okundu") }
    func act(task: String, request: String, _ action: TaskAction) async throws { try await home.act(request, action) }
    func members() async throws -> MembersView { membersView }
    func previewMember(_ input: MemberInput) async throws -> AccessPreview { AccessPreview(text: "Önizleme", lines: []) }
    func saveMember(id: String, _ input: MemberInput) async throws { await home.add("kaydet \(input.name)") }
    func inviteMember(id: String) async throws -> Invite { Invite(code: "ABCD-EFGH", validUntil: moment) }
    func nameOwner(_ name: String) async throws { await home.add("ad \(name)") }
}

private final class Store: DiaryStore {
    var login: DiaryLogin?
    init(_ login: DiaryLogin?) { self.login = login }
    func load() -> DiaryLogin? { login }
    func save(_ login: DiaryLogin) throws { self.login = login }
    func delete() throws { login = nil }
}

@MainActor
private func openDay(_ home: Home, name: String? = "Teyze", password: String? = nil) async throws -> (DayModel, Store) {
    var login = try DiaryLogin(address: "ev", code: "ABCDEFGHJKLMNP23", password: password)
    login.name = name
    let store = Store(login)
    let model = DayModel(store: store, sample: HomeDiary(home: Home(nil)), makeDiary: { _ in HomeDiary(home: home) }, clock: { date(moment) })
    model.load("today")
    await model.task?.value
    return (model, store)
}

// MARK: Formlar

@Test func izinGerektirdikleriyleAcilirBagliOlanlarlaKapanir() {
    let all = membersView.permissions
    var draft = MemberDraft()
    draft.set(all[2], true, all)
    #expect(draft.permissions == ["dose", "glucose", "insulin"])
    draft.set(all[0], false, all)
    #expect(draft.permissions == ["insulin"])
}

@Test func rolYalnizVerilebilecekIzinleriVeSureyiDoldurur() throws {
    var draft = MemberDraft()
    #expect(throws: InvalidEntry.self) { try draft.input() }
    draft.choose(membersView.roles[0], membersView)
    #expect(throws: InvalidEntry.self) { try draft.input() }
    draft.name = " Öğretmen "
    #expect(try draft.input() == MemberInput(name: "Öğretmen", role: "school", permissions: ["card"], until: "2027-04-22T18:30:00+03:00"))
}

@Test func bildirimdeBilinmeyenMiktarSifirOlmaz() throws {
    var report = ReportDraft(careTask(), now: date(moment))
    #expect(throws: InvalidEntry.self) { try report.action() }
    report.outcome = .partial
    #expect(try report.action().units == nil)
    #expect(try report.action().givenAt == moment)
    // Boş alan hiç gönderilmez.
    #expect(try !String(decoding: JSONEncoder().encode(report.action()), as: UTF8.self).contains("units"))
    report.units = "1,5"
    #expect(try report.action().units == 1.5)
    report.units = "çok"
    #expect(throws: InvalidEntry.self) { try report.action() }
    // Yapılmadıysa daha önce yazılan miktar ve saat gönderilmez.
    report.outcome = .notDone
    #expect(try report.action().units == nil && report.action().givenAt == nil)
}

@Test func duzeltmeNedenIster() throws {
    var report = ReportDraft(careTask(status: "review"), now: date(moment))
    report.outcome = .done
    #expect(throws: InvalidEntry.self) { try report.action() }
    report.reason = "Yanlış yazdım"
    #expect(try report.action().reason == "Yanlış yazdım")
    #expect(!careTask(status: "cancelled", closed: true).correcting)
}

@Test func degisenIslemYeniKimlikAlir() {
    var ids = RequestIds()
    let first = ids.id("t1", TaskAction("take", careTask()))
    #expect(ids.id("t1", TaskAction("take", careTask())) == first)
    #expect(ids.id("t1", TaskAction("take", careTask(version: 2))) != first)
}

@Test func eskiSaklananBaglantiGunlukSahibidir() {
    let old: DiaryLogin = parse(#"{"address":"ev:8443","code":"ABCDEFGHJKLMNP23"}"#)
    #expect(old.name == nil)
}

// MARK: İzinler ve oturum

@MainActor @Test func izinOlmayanIsVeBolumGosterilmez() async throws {
    let (model, _) = try await openDay(Home(person("glucose", "tasks")))
    #expect(model.view?.hiddenText == "insülin kayıtları, öğünler")
    #expect(Filter.allCases.filter { $0.shown(in: model.view!) } == [.all, .glucose])
    #expect(!model.canAdd && !model.seesReport && model.seesCare && !model.owner)
    #expect(!DiaryExport(diary: model).possible)
}

@MainActor @Test func yalnizVerilebilenTurEklenir() async throws {
    let (model, _) = try await openDay(Home(person("glucose", "write")))
    // Davetli kişinin kendi sensörü, o seçmeden sahibin günlüğüne yazılmaz.
    let export = DiaryExport(diary: model)
    #expect(export.possible && !export.isOn(ExportState()) && export.isOn(ExportState(choice: true)))
    model.add(today: true)
    #expect(model.draft?.type == .fingerstick)
}

@MainActor @Test func gunlukIzniYoksaGunIstenmezVeKayitYokDenmez() async throws {
    let home = Home(person("card"))
    let (model, _) = try await openDay(home)
    guard case .notShared = model.state else { Issue.record("Paylaşılmadığı söylenmedi"); return }
    #expect(await home.calls.isEmpty)
}

@MainActor @Test func davetKoduylaKatilaninAdiSaklanir() async throws {
    let home = Home(person("card"))
    let (model, store) = try await openDay(home, name: nil)
    await model.signIn(password: "uzun bir şifre 1", keep: true, invite: "KODU")
    #expect(store.login?.name == "Teyze" && store.login?.password == "uzun bir şifre 1")
    #expect(await home.calls == ["katıl KODU"])
}

@MainActor @Test func erisimiBitenKisininVerisiEkrandaKalmaz() async throws {
    let home = Home(person("glucose", "tasks"))
    let (model, store) = try await openDay(home, password: "eski şifre")
    let tasks = TaskModel(day: model)
    await tasks.load()
    #expect(tasks.view != nil)
    await home.end()
    await tasks.load()
    #expect(model.signedOut && model.view == nil)
    #expect(model.message == "Erişiminiz sona erdi." && store.login?.password == nil)
    // Bir kez denenir; yinelenen yanlış giriş sunucuyu kilitler.
    #expect(await home.calls.filter { $0 == "giriş Teyze" }.count == 1)
}

@MainActor @Test func baskaKisiGirinceOncekininFormuVeGorevleriKalmaz() async throws {
    let (model, _) = try await openDay(Home(person("glucose", "write", "tasks")))
    let tasks = TaskModel(day: model)
    await tasks.load()
    tasks.add()
    model.add(today: true)
    #expect(tasks.form != nil && model.draft != nil)
    await model.signIn(name: "Öğretmen", password: "x", keep: false)
    #expect(tasks.form == nil && tasks.view == nil && model.draft == nil)
}

// MARK: Bakım devri ve paylaşım

@MainActor @Test func yanitKaybolursaAyniKimlikleYenidenGider() async throws {
    let home = Home(person("tasks"))
    let (model, _) = try await openDay(home)
    let tasks = TaskModel(day: model)
    await tasks.load()
    let task = try #require(tasks.view?.tasks.first)
    await tasks.expand(task)
    await tasks.expand(task)
    await tasks.expand(task)
    #expect(await home.calls == ["okundu"])

    await home.lose(true)
    await tasks.act(task, TaskAction("take", task))
    #expect(tasks.message == "Yanıt alınamadı.")
    await home.lose(false)
    await tasks.act(task, TaskAction("take", task))
    #expect(tasks.message == nil)
    let requests = await home.requests
    #expect(requests.count == 2 && requests[0] == requests[1])
}

@MainActor @Test func bildirimFormuHatadaAcikKalir() async throws {
    let home = Home(person("tasks"))
    let (model, _) = try await openDay(home)
    let tasks = TaskModel(day: model)
    await tasks.load()
    tasks.report(careTask())
    await tasks.save()
    #expect(tasks.message == "Sonucu seçin." && tasks.form != nil)
    guard case .report(var draft) = tasks.form else { return }
    draft.outcome = .partial
    tasks.change(.report(draft))
    await tasks.save()
    #expect(tasks.form == nil && tasks.notice == "Bildirildi.")
    #expect(await home.actions.first?.outcome == "partial")
}

@MainActor @Test func kisiOnizlenmedenKaydedilmez() async throws {
    let home = Home(person("sharing", owner: true))
    let (model, _) = try await openDay(home)
    let sharing = SharingModel(day: model)
    sharing.open()
    await sharing.load()
    sharing.add()
    await sharing.save()
    #expect(await home.calls.isEmpty)
    guard case .member(var draft) = sharing.page else { Issue.record("Form açılmadı"); return }
    draft.name = "Öğretmen"
    draft.choose(membersView.roles[0], membersView)
    sharing.change(.member(draft))
    await sharing.preview()
    guard case .preview = sharing.page else { Issue.record("Önizleme açılmadı"); return }
    #expect(await home.calls.isEmpty)
    await sharing.save()
    #expect(sharing.page == .invite(name: "Öğretmen", Invite(code: "ABCD-EFGH", validUntil: moment)))
}

@MainActor @Test func sahipAdiniDegistirinceEskiAdlaGirilmez() async throws {
    let (model, store) = try await openDay(Home(person("sharing", owner: true)))
    let sharing = SharingModel(day: model)
    sharing.open()
    await sharing.load()
    sharing.change(.ownerName("Baba"))
    sharing.editName()
    await sharing.saveName()
    #expect(store.login?.name == nil && sharing.opened && sharing.page == nil)
}

@MainActor @Test func saglikIzniYoksaBelgelerIstenmez() async throws {
    let (model, _) = try await openDay(Home(person("card")))
    let health = HealthModel(day: model, shrink: { $0 })
    await health.load()
    // İstenseydi sahte sunucu hata verirdi.
    #expect(health.failure == nil && health.view == nil && !health.write)
}
