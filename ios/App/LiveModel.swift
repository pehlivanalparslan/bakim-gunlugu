import BakimCore
import Foundation
import Observation
import UIKit
import WidgetKit

@MainActor @Observable
final class LiveModel: SourceConnection, InsulinFeed {
    /// Ekran, arka plan okuması ve kestirme aynı modeli kullanır; iOS uygulamayı ekransız da açabilir.
    static let shared = LiveModel()

    private(set) var login: SourceLogin?
    /// Kişinin bağlantı ekranında yazdığı ad.
    private(set) var name: String?
    /// Değerin yanında yazan ad; yazılmadıysa kaynağın verdiği ad.
    var person: String? { name ?? login?.person }
    private(set) var readings: [GlucoseReading] = []
    /// Son ölçümün bu uygulamaya ulaştığı an; uygulama yeniden açılınca bilinmez.
    private(set) var arrivedAt: Date?
    private(set) var error: SourceError?
    private(set) var loaded = false
    /// Son okunan insülin kayıtları; telefona yazılmaz.
    private(set) var insulin: InsulinLog?
    private(set) var insulinReadAt: Date?
    /// Şeker okunurken insülin okunamayabilir; ayrı gösterilir.
    private(set) var insulinError: SourceError?
    /// Loop'un kaynağa yazdığı son durum; telefona yazılmaz.
    private(set) var loop: LoopStatus?
    private(set) var loopError: SourceError?
    private var loopReadAt: Date?
    /// Her bağlanma ve kesmede artar; aynı bilgilerle yeniden girişte de sorgulama baştan başlar.
    private(set) var connection = 0
    private(set) var client: (any GlucoseSource)?
    /// Kişisel günlüğe kaydetme seçimi ve aktarımın nerede kaldığı.
    private(set) var export = ExportState()
    private var failures = 0
    private var lastWake: Date?

    private init() {
        if let saved = CredentialStore.load() {
            use(saved.login, Self.makeClient(saved.login))
            name = saved.name
            error = saved.rejected
            export = saved.export ?? ExportState()
        }
    }

    var forPump: Bool { false }
    var signedIn: Bool { client != nil }
    var readsInsulin: Bool { client is any InsulinSource }
    var readsLoop: Bool { client is any LoopStatusSource }

    static func makeClient(_ login: SourceLogin) -> any GlucoseSource {
        if case .health(let health) = login { return health.makeSource(AppleHealthRecords()) }
        #if DEBUG
        // Arayüz testleri sahte sunucuya bağlanır; yayın derlemesinde bu yol yoktur.
        let environment = ProcessInfo.processInfo.environment
        return login.makeSource(dexcomURL: environment["DEXCOM_URL"].flatMap(URL.init(string:)),
                                nightscoutURL: environment["NIGHTSCOUT_URL"].flatMap(URL.init(string:)))
        #else
        return login.makeSource()
        #endif
    }

    /// Hesabın takip ettiği kişiler. Hiçbir şey saklanmaz; seçilen kişiyle `signIn` çağrılır.
    static func findPeople(_ vendor: Vendor, email: String, password: String, us: Bool) async throws -> [SourceLogin] {
        #if DEBUG
        if vendor == .libre, let url = ProcessInfo.processInfo.environment["LIBRE_URL"].flatMap(URL.init(string:)) {
            return try await LibreLogin.signIn(email: email, password: password, server: url).map(SourceLogin.libre)
        }
        #endif
        return try await AccountLogin.findPeople(vendor, email: email, password: password, us: us)
    }

    private func use(_ newLogin: SourceLogin, _ newClient: any GlucoseSource) {
        client = newClient
        connection += 1
        login = newLogin
        readings = []
        arrivedAt = nil
        error = nil
        loaded = false
        failures = 0
        clearPump()
    }

    private func clearPump() {
        insulin = nil
        insulinReadAt = nil
        insulinError = nil
        loop = nil
        loopReadAt = nil
        loopError = nil
    }

    /// Girişi kaynakta dener; hiçbir şey saklanmaz ve şu anki bağlantı değişmez.
    func check(_ login: SourceLogin) async throws -> String {
        connectionResult(try await Self.makeClient(login).readings(minutes: 1440), login.vendor, now: .now)
    }

