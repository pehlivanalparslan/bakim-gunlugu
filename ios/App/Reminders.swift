import BakimCore
import SwiftUI
import UserNotifications

/// Bakım işlerinin bildirimleri. Zamanları sunucu hesaplar; hepsi önceden kurulur, bu yüzden uygulama kapalıyken de gelir.
@MainActor @Observable
final class Reminders {
    static let shared = Reminders()

    private(set) var on = UserDefaults.standard.bool(forKey: "reminders")
    private(set) var allowed = true
    /// Bildirimde ne olduğu yazmaz; yalnız bakım zamanı olduğu yazar.
    private(set) var hidden = UserDefaults.standard.bool(forKey: "reminders-hidden")
    /// iOS'ta kurulu bekleyen hatırlatma sayısı.
    private(set) var waiting = 0
    private var work: Task<Void, Never>?
    private let presenter = Presenter()

    /// Uygulama açıkken de bildirim görünsün.
    func start() { UNUserNotificationCenter.current().delegate = presenter }

    func turnOn(_ view: CareView?) async {
        _ = await ReminderCenter.ask()
        set(true)
        await update(view)
    }

    func turnOff() {
        set(false)
        clear()
    }

    private func set(_ value: Bool) {
        on = value
        UserDefaults.standard.set(value, forKey: "reminders")
    }

    func hide(_ value: Bool, _ view: CareView) async {
        hidden = value
        UserDefaults.standard.set(value, forKey: "reminders-hidden")
        await update(view)
    }

    func refresh() async {
        allowed = await ReminderCenter.allowed()
        waiting = await ReminderCenter.waiting()
    }

    /// Bağlı günlüğün son durumu eskisinin yerine geçer.
    func update(_ view: CareView?) async {
        guard on, let view else { return }
        await run { [hidden] in await ReminderCenter.replace(view.reminders ?? [], ketoneDue: view.ketone?.remeasureDue == true, hidden: hidden) }.value
        await refresh()
    }

    /// Bağlantı kalktı veya değişti: eski günlüğün hatırlatması kalmaz.
    func clear() {
        let task = run { await ReminderCenter.clear() }
        Task {
            await task.value
            await refresh()
        }
    }

    /// Kurma ve silme birbirine karışmasın diye sırayla yapılır.
    @discardableResult
    private func run(_ next: @escaping @Sendable () async -> Void) -> Task<Void, Never> {
        let task = Task { [work] in
            await work?.value
            await next()
        }
        work = task
        return task
    }
}

private final class Presenter: NSObject, UNUserNotificationCenterDelegate {
    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        let id = notification.request.identifier
        if id == AlertCheck.id { await AlertCheck.shared.cameInApp() }
        // Yalnız simgedeki eski sayıyı kaldırır.
        if id == IconBadge.id { return [.badge] }
        return [.banner, .list, .sound]
    }

    /// iOS yanıtın bittiğini ana iş parçacığından bekler; bu yüzden tamamlayıcılı biçimi kullanılır.
    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler done: @escaping () -> Void) {
        struct Completion: @unchecked Sendable { let call: () -> Void }
        let end = Completion(call: done), action = response.actionIdentifier
        Task { @MainActor in
            if action == Attentions.answer { await Attentions.shared.tell(.handling) }
            end.call()
        }
    }
}

private enum ReminderCenter {
    private static let prefix = "bakim-"
    /// iOS uygulama başına en çok 64 bekleyen bildirim saklar; en yakınlar yeter.
    private static let limit = 40

    static func ask() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
    }

    static func allowed() async -> Bool {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus != .denied
    }

    static func waiting() async -> Int { await pending().count }

    private static func pending() async -> [String] {
        await UNUserNotificationCenter.current().pendingNotificationRequests().map(\.identifier).filter { $0.hasPrefix(prefix) }
    }

    static func replace(_ reminders: [Reminder], ketoneDue: Bool, hidden: Bool) async {
        let center = UNUserNotificationCenter.current()
        let next = reminders.prefix(limit)
        let ids = next.map { prefix + $0.id }
        center.removePendingNotificationRequests(withIdentifiers: await pending().filter { !ids.contains($0) })
        // İş yapılıp yeni zamanı kurulduysa eski bildirimi kalkar.
        center.removeDeliveredNotifications(withIdentifiers: ids + (ketoneDue ? [] : [prefix + "ketone"]))
        for reminder in next {
            let wait = date(reminder.at).timeIntervalSinceNow
            guard wait > 0 else { continue }
            let content = UNMutableNotificationContent()
            content.title = hidden ? tr("Bakım zamanı") : reminder.title
            content.body = hidden ? tr("Ayrıntı için uygulamayı açın.") : reminder.text
            content.sound = .default
            let trigger = UNTimeIntervalNotificationTrigger(timeInterval: wait, repeats: false)
            try? await center.add(UNNotificationRequest(identifier: prefix + reminder.id, content: content, trigger: trigger))
        }
    }

    static func clear() async {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: await pending())
        let delivered = await center.deliveredNotifications().map(\.request.identifier).filter { $0.hasPrefix(prefix) }
        center.removeDeliveredNotifications(withIdentifiers: delivered)
    }
}

/// Hatırlatmaları açar ve sıradakileri gösterir.
struct RemindersCard: View {
    let personal: Bool
    let view: CareView
    private let reminders = Reminders.shared
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    init(personal: Bool, view: CareView) {
        self.personal = personal
        self.view = view
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Telefon hatırlatmaları")).sectionTitle()
            muted(tr("Set ve sensör değişimi, keton tekrarı, azalan malzeme, son kullanma ve kontrol zamanı gelince bildirim gelir."))
            ForEach((view.reminders ?? []).prefix(3)) { Text("\(formatDateTime($0.at)): \($0.title)").type(.body) }
            if !personal {
                muted(tr("Örnek veriler için bildirim kurulmaz. Önce Günlük sekmesinden kişisel günlüğe bağlanın."))
            } else if reminders.on {
                if !reminders.allowed {
                    Notice { WarningText(tr("Bildirim izni kapalı; hatırlatma gelmez.")) }
                    Button(tr("İzin ver")) { if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) } }
                        .buttonStyle(SecondaryButtonStyle())
                }
                muted(tr("Açık, kurulu hatırlatma: {0}. Başka cihazda yapılan değişiklik, bu telefonda uygulama açılınca hatırlatmalara yansır.", reminders.waiting))
                Toggle(tr("Bildirimde ayrıntıyı gizle, yalnız “Bakım zamanı” yaz"), isOn: Binding { reminders.hidden } set: { value in Task { await reminders.hide(value, view) } })
                    .type(.body)
                Button(tr("Hatırlatmaları kapat")) { reminders.turnOff() }.buttonStyle(SecondaryButtonStyle())
            } else {
                Button(tr("Hatırlatmaları aç")) { Task { await reminders.turnOn(view) } }.buttonStyle(SecondaryButtonStyle())
            }
        }
        .card()
        // Ayarlardan dönünce izin yeniden okunur.
        .task(id: scenePhase) { if scenePhase == .active { await reminders.refresh() } }
    }

    private func muted(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }
}
