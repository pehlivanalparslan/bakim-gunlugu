import ActivityKit
import AppIntents
import BakimCore
import Foundation
import OSLog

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
            if let state, let new = Self.request(state, person, channel) { keep = new }
        }
        // Süresi dolup ekranda kalanlar ve başka kişinin değeri de kaldırılır.
        for activity in Activity<GlucoseActivityAttributes>.activities where activity.id != keep {
            if keep != nil || !Self.isOn || state == nil || activity.attributes.person != person {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
    }

    private static func request(_ state: LiveState, _ person: String?, _ channel: String?) -> String? {
        let attributes = GlucoseActivityAttributes(person: person, startedAt: .now)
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

    private static func content(_ state: LiveState) -> ActivityContent<LiveState> {
        ActivityContent(state: state, staleDate: state.staleDate)
    }
}

/// Kestirmeler uygulamasında görünür. "Her gün şu saatte" otomasyonuna eklenirse iOS'un 8 saatlik sınırı,
/// uygulama açılmadan aşılır.
struct ShowLiveGlucoseIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Canlı şekeri yenile"
    static let description = IntentDescription("Kilit ekranındaki canlı şekeri yeniden başlatır ve son ölçümü alır.")

    func perform() async throws -> some IntentResult {
        await LiveModel.shared.showLive()
        return .result()
    }
}
