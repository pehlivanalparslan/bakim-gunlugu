import ActivityKit
import AppIntents
import BakimCore
import Foundation

/// Canlı etkinliği açık tutan tek yer.
actor LiveActivity {
    static let shared = LiveActivity()

    private static let key = "canliEtkinlikKapali"

    /// Kullanıcı kapatmadıkça açıktır.
    static var isOn: Bool {
        get { !UserDefaults.standard.bool(forKey: key) }
        set { UserDefaults.standard.set(!newValue, forKey: key) }
    }

    /// iOS ayarlarında bu uygulama için canlı etkinlikler kapatılmış olabilir.
    static var isAllowed: Bool { ActivityAuthorizationInfo().areActivitiesEnabled }

    /// `canStart`: uygulama önde veya kullanıcının kestirmesi çalışıyor. iOS başka durumda başlatmaya izin vermez.
    func show(_ state: LiveState?, person: String?, canStart: Bool) async {
        let running = Activity<GlucoseActivityAttributes>.activities.filter { $0.activityState == .active || $0.activityState == .stale }
        let current = running.first { $0.attributes.person == person }
        let action = LiveAction.next(shown: Self.isOn && Self.isAllowed, state: state, current: current?.content.state,
                                     startedAt: current?.attributes.startedAt, canStart: canStart, now: .now)
        var keep = current?.id
        switch action {
        case .none: break
        case .end: keep = nil
        case .update:
            if let state, let current { await current.update(Self.content(state)) }
        case .start, .restart:
            // Yenisi açılamazsa eskisi kalır.
            if let state, let new = try? Activity.request(attributes: GlucoseActivityAttributes(person: person, startedAt: .now),
                                                          content: Self.content(state)) {
                keep = new.id
            }
        }
        // Süresi dolup ekranda kalanlar ve başka kişinin değeri de kaldırılır.
        for activity in Activity<GlucoseActivityAttributes>.activities where activity.id != keep {
            if keep != nil || !Self.isOn || state == nil || activity.attributes.person != person {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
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
