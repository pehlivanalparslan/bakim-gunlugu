import Foundation

/// Canlı etkinliğin (kilit ekranı, Dynamic Island) değişen içeriği. Apple 4 KB sınırı koyar; geçmiş bu yüzden
/// kısaltılmış yazılır. Alan adları sunucudan gelecek bildirimle ortaktır.
public struct LiveState: Codable, Hashable, Sendable {
    public struct Dot: Codable, Hashable, Sendable {
        /// Son ölçümden kaç dakika önce.
        let ago: Int
        let mgdl: Int
    }

    /// Ölçüm anı, 1970'ten bu yana saniye.
    let time: Int
    let mgdl: Int
    let trend: GlucoseReading.Trend?
    let dots: [Dot]
    /// Loop'un bildirdiği IOB ve COB; sunucudan gelen içerikte yoktur.
    var insulin: Double?
    var carbs: Double?

    /// Grafikte görünen geçmiş.
    public static let historyMinutes = 180
    /// Dakikada bir ölçen kaynakta da içerik sınırı aşmasın.
    private static let maxDots = 60

    /// Ölçüm yoksa nil. `readings` eskiden yeniyedir.
    public init?(_ readings: [GlucoseReading]) {
        guard let last = readings.last else { return nil }
        time = Int(last.time.timeIntervalSince1970)
        mgdl = last.mgdl
        trend = last.trend
        let recent = readings.dropLast().map { Dot(ago: Int((last.time.timeIntervalSince($0.time) / 60).rounded()), mgdl: $0.mgdl) }
            .filter { (0...Self.historyMinutes).contains($0.ago) }
        let step = recent.count / Self.maxDots + 1
        dots = recent.enumerated().filter { (recent.count - 1 - $0.offset) % step == 0 }.map(\.element)
    }

    public var reading: GlucoseReading {
        GlucoseReading(time: Date(timeIntervalSince1970: TimeInterval(time)), mgdl: mgdl, trend: trend)
    }

    public var recent: [GlucoseReading] {
        dots.map { GlucoseReading(time: reading.time.addingTimeInterval(Double(-$0.ago) * 60), mgdl: $0.mgdl, trend: nil) } + [reading]
    }

    /// Loop'un sayıları ölçümle birlikte eskir; bu yüzden yalnız ölçüme yakın olanlar alınır.
    public mutating func add(_ loop: LoopStatus?, now: Date) {
        func near(_ reported: LoopStatus.Reported?) -> Double? {
            reported.flatMap { !$0.isStale(now: now) && $0.time > reading.time.addingTimeInterval(-10 * 60) ? $0.value : nil }
        }
        show(insulin: near(loop?.insulin), carbs: near(loop?.carbs))
    }

    public mutating func show(insulin: Double?, carbs: Double?) { (self.insulin, self.carbs) = (insulin, carbs) }

    /// "IOB 1,5 ünite · COB 20 g"; bilinmiyorsa nil.
    public var loopLine: String? {
        let parts = [insulin.map { tr("IOB {0} ünite", formatNumber($0)) }, carbs.map { tr("COB {0} g", formatNumber($0)) }].compactMap { $0 }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    /// Bu anda iOS görünümü kendiliğinden "Güncel değil"e çevirir.
    public var staleDate: Date { reading.time.addingTimeInterval(15 * 60 + 1) }
}

/// Canlı etkinlik için yapılacak iş.
public enum LiveAction: Equatable, Sendable {
    case none, start, update, restart, end

    /// iOS etkinliği 8 saat sonra bitirir ve yenisini yalnız uygulama öndeyken (veya bir kestirmeyle) başlatır.
    /// Bu yüzden uygulama her açıldığında bir saatten eski etkinlik yenilenir ve süre baştan başlar.
    public static func next(shown: Bool, state: LiveState?, current: LiveState?, startedAt: Date?, canStart: Bool, now: Date) -> LiveAction {
        guard shown, let state else { return startedAt == nil ? .none : .end }
        guard let startedAt else { return canStart ? .start : .none }
        if canStart, now.timeIntervalSince(startedAt) > 3600 { return .restart }
        return state == current ? .none : .update
    }
}

/// Uygulamanın Bluetooth ile yanında olduğunu anlayabildiği sensörler. Yalnız bağlantı kurulduğu an kullanılır;
/// sensörden değer okunmaz, sensöre komut yazılmaz. Pompalar bilerek listelenmez.
public enum NearbySensor: String, Codable, Sendable {
    case dexcom, libre

    public init?(name: String) {
        let name = name.uppercased()
        if ["DXCM", "DX01", "DX02"].contains(where: name.hasPrefix) { self = .dexcom }
        else if name.hasPrefix("ABBOTT") { self = .libre }
        else { return nil }
    }

    public var title: String {
        switch self {
        case .dexcom: "Dexcom (G7, ONE+)"
        case .libre: "FreeStyle Libre"
        }
    }
}

/// Sensör telefonu uyandırınca sorgulara kadar beklenen saniyeler. Ölçüm, sağlayıcının sunucusuna birkaç saniye
/// sonra düşer; iOS arka planda yaklaşık 30 saniye verir.
public let wakeWaits: [TimeInterval] = [3, 5, 8, 9]

/// Yeni ölçüm beklenmiyorsa uyanınca sorgu yapılmaz: bazı sensörler dakikada bir haber verir.
public func wakeDue(lastReading: Date?, lastTry: Date?, now: Date) -> Bool {
    if let lastTry, now.timeIntervalSince(lastTry) < 60 { return false }
    return lastReading.map { now.timeIntervalSince($0) >= 4 * 60 + 30 } ?? true
}