    /// Yalnız adı değiştirir; kaynağa sorulmaz.
    func rename(_ name: String?) async throws {
        guard let login, CredentialStore.update(login, { $0.name = name }) else { throw CredentialStore.Missing() }
        self.name = name
        WatchLink.shared.sync()
        await present()
    }

    /// Giriş önce kaynakta denenir; yalnız kabul edilirse saklanır.
    func signIn(_ login: SourceLogin, name: String?) async throws {
        let candidate = Self.makeClient(login)
        let first = try await candidate.readings(minutes: 1440)
        // Aynı hesaba yeniden girişte seçim korunur; başka kişinin verisi günlüğe kendiliğinden karışmaz.
        let same = self.login.map { ($0.vendor, $0.account, $0.person) == (login.vendor, login.account, login.person) } ?? false
        let kept = same ? export : ExportState(choice: self.login == nil ? nil : false)
        var saved = SavedSource(login: login, export: kept)
        saved.name = name
        saved.keep(first)
        try CredentialStore.save(saved)
        if !same { forgetPerson() }
        use(login, candidate)
        self.name = name
        export = kept
        readings = first
        loaded = true
        WidgetCenter.shared.reloadAllTimelines()
        await spread(first)
    }

    func signOut() throws {
        try CredentialStore.delete()
        forgetPerson()
        client = nil
        connection += 1
        login = nil
        name = nil
        export = ExportState()
        readings = []
        error = nil
        clearPump()
        WidgetCenter.shared.reloadAllTimelines()
        WatchLink.shared.sync()
        Task { await present() }
    }

    /// Eski kişinin değeri ve seçimleri yeni kaynağa taşınmaz.
    private func forgetPerson() {
        GlucoseAlerts.shared.clear()
        IconBadge.shared.clear()
        HealthGlucose.shared.turnOff()
    }

    /// Yeni ölçümü uygulama dışındaki yerlere dağıtır. Arka planda süre kısadır; uyarı önce gelir.
    private func spread(_ latest: [GlucoseReading]) async {
        await GlucoseAlerts.shared.check(latest)
        await present()
        WatchLink.shared.sync()
        await IconBadge.shared.show(latest.last)
        // Sağlık'tan okunan ölçüm oraya ikinci kez yazılmaz.
        if login?.vendor != .health { await HealthGlucose.shared.write(latest) }
    }

    /// Yalnız `login` hâlâ bağlıysa değiştirir. Saklanamazsa seçim değişmez.
    func updateExport(_ login: SourceLogin, _ change: (inout ExportState) -> Void) {
        guard login == self.login else { return }
        var changed = export
        change(&changed)
        if CredentialStore.update(login, { $0.export = changed }) { export = changed }
    }

    /// Elle yenileme: insülin ve Loop durumu da beklemeden yeniden okunur.
    func refresh() async {
        await refreshReadings()
        await refreshInsulin()
        await refreshLoop()
    }

    private func refreshReadings() async {
        guard let client, let login else { return }
        do {
            let latest = try await client.readings(minutes: 1440)
            // Bu sırada çıkış yapıldıysa veya hesap değiştiyse eski hesabın verisi gösterilmez.
            guard client === self.client, !Task.isCancelled else { return }
            if latest.last != nil, latest.last != readings.last {
                CredentialStore.update(login) { $0.keep(latest) }
                WidgetCenter.shared.reloadAllTimelines()
            }
            // Elle yenileme başarılı olduysa giriş yeniden geçerlidir.
            if error?.needsSignIn == true { CredentialStore.update(login) { $0.rejected = nil } }
            if latest.last != nil, latest.last != readings.last { arrivedAt = .now }
            readings = latest
            error = nil
            loaded = true
            failures = 0
            await spread(latest)
        } catch let failure as SourceError {
            guard client === self.client, !Task.isCancelled else { return }
            error = failure
            if failure.needsSignIn { CredentialStore.update(login) { $0.rejected = failure } }
            failures += 1
        } catch {}
    }

