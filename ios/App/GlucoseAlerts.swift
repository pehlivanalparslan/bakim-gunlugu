import BakimCore
import SwiftUI
import UserNotifications

/// Uygulama ölçümü okuduğu an, arka planda uyandığında da, düşük, yüksek veya hızlı değişen şeker için bildirim gönderir. Uygulamayı
/// sensörün Bluetooth bağlantısı veya iOS'un arka plan yenilemesi uyandırır; ikisi de güvence altında değildir. Bu yüzden her yeni
/// ölçümde ileri tarihli bir "uyarılar durdu" bildirimi de kurulur: ölçüm gelmeye devam ederse ertelenir, uygulama hiç uyanmazsa
/// kendiliğinden gelir.
@MainActor @Observable
final class GlucoseAlerts {
    static let shared = GlucoseAlerts()

    private(set) var on = UserDefaults.standard.bool(forKey: "low-alerts")
    private(set) var profiles = GlucoseAlerts.savedProfiles()
    private(set) var phone = AlertNotices.Phone()
    @ObservationIgnored private var history = UserDefaults.standard.data(forKey: "low-history").flatMap { try? JSONDecoder().decode(AlertHistory.self, from: $0) } ?? AlertHistory()
    /// "Uyarılar durdu" bildiriminin kurulduğu ölçüm; aynı ölçüm yeniden okununca ertelenmez.
    @ObservationIgnored private var armedFor = UserDefaults.standard.object(forKey: "low-armed") as? Date

    private static func savedProfiles() -> AlertProfiles {
        if let data = UserDefaults.standard.data(forKey: "alert-profiles"), let saved = try? JSONDecoder().decode(AlertProfiles.self, from: data) { return saved }
        // Önceki sürümde yalnız düşük sınırı seçiliyordu.
        var first = AlertProfiles()
        if let low = UserDefaults.standard.object(forKey: "low-limit") as? Int { first[.day] = AlertSettings(low: low) }
        return first
    }

    func turnOn(_ readings: [GlucoseReading]) async {
        await AlertNotices.ask()
        on = true
        UserDefaults.standard.set(true, forKey: "low-alerts")
        RemoteAlerts.shared.sync()
        await refresh()
        await check(readings)
    }

    func turnOff() {
        on = false
        UserDefaults.standard.set(false, forKey: "low-alerts")
        clear()
        RemoteAlerts.shared.sync()
    }

    /// Yeni sınır, sonraki ölçümü beklemeden uygulanır.
    func change(_ readings: [GlucoseReading], _ change: (inout AlertProfiles) -> Void) async {
        change(&profiles)
        UserDefaults.standard.set(try? JSONEncoder().encode(profiles), forKey: "alert-profiles")
        RemoteAlerts.shared.sync()
        await check(readings)
    }

    /// Kaynak değişti veya bağlantı kesildi: eski kişinin uyarısı ve susma süresi yeni kaynağa taşınmaz.
    func clear() {
        save(AlertHistory())
        arm(nil)
        AlertNotices.cancel()
    }

    func treated() {
        var next = history
        next.treated(.now)
        save(next)
        AlertNotices.dismiss(.low)
    }

    func refresh() async { phone = await AlertNotices.read() }

    /// Kaynaktan başarıyla okunan ölçümlerle çağrılır.
    func check(_ readings: [GlucoseReading], now: Date = .now) async {
        guard on, let last = readings.map(\.time).max() else { return }
        let alert = glucoseAlert(readings, profiles[profiles.active(now).profile], now: now)
        // Geçen durumun bildirimi kilit ekranında kalmaz.
        for group in GlucoseAlertKind.Group.allCases where group != alert?.kind.group { AlertNotices.dismiss(group) }
        let due = alert.flatMap { history.allows($0.kind, now) ? $0 : nil }
        if let due {
            let before = history
            var next = history
            next.raised(due.kind, now)
            save(next)
            // Kurulamayan bildirim gelmiş sayılmaz; sonraki ölçümde yeniden denenir.
            if await AlertNotices.post(due) == false { save(before) }
        }
        if last != armedFor, on {
            arm(last)
            await AlertNotices.arm(last.addingTimeInterval(silentAfter))
        }
    }

