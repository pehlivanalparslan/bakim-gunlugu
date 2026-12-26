import BakimCore
import Foundation
import Observation
import WatchConnectivity
import WidgetKit

/// Girişi telefondan alır, ölçümü kaynağın sunucusundan kendisi okur. Saatte giriş yapılmaz ve komut gönderilmez.
@MainActor @Observable
final class WatchModel: NSObject {
    static let shared = WatchModel()

    private(set) var saved = CredentialStore.load()

    func start() {
        WCSession.default.delegate = self
        WCSession.default.activate()
    }

    func glance(now: Date) -> Glance {
        guard let last = saved?.last else { return .noData }
        return last.isStale(now: now) ? .stale(last) : .current(last)
    }

    /// Uygulama açıkken her yeni ölçümde yeniden okur; ekran kapanınca biter.
    func follow() async {
        while !Task.isCancelled {
            let before = saved
            _ = await GlancePlan.make(saved: before, update: { @Sendable in CredentialStore.update($0, $1) })
            reload(changedFrom: before)
            try? await Task.sleep(for: .seconds(max(15, nextPoll(lastReading: saved?.last?.time, now: .now, failures: 0))))
        }
    }

    /// Bekleyen aktarım bitene kadar uygulama arka planda açık kalır.
    func receivePending() async {
        for _ in 0..<20 where WCSession.default.activationState != .activated || WCSession.default.hasContentPending {
            try? await Task.sleep(for: .milliseconds(250))
        }
        // Son aktarımın işlenmesi için.
        try? await Task.sleep(for: .milliseconds(250))
    }

    private func use(_ data: Data) {
        guard let setup = try? JSONDecoder().decode(WatchSetup.self, from: data) else { return }
        if setup.language != Language.code, (try? AppLanguage.save(setup.language)) != nil {
            Language.use(setup.language)
            WidgetCenter.shared.reloadAllTimelines()
        }
        let before = CredentialStore.load()
        if let next = setup.merged(with: before) {
            if next != before { try? CredentialStore.save(next) }
        } else {
            try? CredentialStore.delete()
        }
        reload(changedFrom: before)
    }

    private func reload(changedFrom before: SavedSource?) {
        saved = CredentialStore.load()
        if saved != before { WidgetCenter.shared.reloadAllTimelines() }
    }
}

extension WatchModel: WCSessionDelegate {
    nonisolated func session(_ session: WCSession, activationDidCompleteWith state: WCSessionActivationState, error: (any Error)?) {
        receive(session.receivedApplicationContext)
    }

    nonisolated func session(_ session: WCSession, didReceiveApplicationContext context: [String: Any]) { receive(context) }
    nonisolated func session(_ session: WCSession, didReceiveUserInfo userInfo: [String: Any]) { receive(userInfo) }

    private nonisolated func receive(_ content: [String: Any]) {
        guard let data = content["kurulum"] as? Data else { return }
        Task { @MainActor in use(data) }
    }
}
