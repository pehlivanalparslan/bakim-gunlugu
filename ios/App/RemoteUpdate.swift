import ActivityKit
import BakimCore
import Foundation
import Observation
import Security

/// Kişisel günlüğün sunucusundan uzaktan güncelleme. Kapalıyken hiçbir giriş bilgisi telefondan çıkmaz.
@MainActor @Observable
final class RemoteUpdate {
    /// Sunucuda şu an geçerli olan; giriş içerdiği için anahtar zincirindedir.
    private struct Sent: Codable {
        let request: LivePushRequest
        let channel: String
        /// Sunucu kilit ekranındaki metni bu dilde yazar. Eski kayıtta yoktur.
        var language: String?
        /// Birden çok günlüklü sunucuda güncellemenin açıldığı günlük; kapatma da oraya gider.
        var diary: String?
    }

    static let shared = RemoteUpdate()
    private static let key = "uzaktanGuncelle"
    private static let item = KeychainItem<Sent>(service: "org.bakimgunlugu.live-push", accessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)

    private(set) var isOn = UserDefaults.standard.bool(forKey: RemoteUpdate.key)
    private(set) var busy = false
    private(set) var problem: String?
    /// iOS'un uygulama açılmadan etkinlik başlatmak için verdiği anahtar; değişebilir.
    private(set) var startToken: String?

    private init() {}

    var channel: String? { isOn ? Self.item.load()?.channel : nil }

    func start() {
        guard #available(iOS 18, *) else { return }
        Task {
            for await token in Activity<GlucoseActivityAttributes>.pushToStartTokenUpdates {
                startToken = token.map { String(format: "%02x", $0) }.joined()
            }
        }
    }

    func turn(_ on: Bool, _ live: LiveModel, _ day: DayModel) async {
        isOn = on
        UserDefaults.standard.set(on, forKey: Self.key)
        await sync(live, day)
    }

    /// Sunucuyu telefondaki ayarla eşitler. Ulaşılamazsa bir sonraki açılışta yeniden denenir.
    func sync(_ live: LiveModel, _ day: DayModel) async {
        guard !busy else { return }
        var sent = Self.item.load()
        // Silinen veya erişimi biten günlükte sunucu da güncellemeyi bırakmıştır.
        if let diary = sent?.diary, let account = day.account, !account.diaries.contains(where: { $0.id == diary }) {
            try? Self.item.delete()
            sent = nil
        }
        let diary = day.login?.many == true ? sent?.diary ?? live.export.diaryId ?? day.login?.diary : nil
        // Hangi günlük olduğu seçilmeden sensörün girişi gönderilmez.
        if day.login?.many == true, diary == nil { return }
        // Anahtar henüz gelmediyse öncekiyle sürer.
        let wanted = isOn ? live.login.flatMap { LivePushRequest($0, person: live.person, startToken: startToken ?? sent?.request.startToken) } : nil
        guard wanted != sent?.request || wanted != nil && Language.code != sent?.language ?? "tr" else {
            problem = nil
            return
        }
        busy = true
        defer { busy = false }
        do {
            let channel = try await day.livePush(wanted, diary: diary)
            if let wanted, let channel { try Self.item.save(Sent(request: wanted, channel: channel, language: Language.code, diary: diary)) } else { try Self.item.delete() }
            problem = nil
            if channel != sent?.channel { await live.present(restart: true) }
        } catch let error as DiaryError {
            problem = wanted == nil ? tr("Sunucudaki güncelleme kapatılamadı. {0}", error.message) : error.message
        } catch {
            problem = tr("Ayar bu telefona kaydedilemedi. Yeniden deneyin.")
        }
    }
}
