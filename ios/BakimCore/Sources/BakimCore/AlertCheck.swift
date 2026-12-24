import Foundation

/// Kişinin deneme uyarısı için verdiği yanıt; uygulama sesi kendisi duyamaz.
public enum Heard: String, Codable, CaseIterable, Sendable {
    case sound, vibration, seen, nothing

    public var label: String {
        switch self {
        case .sound: tr("Kilitliyken sesini duydum")
        case .vibration: tr("Yalnız titreşimi fark ettim")
        case .seen: tr("Yalnız ekranda gördüm")
        case .nothing: tr("Gelmedi")
        }
    }
}

/// Telefon kilitliyken yapılan bildirim denemesi. `system` ve `output` denemenin yapıldığı iOS sürümü ve ses çıkışıdır; değişince
/// deneme yinelenir. iPhone, bildirimin gösterildiğini kapalı uygulamaya bildirmez; bu yüzden sonucu yalnız kişinin yanıtı belirler.
public struct AlertTrial: Codable, Equatable, Sendable {
    public static let wait: TimeInterval = 15

    public let startedAt: Date
    public let system, output: String
    /// Bildirim, uygulama ekrandayken geldi.
    public var inApp = false
    public var heard: Heard?

    public init(startedAt: Date, system: String, output: String) {
        self.startedAt = startedAt
        self.system = system
        self.output = output
    }
}

public struct AlertResult: Equatable, Sendable {
    public enum State: Sendable { case never, waiting, ask, passed, failed, again }
    public let state: State
    public let text: String

    public init(_ state: State, _ text: String) {
        self.state = state
        self.text = text
    }
}

/// FDA, telefon uyarılarının en az ayda bir, sistem güncellemesinden ve kulaklık gibi aksesuar bağlandıktan sonra denenmesini önerir.
private let repeatAfter: TimeInterval = 30 * 86_400

/// Yalnız kişi, kilitli telefonda gelen denemenin sesini duyduğunu söylediyse ve o günden beri bir şey değişmediyse passed olur.
public func alertResult(_ trial: AlertTrial?, system: String, output: String, now: Date) -> AlertResult {
    guard let trial else { return AlertResult(.never, tr("Henüz denenmedi. Bildirimin gerçekten duyulduğu bilinmiyor.")) }
    let age = now.timeIntervalSince(trial.startedAt)
    if age < 0 { return AlertResult(.again, tr("Telefonun saati son denemeden sonra değişti. Yeniden deneyin.")) }
    if trial.inApp { return AlertResult(.again, tr("Bildirim uygulama açıkken geldi. Düğmeye basar basmaz telefonu kilitleyip yeniden deneyin.")) }
    switch trial.heard {
    case nil:
        return age < AlertTrial.wait + 3
            ? AlertResult(.waiting, tr("Telefonu şimdi kilitleyin. Deneme bildirimi birkaç saniye içinde gelecek."))
            : AlertResult(.ask, tr("Deneme bildiriminin zamanı geçti. Nasıl fark ettiniz?"))
    case .nothing: return AlertResult(.failed, tr("Son denemede bildirim fark edilmedi. Aşağıdaki ayarları kontrol edip yeniden deneyin."))
    case .seen: return AlertResult(.failed, tr("Son denemede ses duyulmadı. Sessiz düğmesini, zil sesini ve Odak ayarını kontrol edip yeniden deneyin."))
    case .sound, .vibration:
        if trial.system != system { return AlertResult(.again, tr("Telefonun yazılımı son denemeden sonra değişti. Yeniden deneyin.")) }
        if trial.output != output { return AlertResult(.again, tr("Son deneme başka ses çıkışıyla yapıldı ({0}). Şu an: {1}. Yeniden deneyin.", trial.output, output)) }
        if age >= repeatAfter { return AlertResult(.again, tr("Son denemenin üzerinden 30 gün geçti. Yeniden deneyin.")) }
        if trial.heard == .vibration {
            return AlertResult(.again, tr("Son denemede yalnız titreşim fark edildi. Uykuda uyandırmayabilir; sesi açıp yeniden deneyin."))
        }
        return AlertResult(.passed, tr("Son denemede sesi duyduğunuzu yazdınız. Bu yalnız o deneme için geçerlidir; her bildirimin duyulacağını garanti etmez."))
    }
}
