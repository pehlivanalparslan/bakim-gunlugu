import BakimCore
import Foundation
import Observation
import UIKit

/// Şeker uyarısı ve haberlerin sunucudan, Apple'ın bildirim hizmetiyle gelmesi. Telefonun uyanmasını beklemez; ücretli Apple üyeliği ister.
/// Üyelik alınana kadar kapalıdır: project.yml içindeki BakimRemoteAlerts ve aps-environment satırları açılınca görünür.
@MainActor @Observable
final class RemoteAlerts {
    static let shared = RemoteAlerts()
    static let available = Bundle.main.object(forInfoDictionaryKey: "BakimRemoteAlerts") as? Bool == true

    private(set) var on = RemoteAlerts.available && UserDefaults.standard.bool(forKey: "remote-alerts")
    private(set) var problem: String?
    @ObservationIgnored private var token: String?
    @ObservationIgnored private var sent: PhoneAlertsRequest?
    @ObservationIgnored private var work: Task<Void, Never>?

    func start() { if on { UIApplication.shared.registerForRemoteNotifications() } }

    func turn(_ next: Bool) {
        on = next
        UserDefaults.standard.set(next, forKey: "remote-alerts")
        problem = nil
        // Anahtar gelince sunucuya yollanır.
        if next { start() }
        sync()
    }

    func received(_ data: Data) {
        token = data.map { String(format: "%02x", $0) }.joined()
        sync()
    }

    func failed() { if on { problem = tr("iPhone bildirim anahtarı vermedi. Uygulamanın Apple bildirim izniyle imzalanmış olması gerekir.") } }

    /// Uyarı ayarı, profil veya haber seçimi değişince çağrılır. İstekler sırayla gider; son ayar geçerli olur.
    func sync() {
        guard Self.available else { return }
        work = Task { [work] in
            await work?.value
            await send()
        }
    }

    private func send() async {
        guard let token else { return }
        let alerts = GlucoseAlerts.shared, news = Attentions.shared
        let request = PhoneAlertsRequest(token: token, news: on && news.on, profiles: on && alerts.on ? alerts.profiles : nil)
        guard request != sent else { return }
        guard let login = DiaryKeychain().load(), login.password != nil else {
            if on { problem = tr("Bunun için günlüğe şifreyi telefonda saklayarak giriş yapın.") }
            return
        }
        do {
            try await news.session.ask(login) { diary in
                guard let server = diary as? any PhoneAlertsServer else { return }
                try await server.savePhoneAlerts(request)
            }
            sent = request
            problem = nil
        } catch let error as DiaryError {
            problem = on ? error.message : tr("Sunucudaki uyarı kapatılamadı. {0}", error.message)
        } catch {}
    }
}
