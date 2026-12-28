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

    func turnOn(_ view: CareView?, _ day: DayModel) async {
        _ = await ReminderCenter.ask()
        set(true)
        await update(view, day)
    }

    func turnOff() {
        set(false)
        clear()
    }

    private func set(_ value: Bool) {
        on = value
        UserDefaults.standard.set(value, forKey: "reminders")
    }

    func hide(_ value: Bool, _ view: CareView, _ day: DayModel) async {
        hidden = value
        UserDefaults.standard.set(value, forKey: "reminders-hidden")
        if value { run { await ReminderCenter.hideAll() } }
        await update(view, day)
    }

    func refresh() async {
        allowed = await ReminderCenter.allowed()
        waiting = await ReminderCenter.waiting()
    }

    /// Bağlı günlüğün son durumu eskisinin yerine geçer. Aynı hesabın öteki günlüklerinin hatırlatmaları durur; iki çocuğa bakan
    /// kişide ikisi de gelir.
    func update(_ view: CareView?, _ day: DayModel) async {
        guard on, let view else { return }
        let whose = ReminderCenter.Whose(diary: day.login?.diary, person: day.person, sharing: day.account?.diaries.count ?? 1)
        await run { [hidden] in await ReminderCenter.replace(view.reminders ?? [], whose, ketoneDue: view.ketone?.remeasureDue == true, hidden: hidden) }.value
        await refresh()
    }

    /// Erişimi biten veya silinen günlüklerin hatırlatmaları kalmaz.
    func keepOnly(_ diaries: [String]) { remove { id in !diaries.contains { ReminderCenter.owns(id, diary: $0) } } }

    /// Bakım bölümü bu günlükte artık paylaşılmıyor.
    func clear(diary: String?) { remove { ReminderCenter.owns($0, diary: diary) } }

    /// Bağlantı kalktı veya değişti: eski günlüğün hatırlatması kalmaz.
    func clear() { remove { _ in true } }

    private func remove(_ which: @escaping @Sendable (String) -> Bool) {
        let task = run { await ReminderCenter.clear(which) }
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
        let diary = response.notification.request.content.userInfo[Attentions.diaryKey] as? String
        Task { @MainActor in
            if action == Attentions.answer { await Attentions.shared.tell(.handling, diary: diary) }
            end.call()
        }
    }
}

private enum ReminderCenter {
    private static let prefix = "bakim-"
    /// iOS uygulama başına en çok 64 bekleyen bildirim saklar; en yakınlar yeter. Birden çok günlük bu sayıyı bölüşür.
    private static let limit = 40

    struct Whose: Sendable { let diary, person: String?; let sharing: Int }

    /// İki günlüğün aynı adlı işi birbirinin bildirimini kaldırmasın.
    private static func own(_ diary: String?) -> String { diary.map { "\(prefix)\($0) " } ?? prefix }
    static func owns(_ id: String, diary: String?) -> Bool { id.hasPrefix(own(diary)) }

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

    static func replace(_ reminders: [Reminder], _ whose: Whose, ketoneDue: Bool, hidden: Bool) async {
        let center = UNUserNotificationCenter.current()
        let next = reminders.prefix(max(5, limit / max(1, whose.sharing))), prefix = own(whose.diary)
        let ids = next.map { prefix + $0.id }
        center.removePendingNotificationRequests(withIdentifiers: await pending().filter { $0.hasPrefix(prefix) && !ids.contains($0) })
        // İş yapılıp yeni zamanı kurulduysa eski bildirimi kalkar.
        center.removeDeliveredNotifications(withIdentifiers: ids + (ketoneDue ? [] : [prefix + "ketone"]))
        for reminder in next {
            let wait = date(reminder.at).timeIntervalSinceNow
            guard wait > 0 else { continue }
            let content = UNMutableNotificationContent()
            content.title = hidden ? tr("Bakım zamanı") : whose.person.map { "\($0): \(reminder.title)" } ?? reminder.title
            content.body = hidden ? tr("Ayrıntı için uygulamayı açın.") : reminder.text
            content.sound = .default
            let trigger = UNTimeIntervalNotificationTrigger(timeInterval: wait, repeats: false)
            try? await center.add(UNNotificationRequest(identifier: prefix + reminder.id, content: content, trigger: trigger))
        }
    }

    /// Açık olmayan günlüklerin kurulu hatırlatmalarından da ayrıntıyı kaldırır.
    static func hideAll() async {
        let center = UNUserNotificationCenter.current()
        for request in await center.pendingNotificationRequests() where request.identifier.hasPrefix(prefix) {
            guard let trigger = request.trigger as? UNTimeIntervalNotificationTrigger, let date = trigger.nextTriggerDate(), date.timeIntervalSinceNow > 0 else { continue }
            let content = UNMutableNotificationContent()
            content.title = tr("Bakım zamanı")
            content.body = tr("Ayrıntı için uygulamayı açın.")
            content.sound = .default
            let again = UNTimeIntervalNotificationTrigger(timeInterval: date.timeIntervalSinceNow, repeats: false)
            try? await center.add(UNNotificationRequest(identifier: request.identifier, content: content, trigger: again))
        }
    }

    static func clear(_ which: @Sendable (String) -> Bool) async {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: await pending().filter(which))
        let delivered = await center.deliveredNotifications().map(\.request.identifier).filter { $0.hasPrefix(prefix) && which($0) }
        center.removeDeliveredNotifications(withIdentifiers: delivered)
    }
}

/// Hatırlatmaları açar ve sıradakileri gösterir.
struct RemindersCard: View {
    let day: DayModel
    let view: CareView
    private let reminders = Reminders.shared
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    init(day: DayModel, view: CareView) {
        self.day = day
        self.view = view
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Telefon hatırlatmaları")).sectionTitle()
            muted(tr("Set ve sensör değişimi, keton tekrarı, azalan malzeme, son kullanma, kontrol zamanı ve rapor bitişi yaklaşınca bildirim gelir."))
            ForEach((view.reminders ?? []).prefix(3)) { Text("\(formatDateTime($0.at)): \($0.title)").type(.body) }
            if !day.personal {
                muted(tr("Örnek veriler için bildirim kurulmaz. Önce Günlük sekmesinden kişisel günlüğe bağlanın."))
            } else if reminders.on {
                if !reminders.allowed {
                    Notice { WarningText(tr("Bildirim izni kapalı; hatırlatma gelmez.")) }
                    Button(tr("İzin ver")) { if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) } }
                        .buttonStyle(SecondaryButtonStyle())
                }
                muted(tr("Açık, kurulu hatırlatma: {0}. Başka cihazda yapılan değişiklik, bu telefonda uygulama açılınca hatırlatmalara yansır.", reminders.waiting))
                Toggle(tr("Bildirimde ayrıntıyı gizle, yalnız “Bakım zamanı” yaz"), isOn: Binding { reminders.hidden } set: { value in Task { await reminders.hide(value, view, day) } })
                    .type(.body)
                Button(tr("Hatırlatmaları kapat")) { reminders.turnOff() }.buttonStyle(SecondaryButtonStyle())
            } else {
                Button(tr("Hatırlatmaları aç")) { Task { await reminders.turnOn(view, day) } }.buttonStyle(SecondaryButtonStyle())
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