    private func arm(_ time: Date?) {
        armedFor = time
        UserDefaults.standard.set(time, forKey: "low-armed")
    }

    private func save(_ next: AlertHistory) {
        history = next
        UserDefaults.standard.set(try? JSONEncoder().encode(next), forKey: "low-history")
    }
}

@MainActor
enum AlertNotices {
    struct Phone: Equatable, Sendable {
        var allowed = true
        var sound = true
    }

    private static let silentId = "uyarilar-durdu"
    /// Çok düşük uyarısı sessizde de çalar. Apple'ın verdiği "Critical Alerts" izni ister; project.yml içinde açılır.
    private static let critical = Bundle.main.object(forInfoDictionaryKey: "BakimCriticalAlerts") as? Bool == true

    static func ask() async { _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: critical ? [.alert, .sound, .criticalAlert] : [.alert, .sound]) }

    static func read() async -> Phone {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        return Phone(allowed: settings.authorizationStatus != .denied, sound: settings.soundSetting != .disabled)
    }

    static func post(_ alert: GlucoseAlert) async -> Bool {
        // Sunucu aynı uyarıyı az önce gönderdiyse ikinci kez çalmaz.
        let recent = await UNUserNotificationCenter.current().deliveredNotifications()
            .contains { $0.request.identifier == alert.kind.group.rawValue && $0.date.timeIntervalSinceNow > -4 * 60 && $0.request.content.title == alert.title }
        return recent ? true : await add(alert.kind.group.rawValue, alert.title, alert.text, trigger: nil, answers: alert.kind.group == .low, loud: alert.kind == .veryLow)
    }

    /// Yeni ölçüm gelirse aynı adla yeniden kurulur ve eskisinin yerine geçer.
    static func arm(_ date: Date) async {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [silentId])
        _ = await add(silentId, tr("Şeker uyarıları çalışmıyor"),
                      tr("30 dakikadır yeni ölçüm okunamadı. Bakım Günlüğü'nü açın ve şekeri sensörün kendi uygulamasından kontrol edin."),
                      trigger: UNTimeIntervalNotificationTrigger(timeInterval: max(1, date.timeIntervalSinceNow), repeats: false))
    }

    /// `answers`: haberler açıksa bildirime "Ben ilgileniyorum" düğmesi eklenir.
    private static func add(_ id: String, _ title: String, _ text: String, trigger: UNNotificationTrigger?, answers: Bool = false, loud: Bool = false) async -> Bool {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = text
        content.sound = loud && critical ? .defaultCritical : .default
        // Apple izin vermediyse iOS bunları olağan bildirim sayar.
        content.interruptionLevel = loud && critical ? .critical : answers ? .timeSensitive : .active
        if answers, Attentions.shared.on { content.categoryIdentifier = Attentions.category }
        return (try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: content, trigger: trigger))) != nil
    }

    static func dismiss(_ group: GlucoseAlertKind.Group) { UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [group.rawValue]) }

    static func cancel() {
        let center = UNUserNotificationCenter.current(), ids = GlucoseAlertKind.Group.allCases.map(\.rawValue) + [silentId]
        center.removePendingNotificationRequests(withIdentifiers: ids)
        center.removeDeliveredNotifications(withIdentifiers: ids)
    }
}

