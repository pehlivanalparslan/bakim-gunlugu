import Foundation
import Observation

/// Ölçümün aralığa göre yeri. Renk, işaret ve ekran okuyucu metni yalnız buradan çıkar.
public enum GlucoseLevel: Equatable, Sendable {
    /// 70 mg/dL altı; kişinin alt sınırı daha düşük olsa da değişmez.
    case urgent
    case low, inRange, high

    /// Aralıktaki değer için ek söz yoktur.
    public var text: String? {
        switch self {
        case .urgent: tr("70 mg/dL altı")
        case .low: tr("Aralığın altı")
        case .high: tr("Aralığın üstü")
        case .inRange: nil
        }
    }
}

/// Grafiklerin aralığı: kişinin belirlediği hedef, belirlemediyse 70–180 genel aralığı. İki sınır da aralığa dahildir.
public struct GlucoseLimits: Equatable, Codable, Sendable {
    public static let urgent = generalRange.lowerBound
    public static let general = GlucoseLimits(nil)

    public let low, high: Int
    public let personal: Bool

    public init(_ target: Target?) {
        low = target?.lowMgDl ?? generalRange.lowerBound
        high = target?.highMgDl ?? generalRange.upperBound
        personal = target != nil
    }

    public func level(_ value: Double) -> GlucoseLevel {
        value < Double(Self.urgent) ? .urgent : value < Double(low) ? .low : value > Double(high) ? .high : .inRange
    }

    public func level(_ value: Int) -> GlucoseLevel { level(Double(value)) }

    /// Genel aralıkta alt sınır zaten 70'tir; "aralığın altı" ayrıca gösterilmez.
    public var levels: [GlucoseLevel] { low > Self.urgent ? [.high, .low, .urgent] : [.high, .urgent] }

    public var text: String { "\(low)–\(high) mg/dL" }

    /// Hangi aralığın kullanıldığı her grafiğin yanında yazar.
    public var note: String {
        personal ? tr("{0}–{1} mg/dL, belirlediğiniz hedef aralıktır.", low, high) : tr("70–180 mg/dL genel aralıktır, kişisel hedef değildir.")
    }

    // MARK: Canlı ekran ve bileşen

    /// Canlı ölçüm günlükten bağımsız okunur; aralığı, telefonda saklanan son günlük yanıtındandır. `Design.current` ile aynı yöntem.
    private final class Reader: Observable { var limits: Void { () } }
    nonisolated(unsafe) private static let reader = Reader()
    private static let registrar = ObservationRegistrar()
    private static let lock = NSLock()
    nonisolated(unsafe) private static var stored = general

    public static var current: GlucoseLimits {
        registrar.access(reader, keyPath: \.limits)
        return lock.withLock { stored }
    }

    public static func use(_ limits: GlucoseLimits) {
        registrar.withMutation(of: reader, keyPath: \.limits) { lock.withLock { stored = limits } }
    }
}

/// Değer ekseni her grafikte aynıdır. Dışındaki değer kenarda kalır; sayısı her zaman yanında yazar.
public let chartScale = 0...400
public let chartTicks = [0, 100, 200, 300, 400]

/// Eğrinin tek bir düzeyde kalan parçası.
public struct LevelPiece: Equatable, Sendable {
    public let level: GlucoseLevel
    public internal(set) var points: [CurvePoint]
}

/// Birleşik eğriyi sınırları kestiği yerden böler; komşu parçalar kesişme noktasını paylaşır. Boşluklar birleştirilmez, tek kalan ölçüm parça olmaz.
public func levelPieces(_ points: [CurvePoint], _ limits: GlucoseLimits) -> [LevelPiece] {
    let cuts = Set([GlucoseLimits.urgent, limits.low, limits.high]).map(Double.init)
    var pieces: [LevelPiece] = []
    for (a, b) in zip(points, points.dropFirst()) where a.segment == b.segment {
        func at(_ value: Double) -> CurvePoint {
            CurvePoint(x: a.x + (b.x - a.x) * (value - a.value) / (b.value - a.value), value: value, segment: a.segment)
        }
        let crossed = cuts.filter { min(a.value, b.value) < $0 && $0 < max(a.value, b.value) }.sorted { a.value < b.value ? $0 < $1 : $0 > $1 }
        let stops = [a] + crossed.map(at) + [b]
        for (from, to) in zip(stops, stops.dropFirst()) {
            let level = limits.level((from.value + to.value) / 2)
            if let last = pieces.last, last.level == level, last.points.last == from {
                pieces[pieces.count - 1].points.append(to)
            } else {
                pieces.append(LevelPiece(level: level, points: [from, to]))
            }
        }
    }
    return pieces
}
