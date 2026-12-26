import BakimCore
import SwiftUI
import UserNotifications

/// Uygulama ölçümü okuduğu an, arka planda uyandığında da, düşük şeker için bildirim gönderir. Uygulamayı sensörün Bluetooth bağlantısı
/// veya iOS'un arka plan yenilemesi uyandırır; ikisi de güvence altında değildir. Bu yüzden her yeni ölçümde ileri tarihli bir
/// "uyarılar durdu" bildirimi de kurulur: ölçüm gelmeye devam ederse ertelenir, uygulama hiç uyanmazsa kendiliğinden gelir.
@MainActor @Observable
final class LowAlerts {
    static let shared = LowAlerts()

    private(set) var on = UserDefaults.standard.bool(forKey: "low-alerts")
    private(set) var limit = UserDefaults.standard.object(forKey: "low-limit") as? Int ?? 70
    private(set) var phone = LowAlertCenter.Phone()
    @ObservationIgnored private var history = UserDefaults.standard.data(forKey: "low-history").flatMap { try? JSONDecoder().decode(LowAlertHistory.self, from: $0) } ?? LowAlertHistory()
    /// "Uyarılar durdu" bildiriminin kurulduğu ölçüm; aynı ölçüm yeniden okununca ertelenmez.
    @ObservationIgnored private var armedFor = UserDefaults.standard.object(forKey: "low-armed") as? Date

    func turnOn(_ readings: [GlucoseReading]) async {
        await LowAlertCenter.ask()
        on = true
        UserDefaults.standard.set(true, forKey: "low-alerts")
        await refresh()
        await check(readings)
    }

    func turnOff() {
        on = false
        UserDefaults.standard.set(false, forKey: "low-alerts")
        clear()
    }

    func set(limit next: Int, _ readings: [GlucoseReading]) async {
        limit = next
        UserDefaults.standard.set(next, forKey: "low-limit")
        await check(readings)
    }

    /// Kaynak değişti veya bağlantı kesildi: eski kişinin uyarısı ve susma süresi yeni kaynağa taşınmaz.
    func clear() {
        save(LowAlertHistory())
        arm(nil)
        LowAlertCenter.cancel()
    }

    func treated() {
        var next = history
        next.treated(.now)
        save(next)
        LowAlertCenter.dismiss()
    }

    func refresh() async { phone = await LowAlertCenter.read() }

    /// Kaynaktan başarıyla okunan ölçümlerle çağrılır.
    func check(_ readings: [GlucoseReading], now: Date = .now) async {
        guard on, let last = readings.map(\.time).max() else { return }
        let alert = lowAlert(readings, limit: limit, now: now)
        // Geçen durumun bildirimi kilit ekranında kalmaz.
        if alert == nil { LowAlertCenter.dismiss() }
        let due = alert.flatMap { history.allows($0.kind, now) ? $0 : nil }
        if let due {
            let before = history
            var next = history
            next.raised(due.kind, now)
            save(next)
            // Kurulamayan bildirim gelmiş sayılmaz; sonraki ölçümde yeniden denenir.
            if await LowAlertCenter.post(due) == false { save(before) }
        }
        if last != armedFor, on {
            arm(last)
            await LowAlertCenter.arm(last.addingTimeInterval(silentAfter))
        }
    }

    private func arm(_ time: Date?) {
        armedFor = time
        UserDefaults.standard.set(time, forKey: "low-armed")
    }

    private func save(_ next: LowAlertHistory) {
        history = next
        UserDefaults.standard.set(try? JSONEncoder().encode(next), forKey: "low-history")
    }
}

enum LowAlertCenter {
    struct Phone: Equatable, Sendable {
        var allowed = true
        var sound = true
    }

    private static let id = "dusuk-seker"
    private static let silentId = "uyarilar-durdu"

