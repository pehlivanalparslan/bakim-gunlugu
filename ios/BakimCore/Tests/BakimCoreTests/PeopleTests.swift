import Foundation
import Testing
@testable import BakimCore

private let host = "gunluk.example.com:443"
private let link = InviteLink(address: host, server: "", invite: "KOD-1234")
private let until = "2026-12-30T18:30:00+03:00"
private let password = "uzun bir şifre 1"
private let ece = DiaryChoice(id: "a", person: "Ece", role: "Refakatçi", owner: false)
private let can = DiaryChoice(id: "b", person: "Can", role: "Günlük sahibi", owner: true)

/// Birden çok günlüklü sahte sunucu; kuralların kendisi sunucudadır.
private actor Many {
    var diaries: [DiaryChoice]
    var mayCreate = false
    var signedIn: Bool
    var consent: ConsentInfo?
    var info = InviteInfo(newFamily: false, owner: false, person: "Can", name: "Teyze", validUntil: until)
    var sent: [String] = []

    init(_ diaries: [DiaryChoice], signedIn: Bool = true, consent: ConsentInfo? = nil) {
        (self.diaries, self.signedIn, self.consent) = (diaries, signedIn, consent)
    }

    func allowCreating() { mayCreate = true }
    func log(_ text: String) { sent.append(text) }
    func check() throws { if !signedIn { throw DiaryError("Oturum kapandı.", .signedOut) } }
    func enter() { signedIn = true }
    func leave() { signedIn = false }
    func remove(_ id: String) { diaries.removeAll { $0.id == id } }
    func add(_ diary: DiaryChoice) -> DiaryChoice {
        diaries.append(diary)
        return diary
    }
    func give() { consent = consent.map { ConsentInfo(version: $0.version, controller: $0.controller, place: $0.place, givenAt: until) } }
    func account() throws -> Account {
        try check()
        return Account(login: "teyze", name: "Teyze", mayCreate: mayCreate, diaries: diaries)
    }
    func owns(_ id: String?) -> Bool { diaries.first { $0.id == id }?.owner == true }
}

private final class ManyDiary: Diary, @unchecked Sendable {
    let server: Many
    let diary: String?
    private(set) var consent: ConsentInfo?

    init(_ server: Many, _ diary: String?) { (self.server, self.diary) = (server, diary) }

