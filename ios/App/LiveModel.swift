import BakimCore
import Foundation
import Observation
import WidgetKit

@MainActor @Observable
final class LiveModel {
    private(set) var login: SourceLogin?
    private(set) var readings: [GlucoseReading] = []
    private(set) var error: SourceError?
    private(set) var loaded = false
    /// Son okunan insülin kayıtları; telefona yazılmaz.
    private(set) var insulin: InsulinLog?
    private(set) var insulinReadAt: Date?
    /// Şeker okunurken insülin okunamayabilir; ayrı gösterilir.
    private(set) var insulinError: SourceError?
    /// Her bağlanma ve kesmede artar; aynı bilgilerle yeniden girişte de sorgulama baştan başlar.
    private(set) var connection = 0
    private var client: (any GlucoseSource)?
    private var failures = 0

    init() {
        if let saved = CredentialStore.load() {
            use(saved.login, Self.makeClient(saved.login))
            error = saved.rejected
        }
    }

    var signedIn: Bool { client != nil }
    var readsInsulin: Bool { client is any InsulinSource }

    private static func makeClient(_ login: SourceLogin) -> any GlucoseSource {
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
    static func librePeople(email: String, password: String) async throws -> [LibreLogin] {
        #if DEBUG
        if let url = ProcessInfo.processInfo.environment["LIBRE_URL"].flatMap(URL.init(string:)) {
            return try await LibreLogin.signIn(email: email, password: password, server: url)
        }
        #endif
        return try await LibreLogin.signIn(email: email, password: password)
    }

    private func use(_ newLogin: SourceLogin, _ newClient: any GlucoseSource) {
        client = newClient
        connection += 1
        login = newLogin
        readings = []
        error = nil
        loaded = false
        failures = 0
        clearInsulin()
    }

    private func clearInsulin() {
        insulin = nil
        insulinReadAt = nil
        insulinError = nil
    }

    /// Giriş önce kaynakta denenir; yalnız kabul edilirse saklanır.
    func signIn(_ login: SourceLogin) async throws {
        let candidate = Self.makeClient(login)
        let first = try await candidate.readings(minutes: 1440)
        try CredentialStore.save(SavedSource(login: login, last: first.last))
        use(login, candidate)
        readings = first
        loaded = true
        WidgetCenter.shared.reloadAllTimelines()
    }

    func signOut() throws {
        try CredentialStore.delete()
        client = nil
        connection += 1
        login = nil
        readings = []
        error = nil
        clearInsulin()
        WidgetCenter.shared.reloadAllTimelines()
    }

    /// Elle yenileme: insülin de beklemeden yeniden okunur.
    func refresh() async {
        await refreshReadings()
        await refreshInsulin()
    }

    private func refreshReadings() async {
        guard let client, let login else { return }
        do {
            let latest = try await client.readings(minutes: 1440)
            // Bu sırada çıkış yapıldıysa veya hesap değiştiyse eski hesabın verisi gösterilmez.
            guard client === self.client, !Task.isCancelled else { return }
            if let last = latest.last, last != readings.last {
                CredentialStore.update(login) { $0.last = last }
                WidgetCenter.shared.reloadAllTimelines()
            }
            // Elle yenileme başarılı olduysa giriş yeniden geçerlidir.
            if error?.needsSignIn == true { CredentialStore.update(login) { $0.rejected = nil } }
            readings = latest
            error = nil
            loaded = true
            failures = 0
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
            let latest = try await source.insulin(minutes: 1440)
            guard client === self.client, !Task.isCancelled else { return }
            insulin = latest
            insulinReadAt = .now
            insulinError = nil
        } catch let failure as SourceError {
            guard client === self.client, !Task.isCancelled else { return }
            insulinError = failure
        } catch {}
    }

    /// İnsülin 5 dakikada bir okunur. İzin verilmediyse kendiliğinden yeniden denenmez.
    private var insulinDue: Bool {
        insulinError?.needsSignIn != true && (insulinReadAt.map { Date.now.timeIntervalSince($0) > 4 * 60 } ?? true)
    }

    /// Ekran açıkken çalışır; görünüm kapanınca iptal edilir.
    func poll() async {
        while !Task.isCancelled, signedIn, error?.needsSignIn != true {
            await refreshReadings()
            if insulinDue { await refreshInsulin() }
            let wait = nextPoll(lastReading: readings.last?.time, now: .now, failures: failures)
            try? await Task.sleep(for: .seconds(wait))
        }
    }
}