    static func ask() async { _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) }

    static func read() async -> Phone {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        return Phone(allowed: settings.authorizationStatus != .denied, sound: settings.soundSetting != .disabled)
    }

    static func post(_ alert: LowAlert) async -> Bool {
        await add(id, alert.title, alert.text, trigger: nil)
    }

    /// Yeni ölçüm gelirse aynı adla yeniden kurulur ve eskisinin yerine geçer.
    static func arm(_ date: Date) async {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [silentId])
        _ = await add(silentId, tr("Düşük şeker uyarısı çalışmıyor"),
                      tr("30 dakikadır yeni ölçüm okunamadı. Bakım Günlüğü'nü açın ve şekeri sensörün kendi uygulamasından kontrol edin."),
                      trigger: UNTimeIntervalNotificationTrigger(timeInterval: max(1, date.timeIntervalSinceNow), repeats: false))
    }

    private static func add(_ id: String, _ title: String, _ text: String, trigger: UNNotificationTrigger?) async -> Bool {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = text
        content.sound = .default
        return (try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: content, trigger: trigger))) != nil
    }

    static func dismiss() { UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [id]) }

    static func cancel() {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [id, silentId])
        center.removeDeliveredNotifications(withIdentifiers: [id, silentId])
    }
}

/// "Canlı" sekmesinde uyarıyı açar ve sınırlarını açıkça yazar.
struct LowAlertsCard: View {
    let readings: [GlucoseReading]
    let chooseSensor: () -> Void
    private let alerts = LowAlerts.shared
    private let wake = SensorWake.shared
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    init(readings: [GlucoseReading], chooseSensor: @escaping () -> Void) {
        self.readings = readings
        self.chooseSensor = chooseSensor
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Düşük şeker uyarısı")).sectionTitle()
            Notice {
                WarningText(tr("Bu uyarı kaçabilir ve sensörün alarmının yerine geçmez. Dexcom veya sensörünüzün kendi uygulamasındaki alarmları açık bırakın."))
            }
            muted(tr("Şeker düşükken ve 20 dakika içinde düşecek gibi görünürken bildirim gelir. Olağan bildirim sesiyle çalar; telefon sessizdeyken veya Odak açıkken duyulmaz. Sensör telefondan uzaktaysa, internet yoksa veya uygulamayı yukarı kaydırıp kapattıysanız gelmez."))
            if alerts.on {
                if !alerts.phone.allowed || !alerts.phone.sound {
                    Notice { WarningText(alerts.phone.allowed ? tr("Bildirim sesi kapalı; uyarı sessiz gelir.") : tr("Bildirim izni kapalı; uyarı gelmez.")) }
                    Button(tr("Bildirim ayarlarını aç")) { if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) } }
                        .buttonStyle(SecondaryButtonStyle())
                }
                if wake.device == nil {
                    Notice { WarningText(tr("Uygulamayı uyandıracak sensör seçilmedi. Uygulama kapalıyken uyarı çok gecikir veya hiç gelmez.")) }
                    Button(tr("Sensörü seç"), action: chooseSensor).buttonStyle(SecondaryButtonStyle())
                }
                Text(tr("Düşük sınırı (mg/dL)")).type(.bodyStrong).accessibilityHidden(true)
                Segments(label: tr("Düşük sınırı (mg/dL)"), options: lowLimits.map { ($0, "\($0)") },
                         selection: Binding { alerts.limit } set: { next in Task { await alerts.set(limit: next, readings) } })
                muted(tr("54 altı her 5 dakikada, düşük her 15 dakikada yeniden bildirilir. 30 dakika yeni ölçüm okunamazsa uyarının çalışmadığı bildirilir."))
                Button(tr("Uyarıyı kapat")) { alerts.turnOff() }.buttonStyle(SecondaryButtonStyle())
            } else {
                Button(tr("Uyarıyı aç")) { Task { await alerts.turnOn(readings) } }.buttonStyle(SecondaryButtonStyle())
            }
        }
        .card()
        .task(id: scenePhase) { if scenePhase == .active { await alerts.refresh() } }
    }

    private func muted(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }
}
