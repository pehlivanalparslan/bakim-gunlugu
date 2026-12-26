import Foundation
import Testing
@testable import BakimCore

private let dexcom = DexcomCredentials(username: "ornek", password: "gizli", region: .us)
private func libre(_ name: String) -> LibreLogin {
    LibreLogin(email: "ornek@example.com", person: name, patientId: UUID(), server: URL(string: "https://api-eu.libreview.io")!, token: "anahtar", accountId: "ozet")
}

@Test func yeniBaglantiSifreIster() {
    var draft = SourceDraft()
    draft.account = " ornek "
    #expect(!draft.complete && !draft.usesSavedSecret)
    draft.secret = "gizli"
    #expect(draft.complete)
    #expect(draft.request == .login(.dexcom(DexcomCredentials(username: "ornek", password: "gizli", region: .outsideUS))))
    draft.choose(.libre)
    #expect(draft.account.isEmpty && draft.secret.isEmpty)
    draft.choose(.nightscout)
    draft.account = "http://ornek.example"
    #expect(draft.request == .invalidSite)
}

@Test func saklananSifreYalnizAyniHesaptaKullanilir() throws {
    var draft = SourceDraft(saved: .dexcom(dexcom), name: "Deniz")
    #expect(draft.account == "ornek" && draft.secret.isEmpty && draft.region == .us && draft.name == "Deniz")
    #expect(draft.complete && draft.request == .login(.dexcom(dexcom)))
    draft.account = "baska"
    #expect(!draft.usesSavedSecret && !draft.complete)
    draft.choose(.nightscout)
    #expect(draft.name == "Deniz" && draft.account.isEmpty)
    draft.choose(.dexcom)
    #expect(draft.account == "ornek" && draft.usesSavedSecret)

    // Reddedilen şifre kendiliğinden yeniden gönderilmez.
    #expect(!SourceDraft(saved: .dexcom(dexcom), rejected: true).complete)

    let site = try #require(NightscoutLogin(site: "ornek.example", token: "anahtar"))
    var night = SourceDraft(saved: .nightscout(site))
    #expect(night.request == .login(.nightscout(site)))
    night.account = "https://baska.example"
    #expect(night.request == .login(.nightscout(try #require(NightscoutLogin(site: "baska.example", token: "")))))
}

@Test func adYazanKisiyeAittir() {
    let ada = libre("Ada"), deniz = libre("Deniz")
    var draft = SourceDraft(saved: .libre(ada), name: "Kızım")
    #expect(draft.request == .login(.libre(ada)))
    #expect(draft.chosenName(for: .libre(ada)) == "Kızım")
    #expect(draft.chosenName(for: .libre(deniz)) == nil)
    draft.name = " Oğlum "
    #expect(draft.chosenName(for: .libre(deniz)) == "Oğlum")
    draft.name = "  "
    #expect(draft.chosenName(for: .libre(ada)) == nil)
}

@Test func yazilanAdKayitlaSaklanirVeServistenGeleninYerineGecer() throws {
    var saved = SavedSource(login: .libre(libre("Ada")))
    #expect(saved.person == "Ada")
    saved.name = "Kızım"
    #expect(try JSONDecoder().decode(SavedSource.self, from: JSONEncoder().encode(saved)).person == "Kızım")
    #expect(SavedSource(login: .dexcom(dexcom)).person == nil)
}

@Test func denemeSonucuSonOlcumuYazar() {
    let now = Date(timeIntervalSince1970: 1_766_498_400)
    let last = GlucoseReading(time: now.addingTimeInterval(-130), mgdl: 123, trend: nil)
    #expect(connectionResult([last], .dexcom, now: now) == "Bağlantı çalışıyor. Son ölçüm: 123 mg/dL, 2 dakika önce.")
    #expect(connectionResult([], .libre, now: now).hasPrefix("Giriş kabul edildi, ama son 12 saatte ölçüm yok."))
}
