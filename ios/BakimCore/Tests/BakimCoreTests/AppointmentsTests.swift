import Foundation
import Testing
@testable import BakimCore

private let doctor = #"{"id":"d","kind":"doctor","kindName":"Doktor","name":"Örnek Doktor A","specialty":"Çocuk endokrinolojisi","languages":["tr"],"minutes":30,"slots":["2026-12-28T21:30:00Z","2026-12-30T09:00:00+03:00"]}"#
/// Sunucu, randevunun içindeki uzmanın dillerini ve saatlerini yazmaz.
private let past = #"{"id":"d","kind":"doctor","kindName":"Doktor","name":"Örnek Doktor A","specialty":"Çocuk endokrinolojisi","minutes":30}"#

private func sampleView(sharing: String = "null") throws -> AppointmentsView {
    let json = #"""
    {"enabled":true,"sample":true,"now":"2026-12-28T10:00:00+03:00","mayBook":true,"needsPlan":false,"emergency":"112'yi arayın.","notice":{"version":"v1","lines":["Bilgi"]},
     "kinds":[{"code":"doctor","name":"Doktor"}],"parts":[{"code":"glucose","name":"Şeker","description":"","allowed":true},{"code":"meals","name":"Öğün","description":"","allowed":true}],
     "days":[7,14],"keeps":[{"code":"end","name":"Görüşme bitince"},{"code":"day","name":"1 gün sonra"}],"yeni":1,"appointments":[
      {"id":"a","professional":\#(doctor),"visit":"online","startsAt":"2026-12-28T10:05:00+03:00","endsAt":"2026-12-28T10:35:00+03:00","state":"joinable","bookedBy":"Ece","sharing":\#(sharing)},
      {"id":"b","professional":\#(past),"visit":"inPerson","startsAt":"2026-12-27T10:05:00+03:00","endsAt":"2026-12-27T10:35:00+03:00","state":"cancelled","bookedBy":"Ece"}]}
    """#
    return try #require(JSONDecoder().decode(AppointmentsReply.self, from: Data(json.utf8)).view)
}

@Test func kapaliSunucudaRandevuBolumuYoktur() throws {
    #expect(try JSONDecoder().decode(AppointmentsReply.self, from: Data(#"{"enabled":false}"#.utf8)).view == nil)
}

@Test func randevularAyrilirBosSaatlerTurkiyeGunuyleBolunur() throws {
    let view = try sampleView()
    #expect(view.ahead.map(\.id) == ["a"] && view.past.map(\.id) == ["b"])
    #expect(view.ahead[0].cancellable(now: view.now) && !view.ahead[0].cancellable(now: view.ahead[0].startsAt))
    let person = view.ahead[0].professional
    // 21:30 UTC Türkiye'de ertesi gündür.
    #expect(person.slotDays == ["2026-12-29", "2026-12-30"] && person.slots(on: "2026-12-29") == ["2026-12-28T21:30:00Z"])
}

@Test func paylasimSecimiDegisinceRizaDuser() throws {
    let nothing = try sampleView().nothingShared
    #expect(nothing.parts.isEmpty && nothing.days == 7 && nothing.keep == "end" && !nothing.consent)
    try nothing.check()
    var agreed = nothing.toggled("glucose")
    agreed.consent = true
    try agreed.check()
    for changed in [agreed.toggled("meals"), agreed.within(days: 14), agreed.until("day")] {
        #expect(!changed.consent)
        #expect(throws: InvalidEntry.self) { try changed.check() }
    }
}

@Test func onaysizRandevuGonderilmez() throws {
    let view = try sampleView()
    var draft = BookingDraft(view.ahead[0].professional, "2026-12-30T09:00:00+03:00", view)
    draft.reason = "  "
    #expect { try draft.booking(view) } throws: { ($0 as? InvalidEntry)?.message.contains("112") == true }
    draft.notEmergency = true
    #expect(throws: InvalidEntry.self) { try draft.booking(view) }
    draft.informed = true
    let booking = try draft.booking(view)
    #expect(booking == Booking(professional: "d", visit: "online", startsAt: "2026-12-30T09:00:00+03:00", reason: nil, informed: true, notEmergency: true, version: "v1", sharing: nil))
    draft.sharing = draft.sharing.toggled("glucose")
    #expect(throws: InvalidEntry.self) { try draft.booking(view) }
}

@Test func gorusmeIzniYalnizKendiSunucusununSayfasinaVerilir() {
    func page(_ address: String) -> CallPage {
        CallPage(address: URL(string: address)!, call: VideoCall(sample: false, url: "wss://g.example", ticket: "gizli-bilet", endsAt: "2026-12-28T10:35:00+03:00"), code: nil)
    }
    let home = page("https://192.168.1.20:8443/gorusme.html")
    #expect(home.owns(URL(string: "https://192.168.1.20:8443/")))
    for other in ["http://192.168.1.20:8443/", "https://192.168.1.20/", "https://192.168.1.20:8443@kotu.example/", "https://kotu.example:8443/", "about:blank", "tel:112"] {
        #expect(!home.owns(URL(string: other)), "\(other)")
    }
    #expect(!home.owns(nil) && !home.knows(certificate: Data([1])))
    #expect(page("https://gunluk.example/gorusme.html").owns(scheme: "https", host: "gunluk.example", port: 0))
    #expect(!home.address.absoluteString.contains("gizli-bilet"))
    let start = home.start(who: #"Örnek "Doktor""#)
    #expect(start.contains(#""ticket":"gizli-bilet""#) && start.contains(#"Örnek \"Doktor\""#) && start.contains("wss://g.example"))
}

// MARK: Model

private actor AppointmentServer {
    var calls: [String] = []
    var failing = false
    func set(failing: Bool) { self.failing = failing }
    func call(_ name: String) throws {
        calls.append(name)
        if failing { throw DiaryError("Doğrulanamadı.") }
    }
}

private struct AppointmentFake: Diary {
    let server: AppointmentServer
    func signIn(name: String?, password: String) async throws {}
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { throw DiaryError("yok") }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func appointments() async throws -> AppointmentsView? { try sampleView() }
    func professionals(visit: String) async throws -> [Professional] { [try sampleView().ahead[0].professional] }
    func previewSharing(_ sharing: SharingInput) async throws -> SharedRecords { SharedRecords(sections: []) }
    func book(id: String, _ booking: Booking) async throws { try await server.call("al \(id)") }
    func share(id: String, _ sharing: SharingInput) async throws { try await server.call("paylaş \(id) \(sharing.parts)") }
    func stopSharing(id: String) async throws { try await server.call("durdur \(id)") }
    func cancelAppointment(id: String) async throws { try await server.call("iptal \(id)") }
    func joinCall(id: String) async throws -> CallPage {
        CallPage(address: URL(string: "https://ev/gorusme.html")!, call: VideoCall(sample: true, url: nil, ticket: nil, endsAt: ""), code: nil)
    }
}

private struct NoLogin: DiaryStore {
    func load() -> DiaryLogin? { nil }
    func save(_ login: DiaryLogin) throws {}
    func delete() throws {}
}

@MainActor
private func appointmentsModel(_ server: AppointmentServer) async -> AppointmentsModel {
    let model = AppointmentsModel(day: DayModel(store: NoLogin(), sample: AppointmentFake(server: server)))
    await model.load()
    return model
}

@MainActor @Test func yanitiKaybolanRandevuAyniKimlikleYinelenir() async throws {
    let server = AppointmentServer()
    let model = await appointmentsModel(server)
    await model.startBooking()
    guard case .people(let people?, nil) = model.page else { Issue.record("uzmanlar gelmedi"); return }
    model.choose(people[0])
    model.choose(slot: "2026-12-30T09:00:00+03:00")
    await model.book()
    #expect(await server.calls.isEmpty && model.message != nil)

    guard case .booking(var draft, _) = model.page else { Issue.record("form açılmadı"); return }
    draft.sharing = draft.sharing.toggled("glucose")
    draft.sharing.consent = true
    (draft.notEmergency, draft.informed) = (true, true)
    model.change(draft)
    await model.preview()
    #expect(model.page == .booking(draft, records: SharedRecords(sections: [])))

    await server.set(failing: true)
    await model.book()
    #expect(model.message == "Doğrulanamadı." && model.page != nil)
    await server.set(failing: false)
    await model.book()
    #expect(await server.calls == ["al \(draft.id)", "al \(draft.id)"])
    #expect(model.page == nil && model.notice?.contains("Örnek Doktor A") == true)
}

@MainActor @Test func secimDegisinceEskiOnizlemeKalkar() async throws {
    let model = await appointmentsModel(AppointmentServer())
    model.open(try #require(model.view?.ahead.first))
    model.startSharing()
    guard case .details(_, let sharing?, _) = model.page else { Issue.record("paylaşım açılmadı"); return }
    model.change(sharing.toggled("glucose"))
    await model.preview()
    guard case .details(_, var chosen?, .some) = model.page else { Issue.record("önizleme gelmedi"); return }
    // Yalnız rıza değişti, gösterilen kayıtlar hâlâ doğrudur.
    chosen.consent = true
    model.change(chosen)
    #expect(model.page == .details("a", changing: chosen, records: SharedRecords(sections: [])))
    model.change(chosen.toggled("meals"))
    #expect(model.page == .details("a", changing: chosen.toggled("meals"), records: nil))
}

@MainActor @Test func paylasimIptalVeGorusme() async throws {
    let server = AppointmentServer()
    let model = await appointmentsModel(server)
    let appointment = try #require(model.view?.ahead.first)
    model.open(appointment)
    model.startSharing()
    await model.saveSharing()
    #expect(await server.calls.isEmpty && model.message != nil)
    await server.set(failing: true)
    await model.stopSharing()
    #expect(model.message == "Doğrulanamadı." && model.notice == nil)
    await server.set(failing: false)
    await model.stopSharing()
    #expect(model.notice == "Paylaşım durdu.")
    await model.join()
    guard case .call(_, "Örnek Doktor A") = model.page else { Issue.record("görüşme açılmadı"); return }
    model.left("Görüşme bitti.")
    #expect(model.page == nil && model.notice == "Görüşme bitti.")
    model.open(appointment)
    await model.cancel()
    #expect(await server.calls == ["durdur a", "durdur a", "iptal a"])
}
