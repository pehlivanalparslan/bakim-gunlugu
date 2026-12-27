import AVFoundation
import BakimCore
import Observation
import OSLog
import UIKit

/// Uygulama ekranda değilken kaynağı okumayı sürdürür; kilit ekranı, Dynamic Island ve uyarılar kendiliğinden yenilenir. Sensöre bağlanmaz.
/// iOS arka plandaki uygulamayı durdurur; durdurmasın diye 5 saniyede bir milisaniyelik sessizlik çalınır. Ses kesintisiz çalınamaz:
/// iOS, arka planda ses çalan uygulamanın canlı etkinliği değiştirmesine izin vermez ve hata da bildirmez.
/// App Store bu yolu kabul etmeyebilir. project.yml içindeki BakimStayAwake ve "audio" satırları kaldırılınca tümüyle kapanır.
@MainActor @Observable
final class StayAwake {
    static let shared = StayAwake()
    static let available = Bundle.main.object(forInfoDictionaryKey: "BakimStayAwake") as? Bool == true
    private static let log = Logger(subsystem: "org.bakimgunlugu", category: "arka-plan")

    /// Kullanıcı kapatmadıkça açıktır.
    private(set) var on = StayAwake.available && !UserDefaults.standard.bool(forKey: "arka-plan-kapali")
    /// Arka planda kaynağın son başarıyla okunduğu an.
    private(set) var lastRead = UserDefaults.standard.object(forKey: "arka-plan-okuma") as? Date
    @ObservationIgnored private var work: Task<Void, Never>?
    @ObservationIgnored private var player: AVAudioPlayer?
    @ObservationIgnored private var extra = UIBackgroundTaskIdentifier.invalid

    private init() {
        let center = NotificationCenter.default
        // Telefon görüşmesi veya çalar saat sesi keser. Kesinti sürerken de yeniden denenir; bittiği haberi her zaman gelmez.
        center.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { _ in MainActor.assumeIsolated { StayAwake.shared.restart() } }
        center.addObserver(forName: AVAudioSession.mediaServicesWereResetNotification, object: nil, queue: .main) { _ in MainActor.assumeIsolated { StayAwake.shared.restart() } }
    }

    func turn(_ next: Bool) {
        on = next
        UserDefaults.standard.set(!next, forKey: "arka-plan-kapali")
    }

    /// Uygulama arka plana geçince ve iOS'un arka plan yenilemesinde çağrılır.
    func begin() {
        guard on, LiveModel.shared.signedIn else { return }
        guard work == nil else { return tick() }
        tick()
        work = Task {
            let sound = Task {
                while !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(5), tolerance: .milliseconds(500))
                    if !Task.isCancelled { tick() }
                }
            }
            await LiveModel.shared.poll {
                if LiveModel.shared.error == nil { self.read() }
                await Attentions.shared.check()
            }
            sound.cancel()
            // Giriş reddedildi veya bağlantı kesildi; okunacak bir şey yokken uyanık kalınmaz.
            if !Task.isCancelled { end() }
        }
    }

    /// Uygulama öne gelince ekran kendi okumasını yapar.
    func end() {
        work?.cancel()
        work = nil
        player?.stop()
        player = nil
        release()
    }

    private func read() {
        lastRead = .now
        UserDefaults.standard.set(Date.now, forKey: "arka-plan-okuma")
    }

    private func restart() {
        player = nil
        if work != nil { tick() }
    }

    private func tick() {
        if let player, player.isPlaying || player.play() { return release() }
        // Ses yokken iOS uygulamayı birkaç saniyede durdurur; yeniden denemek için kısa süre istenir.
        hold()
        do {
            // Başka uygulamanın müziği kesilmez.
            try AVAudioSession.sharedInstance().setCategory(.playback, options: .mixWithOthers)
            try AVAudioSession.sharedInstance().setActive(true)
            let new = try AVAudioPlayer(data: Self.silence)
            guard new.play() else { return }
            player = new
            release()
        } catch {
            player = nil
            Self.log.error("Sessiz ses başlatılamadı: \(String(describing: error), privacy: .public)")
        }
    }

    private func hold() {
        guard extra == .invalid else { return }
        extra = UIApplication.shared.beginBackgroundTask(withName: "arka-plan") { MainActor.assumeIsolated { StayAwake.shared.release() } }
    }

    private func release() {
        guard extra != .invalid else { return }
        UIApplication.shared.endBackgroundTask(extra)
        extra = .invalid
    }

    /// Bir milisaniyelik sessiz WAV: 8000 Hz, tek kanal, 16 bit.
    private static let silence: Data = {
        var file = Data()
        func add(_ value: UInt32, _ count: Int) { for n in 0..<count { file.append(UInt8(truncatingIfNeeded: value >> UInt32(8 * n))) } }
        let size: UInt32 = 16
        file.append(Data("RIFF".utf8))
        add(36 + size, 4)
        file.append(Data("WAVEfmt ".utf8))
        for (value, count) in [(16, 4), (1, 2), (1, 2), (8000, 4), (16000, 4), (2, 2), (16, 2)] as [(UInt32, Int)] { add(value, count) }
        file.append(Data("data".utf8))
        add(size, 4)
        return file + Data(count: Int(size))
    }()
}