/// "Canlı" sekmesinde uyarıları açar, sınırlarını ve profilleri seçtirir.
struct GlucoseAlertsCard: View {
    let readings: [GlucoseReading]
    let now: Date
    let chooseSensor: () -> Void
    private let alerts = GlucoseAlerts.shared
    private let wake = SensorWake.shared
    @State private var length = 2
    @State private var edited = AlertProfile.day
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    init(readings: [GlucoseReading], now: Date, chooseSensor: @escaping () -> Void) {
        self.readings = readings
        self.now = now
        self.chooseSensor = chooseSensor
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Şeker uyarıları")).sectionTitle()
            Notice {
                WarningText(tr("Bu uyarı kaçabilir ve sensörün alarmının yerine geçmez. Dexcom veya sensörünüzün kendi uygulamasındaki alarmları açık bırakın."))
            }
            muted(tr("Şeker düşükken ve 20 dakika içinde düşecek gibi görünürken bildirim gelir. Olağan bildirim sesiyle çalar; telefon sessizdeyken veya Odak açıkken duyulmaz. Sensör telefondan uzaktaysa, internet yoksa veya uygulamayı yukarı kaydırıp kapattıysanız gelmez."))
            if alerts.on {
                problems
                current
                Rectangle().fill(Palette.line).frame(height: 1).padding(.vertical, 4)
                settings
                Button(tr("Uyarıyı kapat")) { alerts.turnOff() }.buttonStyle(SecondaryButtonStyle())
            } else {
                Button(tr("Uyarıyı aç")) { Task { await alerts.turnOn(readings) } }.buttonStyle(SecondaryButtonStyle())
            }
        }
        .card()
        .task(id: scenePhase) { if scenePhase == .active { await alerts.refresh() } }
    }

    @ViewBuilder
    private var problems: some View {
        if !alerts.phone.allowed || !alerts.phone.sound {
            Notice { WarningText(alerts.phone.allowed ? tr("Bildirim sesi kapalı; uyarı sessiz gelir.") : tr("Bildirim izni kapalı; uyarı gelmez.")) }
            Button(tr("Bildirim ayarlarını aç")) { if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) } }
                .buttonStyle(SecondaryButtonStyle())
        }
        if wake.device == nil {
            Notice { WarningText(tr("Uygulamayı uyandıracak sensör seçilmedi. Uygulama kapalıyken uyarı çok gecikir veya hiç gelmez.")) }
            Button(tr("Sensörü seç"), action: chooseSensor).buttonStyle(SecondaryButtonStyle())
        }
    }

    /// Geçerli profil ve elle geçiş.
    @ViewBuilder
    private var current: some View {
        let active = alerts.profiles.active(now), used = alerts.profiles[active.profile]
        VStack(alignment: .leading, spacing: 2) {
            Text(active.until.map { tr("Geçerli profil: {0}, saat {1} olunca biter", active.profile.title, formatClock($0)) } ?? tr("Geçerli profil: {0}", active.profile.title))
                .type(.bodyStrong)
            muted(used.high == 0 ? tr("Düşük sınırı {0} mg/dL, yüksek uyarısı kapalı", used.low) : tr("Düşük sınırı {0}, yüksek sınırı {1} mg/dL", used.low, used.high))
        }
        choice(tr("Şimdi başka profile geç"), AlertProfile.allCases.map { ($0, $0.title) }, active.profile) { profile in
            change { $0.choose(profile, hours: length, now: .now) }
        }
        choice(tr("Ne kadar sürsün?"), AlertProfiles.lengths.map { ($0, tr("{0} saat", $0)) }, length) { hours in
            length = hours
            if active.until != nil { change { $0.choose(active.profile, hours: hours, now: .now) } }
        }
        if active.until != nil { Button(tr("Süreyi beklemeden bitir")) { change { $0.endChoice() } }.buttonStyle(SecondaryButtonStyle()) }
    }

    @ViewBuilder
    private var settings: some View {
        let limits = alerts.profiles[edited]
        choice(tr("Hangi profili ayarlıyorsunuz?"), AlertProfile.allCases.map { ($0, $0.title) }, edited) { edited = $0 }
        if AlertProfile.timed.contains(edited) { ProfileTimes(profile: edited, hours: alerts.profiles.hours(edited)) { hours in change { $0.set(hours, for: edited) } } }
        if edited != .day, !alerts.profiles.isOwn(edited) { muted(tr("Bu profili henüz değiştirmediniz; Olağan profilin sınırlarını kullanıyor.")) }
        choice(tr("Düşük sınırı (mg/dL)"), AlertSettings.lows.map { ($0, "\($0)") }, limits.low) { next in change { $0[edited].low = next } }
        choice(tr("Yüksek sınırı (mg/dL)"), AlertSettings.highs.map { ($0, $0 == 0 ? tr("Kapalı") : "\($0)") }, limits.high) { next in change { $0[edited].high = next } }
        if limits.high > 0 {
            choice(tr("Ne kadar yüksek kalırsa uyarsın?"), AlertSettings.highWaits.map { ($0, $0 == 0 ? tr("Hemen") : tr("{0} dk", $0)) }, limits.highMinutes) { next in
                change { $0[edited].highMinutes = next }
            }
            muted(tr("Yüksek uyarısı bildirim sesiyle çalar, sessizdeki telefonda duyulmaz. En çok iki saatte bir yinelenir; şeker hızla iniyorsa çalmaz."))
        }
        choice(tr("Hızlı değişim (dakikada mg/dL)"), AlertSettings.fasts.map { ($0, $0 == 0 ? tr("Kapalı") : "\($0)") }, limits.fast) { next in change { $0[edited].fast = next } }
        if limits.fast > 0 { muted(tr("Bu hızla düşerken, 140 üstündeyken de bu hızla yükselirken bildirim sesiyle çalar. En çok saatte bir yinelenir.")) }
        muted(tr("54 altı her 5 dakikada, düşük her 15 dakikada yeniden bildirilir. 30 dakika yeni ölçüm okunamazsa uyarının çalışmadığı bildirilir."))
    }

    private func change(_ change: @escaping (inout AlertProfiles) -> Void) { Task { await alerts.change(readings, change) } }

    @ViewBuilder
    private func choice<Value: Hashable>(_ label: String, _ options: [(value: Value, title: String)], _ selection: Value, _ choose: @escaping (Value) -> Void) -> some View {
        Text(label).type(.bodyStrong).accessibilityHidden(true)
        Segments(label: label, options: options, selection: Binding { selection } set: { choose($0) })
    }

    private func muted(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }
}

