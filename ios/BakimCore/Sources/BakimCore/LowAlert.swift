import Foundation

// Düşük şeker uyarısının kuralları; Android'deki Alert.kt ile aynıdır.

/// Önem sırasıyla. `again`: durum sürerken aynı veya daha önemsiz uyarının yeniden gelmesine kadar geçen süre.
public enum LowAlertKind: String, Codable, CaseIterable, Comparable, Sendable {
    /// 20 dakika içinde sınırın altına inecek gibi görünüyor.
    case falling
    case low
    case veryLow

    var again: TimeInterval {
        switch self {
        case .falling: 30 * 60
        case .low: 15 * 60
        case .veryLow: 5 * 60
        }
    }

    public static func < (a: Self, b: Self) -> Bool { allCases.firstIndex(of: a)! < allCases.firstIndex(of: b)! }
}

public struct LowAlert: Equatable, Sendable {
    public let kind: LowAlertKind
    public let title, text: String
}

/// Kişinin seçebildiği düşük sınırları, mg/dL.
public let lowLimits = [65, 70, 80]
/// Bu kadar süre yeni ölçüm okunamazsa uyarıların durduğu bildirilir.
public let silentAfter: TimeInterval = 30 * 60

/// Her türün yeniden gelebileceği an; uygulama kapanıp açılsa da saklanır.
public struct LowAlertHistory: Codable, Equatable, Sendable {
    private var quietUntil: [String: Date] = [:]

    public init() {}

    public func allows(_ kind: LowAlertKind, _ now: Date) -> Bool {
        LowAlertKind.allCases.allSatisfy { other in
            // Telefonun saati geri alındıysa uyarı, olabilecek en uzun süreden fazla susmaz.
            guard other >= kind, let until = quietUntil[other.rawValue] else { return true }
            return now >= until || until.timeIntervalSince(now) > 30 * 60
        }
    }

    public mutating func raised(_ kind: LowAlertKind, _ now: Date) { quietUntil[kind.rawValue] = now.addingTimeInterval(kind.again) }

    /// Şeker verildi. 15 dakika sayacıyla iki bildirim birden gelmesin diye biraz daha uzun susar; çok düşük yine uyarır.
    public mutating func treated(_ now: Date) { quietUntil[LowAlertKind.low.rawValue] = now.addingTimeInterval(20 * 60) }
}

private let veryLow = 54
private let lookAheadMinutes = 20.0
/// mg/dL/dakika. Bundan yavaş düşüş sensörün oynamasından ayrılamaz.
private let slowestFall = -0.5

/// Son 20 dakikanın eğimi, mg/dL/dakika; en az üç ölçüm ve 9 dakika gerekir. `readings` eskiden yeniyedir.
func slope(_ readings: [GlucoseReading]) -> Double? {
    guard let last = readings.last else { return nil }
    let recent = readings.filter { $0.time > last.time.addingTimeInterval(-20 * 60) && (40...400).contains($0.mgdl) }
    guard recent.count >= 3, let first = recent.first, let end = recent.last else { return nil }
    let minutes = end.time.timeIntervalSince(first.time) / 60
    return minutes < 9 ? nil : Double(end.mgdl - first.mgdl) / minutes
}

/// Şu an uyarı gerektiren durum; yoksa nil. Güncel olmayan ölçümle uyarı verilmez. Ölçümler sırasız gelebilir.
public func lowAlert(_ readings: [GlucoseReading], limit: Int, now: Date) -> LowAlert? {
    let ordered = readings.sorted { $0.time < $1.time }
    guard let last = ordered.last, !last.isStale(now: now) else { return nil }
    let at = tr("Ölçüm {0}", formatClock(last.time))
    if last.mgdl < veryLow {
        return LowAlert(kind: .veryLow, title: tr("Çok düşük: {0}", last.valueText), text: tr("{0}. Hemen hızlı şeker verin, 15 dakika sonra yeniden ölçün.", at))
    }
    if last.mgdl < limit {
        return LowAlert(kind: .low, title: tr("Şeker düşük: {0}", last.valueText), text: tr("{0}. Düşük şeker adımlarını uygulayın, 15 dakika sonra yeniden ölçün.", at))
    }
    // Eski ölçümden yön çıkarılmaz: şeker o arada dönmüş olabilir.
    let age = now.timeIntervalSince(last.time)
    guard age <= 10 * 60, age >= -60, let slope = slope(ordered), slope <= slowestFall,
          Double(last.mgdl) + slope * lookAheadMinutes < Double(limit) else { return nil }
    return LowAlert(kind: .falling, title: tr("Şeker düşüyor: {0}", last.valueText),
                    text: tr("{0}. 20 dakika içinde {1} altına inebilir; hızlı şekeri hazırlayın.", at, limit))
}
