import Foundation

// Şeker uyarılarının kuralları; Android'deki Alert.kt ile aynıdır.

/// Düşük türleri önem sırasıyladır. `again`: durum sürerken aynı veya daha önemsiz uyarının yeniden gelmesine kadar geçen süre.
public enum GlucoseAlertKind: String, Codable, CaseIterable, Sendable {
    /// 20 dakika içinde sınırın altına inecek gibi görünüyor.
    case falling
    case low
    case veryLow
    /// Seçilen süredir sınırın üstünde.
    case high
    /// Seçilen hızdan daha hızlı düşüyor ama düşük sınırına inmesi beklenmiyor.
    case dropping
    /// Seçilen hızdan daha hızlı yükseliyor.
    case rising

    /// Yüksek ve hızlı değişim uyarıları düşük uyarısının bildirimini örtmesin diye ayrıdır.
    public enum Group: String, CaseIterable, Sendable { case low = "dusuk-seker", high = "yuksek-seker", change = "hizli-degisim" }

    public var group: Group {
        switch self {
        case .falling, .low, .veryLow: .low
        case .high: .high
        case .dropping, .rising: .change
        }
    }

    var again: TimeInterval {
        switch self {
        case .falling: 30 * 60
        case .low: 15 * 60
        case .veryLow: 5 * 60
        case .high: 2 * 3600
        case .dropping, .rising: 3600
        }
    }

    /// Yüksek, hızlı değişim ve düşük uyarıları birbirini susturmaz.
    func covers(_ other: Self) -> Bool {
        guard group == .low, other.group == .low else { return self == other }
        return Self.allCases.firstIndex(of: self)! >= Self.allCases.firstIndex(of: other)!
    }
}

public struct GlucoseAlert: Equatable, Sendable {
    public let kind: GlucoseAlertKind
    public let title, text: String
}

/// Kişinin seçtiği sınırlar, mg/dL. `high` 0 ise yüksek uyarısı kapalıdır; `highMinutes` boyunca yüksek kalınca çalar, 0 ise beklemez.
/// `fast`: hızlı değişim uyarısının hızı, mg/dL/dakika; 0 ise kapalıdır.
public struct AlertSettings: Codable, Equatable, Sendable {
    public var low = 70
    public var high = 0
    public var highMinutes = 60
    public var fast = 0

    public init(low: Int = 70, high: Int = 0, highMinutes: Int = 60, fast: Int = 0) {
        self.low = low
        self.high = high
        self.highMinutes = highMinutes
        self.fast = fast
    }

    public static let lows = [65, 70, 80]
    public static let highs = [0, 200, 250, 300]
    public static let highWaits = [0, 30, 60, 120]
    /// Sensörlerin tek (2) ve çift (3) dik okunun başladığı hızlar.
    public static let fasts = [0, 2, 3]
}

/// Bu kadar süre yeni ölçüm okunamazsa uyarıların durduğu bildirilir.
public let silentAfter: TimeInterval = 30 * 60

/// Her türün yeniden gelebileceği an; uygulama kapanıp açılsa da saklanır.
public struct AlertHistory: Codable, Equatable, Sendable {
    private var quietUntil: [String: Date] = [:]

    public init() {}

    public func allows(_ kind: GlucoseAlertKind, _ now: Date) -> Bool {
        GlucoseAlertKind.allCases.allSatisfy { other in
            // Telefonun saati geri alındıysa uyarı, olabilecek en uzun süreden fazla susmaz.
            guard other.covers(kind), let until = quietUntil[other.rawValue] else { return true }
            return now >= until || until.timeIntervalSince(now) > max(30 * 60, other.again)
        }
    }

    public mutating func raised(_ kind: GlucoseAlertKind, _ now: Date) { quietUntil[kind.rawValue] = now.addingTimeInterval(kind.again) }

    /// Şeker verildi. 15 dakika sayacıyla iki bildirim birden gelmesin diye biraz daha uzun susar; çok düşük yine uyarır.
    public mutating func treated(_ now: Date) { quietUntil[GlucoseAlertKind.low.rawValue] = now.addingTimeInterval(20 * 60) }
}

private let veryLow = 54
private let lookAheadMinutes = 20.0
/// mg/dL/dakika. Bundan yavaş düşüş sensörün oynamasından ayrılamaz.
private let slowestFall = -0.5
/// Bunun altındayken hızlı yükselme uyarı değildir: düşük için verilen şeker etkisini gösteriyordur.
private let risingFrom = 140
/// Bundan uzun boşlukta şekerin yüksek kaldığı bilinemez.
private let highGap: TimeInterval = 16 * 60
/// mg/dL/dakika. Bundan hızlı düşerken yüksek uyarısı verilmez.
private let comingDown = -1.0

