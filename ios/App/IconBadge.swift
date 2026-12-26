import BakimCore
import Observation
import UserNotifications

/// Uygulama simgesinin köşesindeki son değer. iOS orada yalnız sayı gösterir: yön ve saat yazılamaz. Eski değer güncel sanılmasın diye
/// ölçüm 15 dakikayı geçince sayıyı kaldıracak sessiz bir bildirim önceden kurulur; uygulama uyanmasa da çalışır.
@MainActor @Observable
final class IconBadge {
    static let shared = IconBadge()
    nonisolated static let id = "simge-eskidi"

    private(set) var on = UserDefaults.standard.bool(forKey: "icon-badge")
    private(set) var allowed = true

    func turn(_ next: Bool, _ last: GlucoseReading?) async {
        on = next
        UserDefaults.standard.set(next, forKey: "icon-badge")
        guard next else { return clear() }
        _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
        await refresh()
        await show(last)
    }

    func refresh() async { allowed = await UNUserNotificationCenter.current().notificationSettings().badgeSetting != .disabled }

    func show(_ last: GlucoseReading?, now: Date = .now) async {
        guard on else { return }
        let center = UNUserNotificationCenter.current()
        // Sensörün ölçemediği uçlarda sayı yanıltır.
        guard let last, !last.isStale(now: now), (40...400).contains(last.mgdl) else { return clear() }
        let content = UNMutableNotificationContent()
        content.badge = 0
        let wait = last.time.addingTimeInterval(15 * 60 + 1).timeIntervalSince(now)
        // Kaldıracak bildirim kurulamadıysa sayı da gösterilmez.
        let request = UNNotificationRequest(identifier: Self.id, content: content, trigger: UNTimeIntervalNotificationTrigger(timeInterval: max(1, wait), repeats: false))
        guard (try? await center.add(request)) != nil, on else { return clear() }
        try? await center.setBadgeCount(last.mgdl)
    }

    func clear() {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [Self.id])
        center.setBadgeCount(0)
    }
}
