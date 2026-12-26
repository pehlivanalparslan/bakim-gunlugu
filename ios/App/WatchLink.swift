import BakimCore
import Foundation
import Observation
import WatchConnectivity

/// Apple Watch uygulamasına kaynağın girişini, son ölçümü ve dili verir. Aktarımı iOS eşlenmiş iki cihaz arasında şifreler.
/// Saat uygulaması project-watch.yml ile derlendiyse kurulur; yoksa bu ayar görünmez.
@MainActor @Observable
final class WatchLink: NSObject {
    static let shared = WatchLink()
    static let key = "kurulum"

    private(set) var installed = false
    private(set) var on = UserDefaults.standard.bool(forKey: "watch")
    @ObservationIgnored private var sent: WatchSetup?
    @ObservationIgnored private var woken: GlucoseReading?

    func start() {
        guard WCSession.isSupported() else { return }
        WCSession.default.delegate = self
        WCSession.default.activate()
    }

    func turn(_ next: Bool) {
        on = next
        UserDefaults.standard.set(next, forKey: "watch")
        woken = nil
        sync()
    }

    /// Giriş, ad, dil veya ölçüm değişince çağrılır. Kapalıysa saatteki girişi sildirir.
    func sync() {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        installed = session.activationState == .activated && session.isPaired && session.isWatchAppInstalled
        guard installed else { return }
        let setup = WatchSetup(on ? CredentialStore.load() : nil, language: Language.code)
        guard setup != sent, let data = try? JSONEncoder().encode(setup) else { return }
        // Yalnız son kurulum tutulur; saat uygulaması çalışınca alır.
        guard (try? session.updateApplicationContext([Self.key: data])) != nil else { return }
        sent = setup
        // Saat yüzündeki değer için uygulamayı arka planda uyandırır.
        guard let last = setup.source?.last, session.isComplicationEnabled, session.remainingComplicationUserInfoTransfers > 0,
              WatchSetup.worthWaking(last, after: woken) else { return }
        session.transferCurrentComplicationUserInfo([Self.key: data])
        woken = last
    }

    /// Saat uygulaması silinip yeniden kurulduysa son kurulum yeniden gönderilir.
    private func changed() {
        sent = nil
        sync()
    }
}

extension WatchLink: WCSessionDelegate {
    nonisolated func session(_ session: WCSession, activationDidCompleteWith state: WCSessionActivationState, error: (any Error)?) {
        Task { @MainActor in changed() }
    }

    nonisolated func sessionWatchStateDidChange(_ session: WCSession) { Task { @MainActor in changed() } }
    nonisolated func sessionDidBecomeInactive(_ session: WCSession) {}
    /// Başka bir saate geçildi.
    nonisolated func sessionDidDeactivate(_ session: WCSession) { WCSession.default.activate() }
}
