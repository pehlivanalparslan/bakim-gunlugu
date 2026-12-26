import Foundation
import Testing
@testable import BakimCore

private let at = date("2026-12-26T04:00:00+03:00")

private func view(_ kind: String, mine: Bool = false) throws -> AttentionView {
    try JSONDecoder().decode(AttentionView.self, from: Data("""
    {"now":"2026-12-26T04:01:00+03:00","signal":{"id":"a","kind":"\(kind)","person":"Teyze","mine":\(mine),"at":"2026-12-26T04:00:00+03:00","until":"2026-12-26T04:30:00+03:00"}}
    """.utf8))
}

@Test func yalnizBaskasininYeniVeGecerliHaberiBildirilir() throws {
    let handling = try view("handling")
    #expect(handling.news(seen: nil, now: at)?.title == "Teyze ilgileniyor")
    #expect(handling.news(seen: "a", now: at) == nil)
    #expect(handling.news(seen: nil, now: at.addingTimeInterval(30 * 60)) == nil)
    #expect(try view("handling", mine: true).news(seen: nil, now: at) == nil)
    #expect(try view("help").signal?.title == "Teyze bakmanızı istiyor")
    #expect(try view("help", mine: true).signal?.title == "Yardım istediniz")
    #expect(try JSONDecoder().decode(AttentionView.self, from: Data(#"{"now":"2026-12-26T04:01:00+03:00"}"#.utf8)).news(seen: nil, now: at) == nil)
}

private actor Door {
    let password: String
    var signedIn = false
    var tries = 0
    var told: [AttentionKind] = []
    init(_ password: String) { self.password = password }

    func signIn(_ given: String) throws {
        tries += 1
        if given != password { throw DiaryError("Şifre yanlış.", .wrongPassword) }
        signedIn = true
    }
    func close() { signedIn = false }
    func tell(_ kind: AttentionKind) throws {
        guard signedIn else { throw DiaryError("Oturum kapandı.", .signedOut) }
        told.append(kind)
    }
}

private struct DoorDiary: Diary {
    let door: Door
    func signIn(name: String?, password: String) async throws { try await door.signIn(password) }
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { throw DiaryError("Beklenmeyen çağrı") }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func tell(_ kind: AttentionKind) async throws { try await door.tell(kind) }
}

@MainActor @Test func haberArkaPlandaKayitliSifreyleVerilir() async throws {
    let door = Door("dogru")
    let session = DiarySession { _ in DoorDiary(door: door) }
    let login = try DiaryLogin(address: "192.168.1.20", code: "ABCDEFGHJKLMNP23", password: "dogru")
    try await session.ask(login) { try await $0.tell(.handling) }
    try await session.ask(login) { try await $0.tell(.help) }
    #expect(await door.told == [.handling, .help])
    #expect(await door.tries == 1)
    await door.close()
    try await session.ask(login) { try await $0.tell(.handling) }
    #expect(await door.tries == 2)
}

@MainActor @Test func yanlisSifreBirKezDenenir() async throws {
    let door = Door("dogru")
    let session = DiarySession { _ in DoorDiary(door: door) }
    let login = try DiaryLogin(address: "192.168.1.20", code: "ABCDEFGHJKLMNP23", password: "yanlis")
    for _ in 0..<3 { await #expect(throws: DiaryError.self) { try await session.ask(login) { try await $0.tell(.handling) } } }
    #expect(await door.tries == 1)
}

@Test func haberinSaatiKesirliSaniyeyleDeOkunur() throws {
    let view = try JSONDecoder().decode(AttentionView.self, from: Data("""
    {"now":"2026-12-26T04:01:00.25+03:00","signal":{"id":"a","kind":"help","person":"Teyze","mine":false,"at":"2026-12-26T04:00:00.123+03:00","until":"2026-12-26T04:30:00.123456789+03:00"}}
    """.utf8))
    #expect(view.news(seen: nil, now: at)?.id == "a")
    #expect(view.signal?.detail.contains(formatClock(at)) == true)
    #expect(date("2026-12-26T01:00:00.5Z") == at)
}

/// Gerçek sunucu gibi her girişte eski oturumu geçersiz kılar.
private actor Changing {
    private var valid = 0
    private(set) var tries = 0
    var token: Int { tries }

    func signIn() async throws {
        try await Task.sleep(for: .milliseconds(20))
        tries += 1
        valid = tries
    }
    func check(_ token: Int) throws { if token == 0 || token != valid { throw DiaryError("Oturum kapandı.", .signedOut) } }
}

private struct ChangingDiary: Diary {
    let server: Changing
    func signIn(name: String?, password: String) async throws { try await server.signIn() }
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { throw DiaryError("Beklenmeyen çağrı") }
    func saveEntry(id: String, _ entry: Entry) async throws {}
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func tell(_ kind: AttentionKind) async throws {
        let token = await server.token
        try await Task.sleep(for: .milliseconds(kind == .help ? 15 : 1))
        try await server.check(token)
    }
}

@MainActor @Test func ayniAndakiIsteklerBirKezGirisYapar() async throws {
    let server = Changing(), entrance = SharedSignIn()
    try await withThrowingTaskGroup(of: Void.self) { group in
        for step in 0..<6 {
            group.addTask { try await entrance.ask(ChangingDiary(server: server), name: nil, password: "x") { try await $0.tell(step.isMultiple(of: 2) ? .help : .handling) } }
        }
        try await group.waitForAll()
    }
    #expect(await server.tries == 1)
}