    private func refreshInsulin() async {
        guard let client, let source = client as? any InsulinSource, error?.needsSignIn != true else { return }
        do {
            let now = Date.now
            let latest = try await source.insulin(from: now.addingTimeInterval(-86_400), to: now)
            guard client === self.client, !Task.isCancelled else { return }
            insulin = latest
            insulinReadAt = .now
            insulinError = nil
        } catch let failure as SourceError {
            guard client === self.client, !Task.isCancelled else { return }
            insulinError = failure
        } catch {}
    }

    private func refreshLoop() async {
        guard let client, let source = client as? any LoopStatusSource, error?.needsSignIn != true else { return }
        do {
            let latest = try await source.loopStatus(now: .now)
            guard client === self.client, !Task.isCancelled else { return }
            loop = latest
            loopReadAt = .now
            loopError = nil
            await present()
        } catch let failure as SourceError {
            guard client === self.client, !Task.isCancelled else { return }
            loopError = failure
        } catch {}
    }

    private var loopDue: Bool {
        loopError?.needsSignIn != true && (loopReadAt.map { Date.now.timeIntervalSince($0) > 4 * 60 } ?? true)
    }

    /// Kilit ekranı ve Dynamic Island'ı ekrandaki değerle eşitler. Çıkış yapıldıysa kaldırır.
    func present(canStart: Bool = false, restart: Bool = false) async {
        var state = LiveState(readings)
        state?.add(loop, now: .now)
        // Uygulama arka planda yeni açıldıysa henüz ölçüm okunmamıştır; görünen değere dokunulmaz.
        guard state != nil || !signedIn else { return }
        await LiveActivity.shared.show(state, person: person,
                                       canStart: canStart || UIApplication.shared.applicationState == .active,
                                       channel: RemoteUpdate.shared.channel, restart: restart)
    }

    /// Kestirmeyle çağrılır; uygulama açılmadan canlı gösterimi yeniden başlatır.
    func showLive() async {
        await refreshReadings()
        await present(canStart: true)
    }

    /// Siri'nin yanıtı; kaynak o an sorulur. Okunamazsa bilinen son ölçüm yaşıyla söylenir.
    func spokenAnswer() async -> String {
        guard signedIn else { return tr("Sensör bağlı değil. Önce Bakım Günlüğü'nü açıp kaynağa bağlanın.") }
        if error?.needsSignIn != true { await refreshReadings() }
        guard let last = readings.last ?? CredentialStore.load()?.last else { return tr("Şeker ölçümü okunamadı.") }
        return liveAnswer(last, now: .now)
    }

    /// Arka planda uyanınca yeni ölçüm gelene kadar birkaç kez sorar. Giriş reddedildiyse sormaz.
    func wake() async {
        let before = readings.last?.time ?? CredentialStore.load()?.last?.time
        guard signedIn, wakeDue(lastReading: before, lastTry: lastWake, now: .now) else { return }
        lastWake = .now
        async let news: Void = Attentions.shared.check()
        await waitForReading(after: before)
        if loopDue { await refreshLoop() }
        await news
    }

    private func waitForReading(after before: Date?) async {
        for wait in wakeWaits {
            guard (try? await Task.sleep(for: .seconds(wait))) != nil, error?.needsSignIn != true else { return }
            await refreshReadings()
            if let time = readings.last?.time, time > before ?? .distantPast { return }
        }
    }

    /// İnsülin 5 dakikada bir okunur. İzin verilmediyse kendiliğinden yeniden denenmez.
    private var insulinDue: Bool {
        insulinError?.needsSignIn != true && (insulinReadAt.map { Date.now.timeIntervalSince($0) > 4 * 60 } ?? true)
    }

    /// Ekran açıkken ve StayAwake ile arka planda çalışır. `then` her okumadan sonra çağrılır.
    func poll(then: () async -> Void = {}) async {
        while !Task.isCancelled, signedIn, error?.needsSignIn != true {
            await refreshReadings()
            await then()
            if insulinDue { await refreshInsulin() }
            if loopDue { await refreshLoop() }
            let wait = nextPoll(lastReading: readings.last?.time, now: .now, failures: failures)
            try? await Task.sleep(for: .seconds(wait))
        }
    }
}
