import Foundation
import Testing
@testable import BakimCore

private let offers = #"""
[{"plan":"free","name":"Ücretsiz","features":[],"diaries":1,"caregivers":2,"photos":0,"comments":0,"documentMb":50},
 {"plan":"individual","name":"Bireysel","features":[{"code":"ai","name":"Yapay zeka yorumu"},{"code":"designs","name":"Bütün tasarımlar"}],"diaries":1,"caregivers":2,"photos":30,"comments":30,"documentMb":500},
 {"plan":"family","name":"Aile","features":[{"code":"ai","name":"Yapay zeka yorumu"},{"code":"tasks","name":"Bakım görevleri"},{"code":"designs","name":"Bütün tasarımlar"}],"diaries":10,"photos":60,"comments":60,"documentMb":500}]
"""#

/// Paketli sahte sunucu.
private actor Shop {
    var here = "free", own = "free"
    var off = false, missing = false
    var left = 2
    var asked = 0
    func set(here: String? = nil, own: String? = nil) { (self.here, self.own) = (here ?? self.here, own ?? self.own) }
    func turnOff() { off = true }
    func remove() { missing = true }
    func plan() throws -> DiaryPlan {
        if missing { throw DiaryError("eski") }
        if off { return try JSONDecoder().decode(DiaryPlan.self, from: Data(#"{"enabled":false}"#.utf8)) }
        let features = here == "free" ? "[]" : here == "family" ? #"["ai","photo","tasks","designs","yeni"]"# : #"["ai","photo","designs"]"#
        let limit = here == "free" ? 0 : 30
        return try JSONDecoder().decode(DiaryPlan.self, from: Data(#"{"enabled":true,"plan":"\#(here)","name":"x","features":\#(features),"photos":{"limit":\#(limit),"left":\#(limit)},"comments":{"limit":\#(limit),"left":\#(min(limit, left))},"documentMb":50}"#.utf8))
    }
    func account() throws -> AccountPlan {
        if missing { throw DiaryError("eski") }
        if off { return try JSONDecoder().decode(AccountPlan.self, from: Data(#"{"enabled":false}"#.utf8)) }
        let trial = own == "family"
        return try JSONDecoder().decode(AccountPlan.self, from: Data(#"{"enabled":true,"plan":"\#(own)","name":"\#(trial ? "Aile" : "Ücretsiz")","trial":\#(trial),\#(trial ? #""ends":"2027-01-06T18:30:00+03:00","# : "")"trialAvailable":\#(!trial),"trialDays":14,"offers":\#(offers)}"#.utf8))
    }
    func trial() throws -> AccountPlan {
        if own == "family" { throw DiaryError("Deneme süresi bir kez kullanılabilir.") }
        (own, here) = ("family", "family")
        return try account()
    }
    func comment() -> AiAnswer {
        asked += 1
        left -= 1
        return AiAnswer(by: "ai", test: false, note: nil, summary: "Durağan.", points: [], proposals: [], retry: false, basis: nil)
    }
}

private struct ShopDiary: Diary {
    let shop: Shop
    func server() async throws -> ServerInfo { ServerInfo(many: true, consent: nil) }
    func open(_ diary: String?) -> any Diary { self }
    func account() async throws -> Account { Account(login: "baba", name: "Baba", mayCreate: true, diaries: [DiaryChoice(id: "a", person: "Ece", role: "", owner: true)]) }
    func signIn(name: String?, password: String) async throws {}
    func signOut() async throws {}
    func day(_ day: String) async throws -> DayView { throw DiaryError("yok") }
    func saveEntry(id: String, _ entry: Entry) async throws { throw DiaryError("Kaydedilmedi: Aile paketindedir.", plan: "family") }
    func deleteEntry(id: String) async throws {}
    func setSeparate(id: String, otherId: String, separate: Bool) async throws {}
    func ai() async throws -> AiView { AiView(service: "claude", on: true, mayChange: true, consent: []) }
    func askAiNow(again: Bool) async throws -> AiAnswer { await shop.comment() }
    func plan() async throws -> DiaryPlan { try await shop.plan() }
    func accountPlan() async throws -> AccountPlan { try await shop.account() }
    func startTrial() async throws -> AccountPlan { try await shop.trial() }
}

private final class Kept: DiaryStore {
    var saved: DiaryLogin?
    func load() -> DiaryLogin? { saved }
    func save(_ login: DiaryLogin) throws { saved = login }
    func delete() throws { saved = nil }
}

@MainActor struct PlanTests {
    private func day(_ shop: Shop, many: Bool = true) throws -> DayModel {
        let store = Kept()
        var login = try DiaryLogin(address: "gunluk.example.com", code: "", password: nil)
        if many { (login.name, login.many, login.diary, login.person) = ("baba", true, "a", "Ece") }
        store.saved = login
        return DayModel(store: store, sample: nil, makeDiary: { _ in ShopDiary(shop: shop) })
    }

    @Test func kapaliEskiVeTekGunlukluSunucudaHerSeyAciktir() async throws {
        let off = Shop(), old = Shop()
        await off.turnOff()
        await old.remove()
        for day in [try day(off), try day(old), try day(Shop(), many: false)] {
            await day.plans.load()
            #expect(day.plans.here == nil && day.plans.mine == nil)
            #expect(day.plans.has(.ai) && day.plans.has(.tasks) && day.plans.hasDesigns)
        }
    }

    @Test func ucretsizdeOzellikKapaliVePaketiYazar() async throws {
        let day = try day(Shop())
        #expect(day.plans.has(.tasks), "Paket okunana kadar kilit gösterilmez")
        await day.plans.load()
        #expect(!day.plans.has(.tasks) && !day.plans.hasDesigns)
        #expect(day.plans.about(.tasks) == "Bakım görevleri Aile paketindedir. Bugüne kadarki kayıtlarınız durur.")
        #expect(day.plans.about(.ai).hasPrefix("Yapay zeka yorumu Bireysel"))
    }

    /// Bakım verdiği günlük ücretsiz olsa da kişinin kendi paketi telefonunun görünümünü açar.
    @Test func tasarimiKendiPaketiDeAcar() async throws {
        let shop = Shop()
        await shop.set(own: "family")
        let day = try day(shop)
        await day.plans.load()
        #expect(day.plans.hasDesigns && !day.plans.has(.designs))
    }

    @Test func denemeBirKezBaslar() async throws {
        let day = try day(Shop())
        await day.plans.load()
        #expect(day.plans.mine?.trialAvailable == true)
        await day.plans.startTrial()
        #expect(day.plans.has(.tasks) && day.plans.message == nil && !day.plans.busy)
        #expect(day.plans.mine?.summary.hasPrefix("Aile, deneme, ") == true)
        await day.plans.startTrial()
        #expect(day.plans.message == "Deneme süresi bir kez kullanılabilir.")
    }

    @Test func yorumHakkiKendiligindenHarcanmaz() async throws {
        let shop = Shop()
        await shop.set(here: "individual")
        let day = try day(shop), model = AiModel(day: day) { try await $0.askAiNow(again: $1) }
        model.update(state: "HIGH")
        await model.load()
        #expect(await shop.asked == 0)
        #expect(model.waits && model.quota?.left == 2 && model.visible())
        model.ask(again: false)
        await model.task?.value
        #expect(await shop.asked == 1)
        #expect(!model.waits && model.answer?.written == true && model.quota?.left == 1)
    }

    /// Düşük şekerde paket önerisi gösterilmez.
    @Test func ucretsizdeYorumSorulmaz() async throws {
        let shop = Shop()
        let day = try day(shop), model = AiModel(day: day) { try await $0.askAiNow(again: $1) }
        model.update(state: "HIGH")
        await model.load()
        #expect(await shop.asked == 0)
        #expect(model.locked && !model.waits && !model.mayAskAgain && model.visible() && !model.visible(quiet: true))
    }

    @Test func paketYetmeyinceHataninYanindaOnerilir() async throws {
        let day = try day(Shop())
        let error = await #expect(throws: DiaryError.self) {
            try await day.request { try await $0.saveEntry(id: "x", Entry(type: "meal", effectiveAt: "2026-12-23T18:30:00+03:00")) }
        }
        #expect(day.plans.refused(error?.message) && !day.plans.refused("başka") && !day.plans.refused(nil))
    }

    @Test func sunucununReddiPaketiTasir() throws {
        let client = DiaryClient(baseURL: URL(string: "http://localhost")!)
        let body = Data(#"{"status":402,"detail":"Randevu özeti Bireysel paketindedir","plan":"individual"}"#.utf8)
        #expect(client.failure((402, body)) == DiaryError("Randevu özeti Bireysel paketindedir.", plan: "individual"))
        #expect(client.failure((400, body)).plan == nil)
    }

    @Test func paketinIcerigiYazar() throws {
        let all = try JSONDecoder().decode([PlanOffer].self, from: Data(offers.utf8))
        #expect(all[0].lines == ["Bir günlük", "Günlük başına en çok 2 bakım veren", "Günlük başına 50 MB belge"])
        #expect(all[2].lines == ["10 günlüğe kadar", "Sınırsız bakım veren", "Ayda 60 yapay zeka yorumu", "Fotoğraftan ayda 60 karbonhidrat tahmini", "Bakım görevleri", "Bütün tasarımlar", "Günlük başına 500 MB belge"])
    }
}
