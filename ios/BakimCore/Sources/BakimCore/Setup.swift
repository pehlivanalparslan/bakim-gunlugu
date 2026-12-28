import Foundation

/// İlk açılış rehberinin adımları; her biri geçilebilir.
public enum GuideStep: Int, CaseIterable, Sendable {
    case welcome, design, sensor, pump, phone, diary, done

    /// Karşılama ve özet sayılmaz: "Adım 2 / 5".
    public var number: Int? { self == .welcome || self == .done ? nil : rawValue }
    public static var count: Int { allCases.count - 2 }

    public var next: GuideStep { GuideStep(rawValue: rawValue + 1) ?? .done }
    public var previous: GuideStep? { GuideStep(rawValue: rawValue - 1) }
}

/// "Cihazlarım" ekranında ve rehberde bir bağlantının durumu.
public struct SetupLine: Equatable, Sendable {
    public enum State: Sendable { case missing, working, problem }

    public let state: State
    public let text: String

    public init(_ state: State, _ text: String) {
        self.state = state
        self.text = text
    }
}

public func sensorLine(_ vendor: Vendor?, last: GlucoseReading?, loaded: Bool, error: SourceError?, now: Date) -> SetupLine {
    guard let vendor else { return SetupLine(.missing, tr("Bağlı değil. Canlı şeker, kilit ekranı ve şeker uyarısı için gerekir.")) }
    if let error { return SetupLine(.problem, error.text(vendor)) }
    guard let last else {
        return loaded ? SetupLine(.problem, tr("Bağlı ama ölçüm gelmiyor. {0}", vendor.emptyNote)) : SetupLine(.working, tr("Bağlı. İlk ölçüm bekleniyor."))
    }
    let age = formatAge(last.ageMinutes(now: now))
    return last.isStale(now: now)
        ? SetupLine(.problem, tr("Son ölçüm {0}. Sensörün kendi uygulamasında değerin göründüğünü ve internetin açık olduğunu kontrol edin.", age))
        : SetupLine(.working, tr("Çalışıyor. Son ölçüm {0}.", age))
}

/// `vendor`, insülin kayıtlarını okuyabilen kaynaktır; yoksa nil. Geç gelen kaynakta son dozlar bilinmez.
/// `pen`: kişi kalem kullandığını söyledi; bağlanacak bir şey yoktur ve eksik sayılmaz.
public func pumpLine(_ vendor: Vendor?, log: InsulinLog?, readAt: Date?, error: SourceError?, pen: Bool = false, now: Date) -> SetupLine {
    guard let vendor else {
        if pen { return SetupLine(.working, tr("Elle giriş. Dozlarınızı günlükte \"+\" düğmesiyle yazın.")) }
        return SetupLine(.missing, tr("Bağlı değil. Dozlar kendiliğinden gelmez; elle yazılır."))
    }
    if let error { return SetupLine(.problem, error.text(vendor)) }
    guard let readAt else { return SetupLine(.working, tr("Dozlar {0} üzerinden gelecek. İlk okuma bekleniyor.", vendor.title)) }
    if let late = log?.lateText(vendor, now: now) { return SetupLine(.problem, late) }
    return SetupLine(.working, tr("Dozlar {0} üzerinden geliyor. Son okuma {1}.", vendor.title, formatAge(max(0, Int(now.timeIntervalSince(readAt) / 60)))))
}

/// Rehberin özetinde şeker uyarısı; açılmadan geçildiyse kapalı olduğu yazar.
public func alertLine(on: Bool, allowed: Bool, sensor: Bool) -> SetupLine {
    if !on { return SetupLine(.missing, tr("Kapalı. Şeker düşünce bildirim gelmez.")) }
    if !allowed { return SetupLine(.problem, tr("Bildirim izni kapalı; uyarı gelmez.")) }
    return SetupLine(.working, sensor ? tr("Açık. Şeker düşünce bildirim gelir.") : tr("Açık. Sensörü bağlayınca çalışır."))
}

extension DayModel {
    public var line: SetupLine {
        guard let login else { return SetupLine(.missing, tr("Bağlı değil. Kayıt eklemek, raporlar ve bakım hatırlatmaları için gerekir.")) }
        switch state {
        case .signedOut: return SetupLine(.problem, tr("Oturum kapalı. Kayıtları görmek için giriş yapın."))
        case .failed(let message): return SetupLine(.problem, message)
        default: return SetupLine(.working, tr("Bağlı: {0}", login.address))
        }
    }
}

/// Canlı ekranın başında yazan eksikler. Kişinin bilerek geçtiği günlük eksik sayılmaz.
public func setupGaps(sensor: Bool, lockScreenBlocked: Bool, alertsBlocked: Bool, diary: SetupLine, diarySkipped: Bool) -> [String] {
    var gaps: [String] = []
    if sensor, lockScreenBlocked { gaps.append(tr("Kilit ekranı izni kapalı.")) }
    if alertsBlocked { gaps.append(tr("Bildirim izni kapalı; şeker uyarısı gelmez.")) }
    if diary.state == .problem { gaps.append(tr("Günlüğe ulaşılamıyor; ölçümler kaydedilmiyor.")) }
    if diary.state == .missing, !diarySkipped { gaps.append(tr("Günlük bağlı değil; kayıt ve rapor yok.")) }
    return gaps
}
