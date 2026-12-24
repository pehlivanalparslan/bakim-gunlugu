import AVFAudio
import BakimCore
import SwiftUI
import UserNotifications

/// Uygulamanın görebildiği tek ayar. Göremediğini "Kontrol edilmedi" diye yazar, sorunsuz saymaz.
private struct Fact: Identifiable, Sendable {
    let id: String
    let value: String
    var problem = false
}

private let unknown = "Kontrol edilmedi"

/// "Uyarıyı alabildim mi?" denemesi. Yalnız bu uygulamanın bildirim yolunu dener; sonucu kişi onaylar.
@MainActor @Observable
final class AlertCheck {
    static let shared = AlertCheck()
    nonisolated static let id = "deneme"

    private(set) var trial = UserDefaults.standard.data(forKey: "alert-trial").flatMap { try? JSONDecoder().decode(AlertTrial.self, from: $0) }
    private(set) var allowed = true
    fileprivate private(set) var facts: [Fact] = []

    /// Bildirim sesi kulaklığa da gidebilir; hangisinin takılı olduğu denemeyle birlikte saklanır.
    private var output: String {
        let ports = AVAudioSession.sharedInstance().currentRoute.outputs.map(\.portType)
        if ports.contains(where: { [.bluetoothA2DP, .bluetoothHFP, .bluetoothLE].contains($0) }) { return "Bluetooth" }
        if ports.contains(where: { [.headphones, .usbAudio].contains($0) }) { return "Kablolu kulaklık" }
        if ports.contains(where: { [.carAudio, .airPlay].contains($0) }) { return "Araç veya başka hoparlör" }
        return "Telefonun hoparlörü"
    }
    private var system: String { UIDevice.current.systemVersion }

    func result(_ now: Date) -> AlertResult {
        if !allowed, trial != nil { return AlertResult(.failed, "Bildirimler kapalı; bildirim gelmez ve deneme yapılamaz.") }
        return alertResult(trial, system: system, output: output, now: now)
    }

    func start() async {
        _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
        let next = AlertTrial(startedAt: .now, system: system, output: output)
        // Kurulamayan deneme yanıt istemez.
        if await AlertCenter.schedule() { save(next) } else { save(nil) }
        await refresh()
    }

    func answer(_ heard: Heard) {
        guard var next = trial else { return }
        next.heard = heard
        save(next)
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.id])
    }

    /// Bildirim, uygulama ekrandayken geldi; kilitli telefon denenmiş olmaz.
    func cameInApp() {
        guard var next = trial, next.heard == nil else { return }
        next.inApp = true
        save(next)
    }

    private func save(_ next: AlertTrial?) {
        trial = next
        UserDefaults.standard.set(next.flatMap { try? JSONEncoder().encode($0) }, forKey: "alert-trial")
    }

    func refresh() async {
        let phone = await AlertCenter.read()
        allowed = phone.allowed
        let live = LiveModel.shared
        let reading = live.readings.last ?? CredentialStore.load()?.last
        facts = phone.facts + [
            Fact(id: "Ses çıkışı", value: output),
            Fact(id: "Sessiz düğmesi, zil sesi ve Odak", value: unknown),
            Fact(id: "Son sensör ölçümü", value: reading.map { formatClock($0.time) } ?? "Yok", problem: reading?.isStale(now: .now) != false),
            Fact(id: "Bu uygulamaya ulaştığı an", value: live.arrivedAt.map { formatClock($0) } ?? unknown),
            Fact(id: "Sensör uygulamasının kendi alarmı", value: unknown),
        ]
    }
}

private enum AlertCenter {
    static func schedule() async -> Bool {
        let center = UNUserNotificationCenter.current()
        guard await center.notificationSettings().authorizationStatus == .authorized else { return false }
        center.removeDeliveredNotifications(withIdentifiers: [AlertCheck.id])
        let content = UNMutableNotificationContent()
        content.title = "Deneme bildirimi"
        content.body = "Bu bir denemedir. Uygulamayı açıp nasıl fark ettiğinizi yazın."
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: AlertTrial.wait, repeats: false)
        return (try? await center.add(UNNotificationRequest(identifier: AlertCheck.id, content: content, trigger: trigger))) != nil
    }

    static func read() async -> (allowed: Bool, facts: [Fact]) {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        let status = settings.authorizationStatus
        guard status != .notDetermined else {
            return (true, [Fact(id: "Bildirim izni", value: "Henüz sorulmadı", problem: true)])
        }
        let allowed = status != .denied
        return (allowed, [
            Fact(id: "Bildirim izni", value: allowed ? "Açık" : "Kapalı", problem: !allowed),
            fact("Bildirim sesi", settings.soundSetting, off: "Kapalı"),
            fact("Kilit ekranında gösterme", settings.lockScreenSetting, off: "Kapalı"),
            settings.scheduledDeliverySetting == .enabled
                ? Fact(id: "Zamanlanmış özet", value: "Açık; bildirim gecikebilir", problem: true)
                : Fact(id: "Zamanlanmış özet", value: settings.scheduledDeliverySetting == .disabled ? "Kapalı" : unknown),
        ])
    }

    private static func fact(_ name: String, _ setting: UNNotificationSetting, off: String) -> Fact {
        switch setting {
        case .enabled: Fact(id: name, value: "Açık")
        case .disabled: Fact(id: name, value: off, problem: true)
        default: Fact(id: name, value: unknown)
        }
    }
}

struct AlertCheckCard: View {
    private let check = AlertCheck.shared
    @State private var now = Date.now
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL

    private struct Key: Equatable { let trial: AlertTrial?; let active: Bool }

    init() {}

    var body: some View {
        let result = check.result(now)
        VStack(alignment: .leading, spacing: 10) {
            Text("Uyarıyı alabildim mi?").sectionTitle()
            if result.state == .passed { Text(result.text).type(.body) } else { Notice { WarningText(result.text) } }
            if result.state == .ask {
                ForEach(Heard.allCases, id: \.self) { heard in
                    Button(heard.label) { check.answer(heard) }.buttonStyle(SecondaryButtonStyle())
                }
            }
            if let trial = check.trial { muted("Son deneme: \(formatDate(turkeyDay(trial.startedAt))) \(formatClock(trial.startedAt))") }
            ForEach(check.facts) { CareRow(title: $0.id, about: "", status: $0.value, urgent: $0.problem) }
            if !check.allowed {
                Button("Bildirim ayarlarını aç") { if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) } }
                    .buttonStyle(SecondaryButtonStyle())
            } else if result.state != .waiting {
                Button(result.state == .never ? "Denemeyi başlat" : "Yeniden dene") {
                    Task {
                        await check.start()
                        now = .now
                    }
                }
                .buttonStyle(SecondaryButtonStyle())
            }
            muted("Düğmeye basınca telefonu kilitleyin; \(Int(AlertTrial.wait)) saniye sonra örnek bildirim gelir. Deneme yalnız bakım hatırlatmalarının yolunu kapsar. iPhone'da bu uygulama düşük şeker alarmı vermez; sensörün kendi alarmını açık bırakın. En az ayda bir, yazılım güncellemesinden ve kulaklık bağladıktan sonra yineleyin.")
        }
        .card()
        // Uygulama öne gelince ve denemenin süresi dolunca sonuç yeniden okunur.
        .task(id: Key(trial: check.trial, active: scenePhase == .active)) {
            guard scenePhase == .active else { return }
            now = .now
            await check.refresh()
            while !Task.isCancelled, check.result(now).state == .waiting {
                try? await Task.sleep(for: .seconds(1))
                now = .now
            }
        }
    }
}