    func server() async throws -> ServerInfo { ServerInfo(many: true, consent: await server.consent) }
    func open(_ diary: String?) -> any Diary { ManyDiary(server, diary) }
    func account() async throws -> Account { try await server.account() }
    func signIn(name: String?, password: String) async throws { await server.enter() }
    func signOut() async throws { await server.leave() }
    func lookAtInvite(_ code: String) async throws -> InviteInfo {
        if code != link.invite { throw DiaryError("Davet kodu geçersiz.") }
        return await server.info
    }
    func signUp(_ person: NewPerson) async throws -> String {
        await server.log("hesap \(person.login) \(person.code) \(person.notice ?? "")")
        await server.enter()
        return "KURTAR-1"
    }
    func joinDiary(_ code: String) async throws -> DiaryChoice {
        try await server.check()
        await server.log("katıl \(code)")
        return await server.add(can)
    }
    func createDiary(_ person: String) async throws -> DiaryChoice {
        await server.add(DiaryChoice(id: "c", person: person, role: "Günlük sahibi", owner: true))
    }
    func giveConsent(_ version: String) async throws {
        await server.log("onay \(version) \(diary ?? "")")
        await server.give()
    }
    func me() async throws -> Me? {
        try await server.check()
        consent = await server.consent
        return Me(id: "x", name: "Teyze", roleName: "", owner: await server.owns(diary),
                  permissions: ["glucose", "insulin", "meals", "write", "history", "care", "sharing"], until: nil)
    }
    func day(_ day: String) async throws -> DayView {
        try await server.check()
        await server.log("gün \(diary ?? "")")
        return try parseDay(Data(#"{"day":"2026-12-23","today":"2026-12-23","now":"2026-12-23T18:30:00+03:00","summary":{"gaps":[]},"events":[]}"#.utf8))
    }
    func saveEntry(id: String, _ entry: Entry) async throws { await server.log("kayıt \(entry.type) \(diary ?? "")") }
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func savePumpEvents(_ events: PumpEvents) async throws { await server.log("doz \(diary ?? "")") }
    func saveGlucose(_ glucose: GlucoseUpload) async throws { await server.log("ölçüm \(glucose.readings.count) \(diary ?? "")") }
}

private final class Memory: DiaryStore {
    var saved: DiaryLogin?
    func load() -> DiaryLogin? { saved }
    func save(_ login: DiaryLogin) throws { saved = login }
    func delete() throws { saved = nil }
}

private final class OneReading: GlucoseSource {
    func readings(minutes: Int) async throws -> [GlucoseReading] { [GlucoseReading(time: date("2026-12-23T18:25:00+03:00"), mgdl: 120, trend: nil)] }
}

private final class OneDose: InsulinSource {
    func readings(minutes: Int) async throws -> [GlucoseReading] { [] }
    func insulin(from: Date, to: Date) async throws -> InsulinLog {
        InsulinLog(boluses: [Bolus(id: "b", time: from.addingTimeInterval(60), units: 2.5, requested: nil, automatic: false, extended: false, enteredBy: nil)], basals: [], incomplete: false, from: from, to: to)
    }
}

@MainActor
private final class Home {
    let server: Many
    let store = Memory()
    let day: DayModel
    let people: PeopleModel

    init(_ server: Many, _ login: DiaryLogin?) {
        self.server = server
        store.saved = login
        day = DayModel(store: store, sample: ManyDiary(Many([]), nil), makeDiary: { ManyDiary(server, $0.diary) }, clock: { date("2026-12-23T15:30:20Z") })
        people = PeopleModel(day: day)
    }

    /// Günlük seçimi yeni bir iş başlatabilir; sonuncusu bitene kadar beklenir.
    func settle() async {
        while let task = day.task {
            await task.value
            if task == day.task { break }
        }
    }

    func start() async {
        day.load("today")
        await settle()
    }

    func open(_ diary: DiaryChoice) async {
        people.open(diary)
        await settle()
    }
}

private func login(_ diary: DiaryChoice? = nil, address: String = host) throws -> DiaryLogin {
    var login = try DiaryLogin(address: address, code: "", password: nil)
    (login.name, login.many, login.diary, login.person) = ("teyze", true, diary?.id, diary?.person)
    return login
}

@MainActor struct PeopleTests {
    @Test func ikiCocugunKaydiKendiGunlugeGider() async throws {
        let home = Home(Many([ece, can]), try login(ece))
        await home.start()
        #expect(home.day.person == "Ece" && home.day.view != nil && !home.people.covers)
        home.day.add(today: true, type: .insulin)
        var draft = try #require(home.day.draft)
        draft.units = "2"
        home.day.change(draft)
        #expect(await home.day.save())
        await home.open(can)
        #expect(home.day.person == "Can" && home.store.saved?.diary == "b")
        home.day.add(today: true, type: .insulin)
        draft = try #require(home.day.draft)
        draft.units = "3"
        home.day.change(draft)
        #expect(await home.day.save())
        #expect(await home.server.sent.filter { $0.hasPrefix("kayıt") } == ["kayıt insulin a", "kayıt insulin b"])
    }

    @Test func gunlukDegisinceYarimFormVeOncekininIzinleriKalmaz() async throws {
        let home = Home(Many([ece, can]), try login(ece))
        await home.start()
        home.day.add(today: true, type: .meal)
        home.day.advising = true
        let before = home.day.who
        home.day.open(can)
        #expect(home.day.draft == nil && home.day.me == nil && !home.day.advising && home.day.view == nil)
        // Önceki günlük için başlamış işin kalanı yeni günlüğe gitmez.
        await #expect(throws: CancellationError.self) { try await home.day.request(for: before) { try await $0.deleteEntry(id: "x") } }
    }

    @Test func ikiGunluguOlanKisiSecerErisimBitinceSecimeDoner() async throws {
        let home = Home(Many([ece, can], signedIn: false), try login())
        await home.start()
        #expect(home.day.signedOut && !home.people.covers)
        await home.day.signIn(name: "teyze", password: password, keep: false)
        await home.settle()
        guard case .choosing = home.day.state else { throw InvalidEntry(message: "seçim ekranı açılmadı") }
        #expect(home.people.covers)
        await home.open(ece)
        #expect(home.day.person == "Ece" && !home.people.covers)
        await home.server.remove("a")
        _ = await home.server.add(DiaryChoice(id: "c", person: "Deniz", role: "Ebeveyn", owner: false))
        await home.people.show(.account)
        #expect(home.day.person == nil && home.people.covers)
    }

    @Test func davetHesapAcarKatarVeKoduBirKezGosterir() async throws {
        let consent = ConsentInfo(version: "v1", controller: "Ali", place: "Paris", givenAt: until)
        let home = Home(Many([], signedIn: false, consent: consent), nil)
        home.people.receive(link)
        #expect(home.people.covers)
        await home.people.look()
        #expect(home.people.invited?.info.text == "Can için tutulan günlüğe \"Teyze\" adıyla davet edildiniz." && !home.people.hasAccount)
        await home.people.signUp(name: "Teyze", login: " teyze ", password: password, keep: false)
        await home.settle()
        #expect(await home.server.sent == ["hesap teyze KOD-1234 v1", "katıl KOD-1234", "gün b"])
        #expect(home.people.recoveryCode == "KURTAR-1" && home.people.covers)
        home.people.saved()
        #expect(!home.people.covers && home.day.person == "Can" && home.day.invitation == nil)
        // Kişi istemedikçe şifre telefonda kalmaz.
        #expect(home.store.saved == (try login(can)))
    }

    @Test func hesabiOlanKisiOnaylayarakKatilir() async throws {
        let home = Home(Many([ece]), try login(ece))
        await home.start()
        home.people.receive(link)
        await home.people.look()
        #expect(home.people.hasAccount)
        #expect(await !home.server.sent.contains { $0.hasPrefix("katıl") })
        await home.people.join()
        await home.settle()
        #expect(home.day.person == "Can" && home.day.invitation == nil && !home.people.covers)
    }

    @Test func gecersizVeBaskaSunucununDavetiNedeniniSoyler() async throws {
        let home = Home(Many([ece]), try login(ece))
        await home.start()
        home.people.receive(InviteLink(address: host, server: "", invite: "ESKI"))
        await home.people.look()
        #expect(home.people.refused == "Davet kodu geçersiz.")
        home.people.receive(InviteLink(address: "baska.example.com:443", server: "", invite: "X"))
        await home.people.look()
        #expect(home.people.refused?.hasPrefix("Bu telefon başka bir sunucuya bağlı") == true)
        home.people.drop()
        #expect(!home.people.covers && home.day.person == "Ece")
    }

    @Test func baglanmaFormundaYazilanDavetHesapSayfasiniAcar() async throws {
        let home = Home(Many([], signedIn: false), nil)
        home.day.openConnect()
        await home.day.connect(address: "", code: "", password: "", keep: false, invite: link.web)
        #expect(home.day.invitation == link && !home.day.connecting && home.people.covers)
    }

    @Test func baglanmaEkraninaYapistirilanBaglantiDavetiAcar() {
        let home = Home(Many([], signedIn: false), nil)
        home.day.openConnect()
        home.day.openInvite(link)
        #expect(home.day.invitation == link && !home.day.connecting && home.people.covers)
    }

    @Test func rizaVerilmedenKayitOkunmaz() async throws {
        let home = Home(Many([], consent: ConsentInfo(version: "v1", controller: "Ali", place: "Paris", givenAt: nil)), try login())
        await home.server.allowCreating()
        await home.start()
        #expect(home.day.account?.mayCreate == true)
        await home.people.create(" Deniz ")
        await home.settle()
        guard case .consent = home.day.state else { throw InvalidEntry(message: "rıza istenmedi") }
        #expect(await home.server.sent.isEmpty)
        await home.people.consent("v1")
        await home.settle()
        #expect(home.day.view != nil && home.day.person == "Deniz")
        #expect(await home.server.sent == ["onay v1 c", "gün c"])
    }

    @Test func sensorYalnizSecilenGunlugeYazilir() async throws {
        let home = Home(Many([ece, can]), try login(can))
        await home.start()
        let export = DiaryExport(diary: home.day), source = OneReading()
        let from = SourceLogin.dexcom(DexcomCredentials(username: "a", password: "b", region: .outsideUS))
        var state = ExportState()
        let latest = try await source.readings(minutes: 5)
        // İki günlük varken sahibi olunan günlüğe bile kendiliğinden yazılmaz.
        #expect(!export.isOn(state) && export.status(state).contains("Can üzerindeyse"))
        export.choose(true, &state)
        await export.sendGlucose(latest, from: source, from, state) { $0(&state) }
        await home.open(ece)
        #expect(!export.isOn(state))
        await export.sendGlucose(latest, from: source, from, state) { $0(&state) }
        // Öteki günlükten kapatılmaz.
        export.choose(false, &state)
        let whom = try login(can).who
        #expect(state.choice == true && state.diary == whom && state.diaryId == "b")
        #expect(await home.server.sent.filter { $0.hasPrefix("ölçüm") } == ["ölçüm 1 b"])
        let read = try JSONDecoder().decode(ExportState.self, from: JSONEncoder().encode(state))
        #expect(read == state)
    }

    @Test func pompaninDozlariYalnizSecilenGunlugeYazilir() async throws {
        let home = Home(Many([ece, can]), try login(can))
        await home.start()
        let export = DiaryExport(diary: home.day), source = OneDose()
        let from = SourceLogin.dexcom(DexcomCredentials(username: "a", password: "b", region: .outsideUS))
        let now = date("2026-12-23T18:25:00+03:00")
        let latest = try await source.insulin(from: now.addingTimeInterval(-86_400), to: now)
        var state = ExportState()
        #expect(!export.isOn(state) && export.pumpHint(state)?.contains("pompa Can için") == true)
        await export.sendInsulin(latest, from: source, from, state) { $0(&state) }
        #expect(await home.server.sent.allSatisfy { !$0.hasPrefix("doz") })
        export.choose(true, &state)
        await export.sendInsulin(latest, from: source, from, state) { $0(&state) }
        #expect(await home.server.sent.contains("doz b") && export.pumpHint(state) == nil && state.insulinSentTo == now)
        await home.open(ece)
        await export.sendInsulin(latest, from: source, from, state) { $0(&state) }
        #expect(await !home.server.sent.contains("doz a"))
    }

    @Test func rehberAcikkenDavetFormuRehberdeAcilir() async throws {
        let home = Home(Many([], signedIn: false), nil)
        home.day.invitePlace = .setup
        home.day.openConnect(in: .setup)
        home.day.openInvite(link)
        #expect(home.day.connectPlace == nil && home.people.covers)
        home.day.openConnect(in: home.day.invitePlace)
        #expect(home.day.connectPlace == .setup && home.day.invitation == link)
    }

    @Test func tekGunluguOlanSahibinSensoruSorulmadanBaglanir() async throws {
        let home = Home(Many([can]), try login(can))
        await home.start()
        let export = DiaryExport(diary: home.day), source = OneReading()
        var state = ExportState()
        #expect(export.isOn(state))
        await export.sendGlucose(try await source.readings(minutes: 5), from: source, .dexcom(DexcomCredentials(username: "a", password: "b", region: .outsideUS)), state) { $0(&state) }
        #expect(state.diary == home.day.who)
    }
}

@Test func davetBaglantisiOkunur() throws {
    #expect(link.web == "https://gunluk.example.com/#davet=KOD-1234")
    #expect(InviteLink(" \(link.web)\n") == link)
    let home = InviteLink(address: "192.168.1.20:8443", server: "ABCDEFGHJKLMNP23", invite: "KOD-1")
    #expect(home.web == "https://192.168.1.20:8443/#davet=KOD-1&kod=ABCDEFGHJKLMNP23" && InviteLink(home.web) == home)
    #expect(InviteLink("bakimgunlugu://davet?sunucu=192.168.1.20%3A8443&davet=KOD-1&kod=ABCDEFGHJKLMNP23") == home)
    #expect(InviteLink("bakimgunlugu://davet?sunucu=gunluk.example.com&davet=KOD-1234") == link)
    for wrong in ["KOD-1234", "http://gunluk.example.com/#davet=A", "https://gunluk.example.com/?davet=A", "https://gunluk.example.com/#davet=",
                  "https://ad@gunluk.example.com/#davet=A", "bakimgunlugu://davet?davet=A", "https://gunluk.example.com/#davet=A&kod=YANLIS"] {
        #expect(InviteLink(wrong) == nil, "\(wrong)")
    }
}

@Test func eskiBaglantiOkunurVeGunlukleriAyrilir() throws {
    let old = try JSONDecoder().decode(DiaryLogin.self, from: Data(#"{"address":"ev:8443","code":"ABCDEFGHJKLMNP23","name":"Anne"}"#.utf8))
    #expect(old.who == "ev:8443 Anne" && old.many == nil)
    let first = try login(ece).who, second = try login(can).who
    #expect(first != second && sameAccount(first, second) && !sameAccount(old.who, old.who))
    #expect(!sameAccount(first, try login(ece, address: "baska.example.com").who))
}
