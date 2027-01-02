import ActivityKit
import BakimCore
import Foundation
import OSLog
import UserNotifications

/// Canlı etkinliği açık tutan tek yer.
actor LiveActivity {
    static let shared = LiveActivity()

    private static let key = "canliEtkinlikKapali"
    private static let log = Logger(subsystem: "org.bakimgunlugu", category: "canli-etkinlik")

    /// Kullanıcı kapatmadıkça açıktır.
    static var isOn: Bool {
        get { !UserDefaults.standard.bool(forKey: key) }
        set { UserDefaults.standard.set(!newValue, forKey: key) }
    }

    /// Kilit ekranında grafik yerine uzaktan okunan büyük değer.
    static var isLarge: Bool {
        get { UserDefaults.standard.bool(forKey: "canliEtkinlikBuyuk") }
        set { UserDefaults.standard.set(newValue, forKey: "canliEtkinlikBuyuk") }
    }

    /// CarPlay'de ve Apple Watch'ın akıllı yığınında değer. Araçtaki herkes görebildiği için kişi açar.
    static var isInCar: Bool {
        get { UserDefaults.standard.bool(forKey: "canliEtkinlikAracta") }
        set { UserDefaults.standard.set(newValue, forKey: "canliEtkinlikAracta") }
    }

    /// iOS ayarlarında bu uygulama için canlı etkinlikler kapatılmış olabilir.
    static var isAllowed: Bool { ActivityAuthorizationInfo().areActivitiesEnabled }

    private static var running: [Activity<GlucoseActivityAttributes>] {
        Activity<GlucoseActivityAttributes>.activities.filter { $0.activityState == .active || $0.activityState == .stale }
    }

    static var isRunning: Bool { !running.isEmpty }

    /// `canStart`: uygulama önde veya kullanıcının kestirmesi çalışıyor. iOS başka durumda başlatmaya izin vermez.
    /// `channel`: uzaktan güncelleme açıksa Apple yayın kanalı. `restart`: kanal değişti, çalışan etkinlik yenilenmeli.
    func show(_ state: LiveState?, person: String?, canStart: Bool, channel: String? = nil, restart: Bool = false) async {
        let running = Self.running
        let current = running.first { $0.attributes.person == person }
        let action = LiveAction.next(shown: Self.isOn && Self.isAllowed, state: state, current: current?.content.state,
                                     startedAt: restart ? current.map { _ in .distantPast } : current?.attributes.startedAt, canStart: canStart, now: .now)
        var keep = current?.id
        switch action {
        case .none: break
        case .end: keep = nil
        case .update:
            if let state, let current { await current.update(Self.content(state)) }
        case .start, .restart:
            // Yenisi açılamazsa eskisi kalır.
            if let state, let new = Self.request(state, person, channel) {
                keep = new
                await Self.remind()
            }
        }
        if keep == nil { UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [Self.ending]) }
        // Süresi dolup ekranda kalanlar ve başka kişinin değeri de kaldırılır.
        for activity in Activity<GlucoseActivityAttributes>.activities where activity.id != keep {
            if keep != nil || !Self.isOn || state == nil || activity.attributes.person != person {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
    }

    private static func request(_ state: LiveState, _ person: String?, _ channel: String?) -> String? {
        let attributes = GlucoseActivityAttributes(person: person, startedAt: .now, large: isLarge, small: isInCar)
        if #available(iOS 18, *), let channel,
           let activity = try? Activity.request(attributes: attributes, content: content(state), pushType: .channel(channel)) {
            return activity.id
        }
        // Kanal kabul edilmezse de gösterge açılır; yalnız uzaktan güncellenmez.
        do {
            return try Activity.request(attributes: attributes, content: content(state)).id
        } catch {
            // Uygulama yeniden öne gelince bir daha denenir.
            log.error("Canlı etkinlik açılamadı: \(String(describing: error), privacy: .public)")
            return nil
        }
    }

    private static let ending = "canli-bitiyor"

    /// iOS etkinliği 8 saat sonra bitirir ve arka planda yenisini açtırmaz; kişi bilsin. Gece uyandırmasın diye sessizdir.
    private static func remind() async {
        let notice = UNMutableNotificationContent()
        notice.title = tr("Kilit ekranındaki canlı değer durmak üzere")
        notice.body = tr("iPhone canlı göstergeyi 8 saat sonra durdurur. Sürmesi için Bakım Günlüğü'nü bir kez açın.")
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 8 * 3600 - 600, repeats: false)
        try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: ending, content: notice, trigger: trigger))
    }

    private static func content(_ state: LiveState) -> ActivityContent<LiveState> {
        ActivityContent(state: state, staleDate: state.staleDate)
    }
}