/// Son 20 dakikanın eğimi, mg/dL/dakika; en az üç ölçüm ve 9 dakika gerekir. `readings` eskiden yeniyedir.
func slope(_ readings: [GlucoseReading]) -> Double? {
    guard let last = readings.last else { return nil }
    let recent = readings.filter { $0.time > last.time.addingTimeInterval(-20 * 60) && (40...400).contains($0.mgdl) }
    guard recent.count >= 3, let first = recent.first, let end = recent.last else { return nil }
    let minutes = end.time.timeIntervalSince(first.time) / 60
    return minutes < 9 ? nil : Double(end.mgdl - first.mgdl) / minutes
}

/// Şu an uyarı gerektiren durum; yoksa nil. Güncel olmayan ölçümle uyarı verilmez. Ölçümler sırasız gelebilir.
public func glucoseAlert(_ readings: [GlucoseReading], _ settings: AlertSettings, now: Date) -> GlucoseAlert? {
    let ordered = readings.sorted { $0.time < $1.time }
    guard let last = ordered.last, !last.isStale(now: now) else { return nil }
    let at = tr("Ölçüm {0}", formatClock(last.time))
    if last.mgdl < veryLow {
        return GlucoseAlert(kind: .veryLow, title: tr("Çok düşük: {0}", last.valueText), text: tr("{0}. Hemen hızlı şeker verin, 15 dakika sonra yeniden ölçün.", at))
    }
    if last.mgdl < settings.low {
        return GlucoseAlert(kind: .low, title: tr("Şeker düşük: {0}", last.valueText), text: tr("{0}. Düşük şeker adımlarını uygulayın, 15 dakika sonra yeniden ölçün.", at))
    }
    if let high = highAlert(ordered, last, settings) { return high }
    // Eski ölçümden yön çıkarılmaz: şeker o arada dönmüş olabilir.
    let age = now.timeIntervalSince(last.time)
    guard age <= 10 * 60, age >= -60, let slope = slope(ordered) else { return nil }
    if slope <= slowestFall, Double(last.mgdl) + slope * lookAheadMinutes < Double(settings.low) {
        return GlucoseAlert(kind: .falling, title: tr("Şeker düşüyor: {0}", last.valueText),
                            text: tr("{0}. 20 dakika içinde {1} altına inebilir; hızlı şekeri hazırlayın.", at, settings.low))
    }
    guard settings.fast > 0 else { return nil }
    let speed = Int(abs(slope).rounded())
    if slope <= -Double(settings.fast) {
        return GlucoseAlert(kind: .dropping, title: tr("Şeker hızlı düşüyor: {0}", last.valueText),
                            text: tr("{0}. Dakikada yaklaşık {1} mg/dL düşüyor. Etkisi süren insülini kontrol edin, hızlı şeker yanınızda olsun.", at, speed))
    }
    if slope >= Double(settings.fast), last.mgdl >= risingFrom {
        return GlucoseAlert(kind: .rising, title: tr("Şeker hızlı yükseliyor: {0}", last.valueText),
                            text: tr("{0}. Dakikada yaklaşık {1} mg/dL yükseliyor. Yemek yendiyse insülinin verilip verilmediğine, yenmediyse sete bakın. Etkisi süren insülini hesaba katmadan ek doz vermeyin.", at, speed))
    }
    return nil
}

/// Son ölçüme kadar kesintisiz yüksek geçen süre, dakika; son ölçüm yüksek değilse nil. `ordered` zaman sırasındadır.
func highMinutes(_ ordered: [GlucoseReading], _ high: Int) -> Int? {
    guard let last = ordered.last, last.mgdl > high else { return nil }
    var first = last
    for reading in ordered.reversed() {
        if reading.mgdl <= high || first.time.timeIntervalSince(reading.time) > highGap { break }
        first = reading
    }
    return Int(last.time.timeIntervalSince(first.time) / 60)
}

private func highAlert(_ ordered: [GlucoseReading], _ last: GlucoseReading, _ settings: AlertSettings) -> GlucoseAlert? {
    // Ölçümler beş dakikada birdir; süre dolmasına bir ölçümden az kaldıysa dolmuş sayılır.
    guard settings.high > 0, let minutes = highMinutes(ordered, settings.high), minutes >= settings.highMinutes - 4,
          (slope(ordered) ?? 0) > comingDown else { return nil }
    let at = formatClock(last.time)
    if settings.highMinutes == 0 {
        return GlucoseAlert(kind: .high, title: tr("Şeker yüksek: {0}", last.valueText),
                            text: tr("Ölçüm {0}. Seçtiğiniz {1} sınırının üstünde. Yemekten sonra yükselmesi beklenir; etkisi süren insülini kontrol edin.", at, settings.high))
    }
    return GlucoseAlert(kind: .high, title: tr("Şeker uzun süredir yüksek: {0}", last.valueText),
                        text: tr("Ölçüm {0}. En az {1} dakikadır {2} üstünde. Seti ve etkisi süren insülini kontrol edin, keton ölçün.", at, minutes, settings.high))
}