/// Profilin kendiliğinden başladığı saatler; telefonun saatine göredir.
private struct ProfileTimes: View {
    let profile: AlertProfile
    let hours: ProfileHours?
    let change: (ProfileHours?) -> Void

    private var school: Bool { profile == .school }

    var body: some View {
        if let hours {
            picker(tr("Başlangıç"), hours.from) { change(ProfileHours(from: $0, to: hours.to)) }
            picker(tr("Bitiş"), hours.to) { change(ProfileHours(from: hours.from, to: $0)) }
            muted(hours.from == hours.to ? tr("Başlangıç ve bitiş aynı; bu profil kendiliğinden başlamaz.")
                : school ? tr("Hafta içi her gün bu saatlerde kendiliğinden geçerli olur. Tatil günlerinde saatleri silin.")
                : tr("Her gün bu saatlerde kendiliğinden geçerli olur."))
            Button(tr("Saatleri sil")) { change(nil) }.buttonStyle(SecondaryButtonStyle())
        } else {
            muted(school ? tr("Hafta içi okul saatlerinde kendiliğinden başlatabilirsiniz.") : tr("Her gece uyku saatinde kendiliğinden başlatabilirsiniz."))
            Button(school ? tr("Okul saatlerini ekle") : tr("Uyku saatlerini ekle")) {
                change(school ? ProfileHours(from: 8 * 60 + 30, to: 15 * 60 + 30) : ProfileHours(from: 23 * 60, to: 7 * 60))
            }
            .buttonStyle(SecondaryButtonStyle())
        }
    }

    private func picker(_ title: String, _ minutes: Int, _ choose: @escaping (Int) -> Void) -> some View {
        let calendar = Calendar.current
        return DatePicker(title, selection: Binding { calendar.date(bySettingHour: minutes / 60, minute: minutes % 60, second: 0, of: .now) ?? .now } set: {
            choose(calendar.component(.hour, from: $0) * 60 + calendar.component(.minute, from: $0))
        }, displayedComponents: .hourAndMinute)
        .type(.bodyStrong)
        .environment(\.locale, Language.locale)
    }

    private func muted(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }
}
