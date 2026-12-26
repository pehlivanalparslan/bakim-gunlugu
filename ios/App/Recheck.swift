import BakimCore
import SwiftUI
import UserNotifications

/// Düşük için şeker verildikten 15 dakika sonra yeniden ölçmeyi hatırlatır (ADA 2026, bölüm 6). Bildirim önceden kurulur, uygulama kapalıyken de gelir.
@MainActor @Observable
final class Recheck {
    static let shared = Recheck()

    /// Sayacın dolacağı an; sayaç yoksa nil. Bekleyen bildirim kalan süreyi güvenilir vermediği için ayrıca saklanır.
    private(set) var until = UserDefaults.standard.object(forKey: "recheck-until") as? Date
    private(set) var allowed = true

    func start() async {
        GlucoseAlerts.shared.treated()
        allowed = await RecheckCenter.schedule()
        save(allowed ? .now.addingTimeInterval(RecheckCenter.wait) : nil)
    }

    func stop() {
        RecheckCenter.cancel()
        save(nil)
    }

    /// Süresi dolan sayaç ekrandan kalkar.
    func refresh() async {
        if let until, until <= .now { save(nil) }
        allowed = await RecheckCenter.allowed()
    }

    private func save(_ next: Date?) {
        until = next
        UserDefaults.standard.set(next, forKey: "recheck-until")
    }
}

private enum RecheckCenter {
    private static let id = "yeniden-olc"
    static let wait: TimeInterval = 15 * 60

    static func schedule() async -> Bool {
        let center = UNUserNotificationCenter.current()
        guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return false }
        center.removeDeliveredNotifications(withIdentifiers: [id])
        let content = UNMutableNotificationContent()
        content.title = tr("15 dakika doldu: yeniden ölçün")
        content.body = tr("Hâlâ düşükse yeniden hızlı şeker verin ve 15 dakika sonra bir daha ölçün.")
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: wait, repeats: false)
        return (try? await center.add(UNNotificationRequest(identifier: id, content: content, trigger: trigger))) != nil
    }

    static func cancel() {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [id])
        center.removeDeliveredNotifications(withIdentifiers: [id])
    }

    static func allowed() async -> Bool {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus != .denied
    }
}

/// Şeker düşükken "Şimdi ne yapmalı?" ekranında görünür.
struct RecheckCard: View {
    private let recheck = Recheck.shared
    @Environment(\.scenePhase) private var scenePhase

    private struct Key: Equatable { let until: Date?; let active: Bool }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("15 dakika sayacı")).sectionTitle()
            if let until = recheck.until {
                muted(tr("Sayaç çalışıyor. Saat {0} olunca telefon haber verecek.", formatClock(until)))
                Button(tr("Sayacı durdur")) { recheck.stop() }.buttonStyle(SecondaryButtonStyle())
            } else {
                muted(tr("Hızlı şekeri verince başlatın. 15 dakika sonra telefon yeniden ölçmenizi hatırlatır."))
                Button(tr("Şeker verdim, sayacı başlat")) { Task { await recheck.start() } }.buttonStyle(SecondaryButtonStyle())
            }
            if !recheck.allowed { Notice { WarningText(tr("Bildirim izni kapalı; hatırlatma gelmez.")) } }
        }
        .card()
        .task(id: Key(until: recheck.until, active: scenePhase == .active)) {
            guard scenePhase == .active else { return }
            await recheck.refresh()
            guard let until = recheck.until else { return }
            do { try await Task.sleep(for: .seconds(max(0, until.timeIntervalSinceNow) + 1)) } catch { return }
            await recheck.refresh()
        }
    }

    private func muted(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }
}
