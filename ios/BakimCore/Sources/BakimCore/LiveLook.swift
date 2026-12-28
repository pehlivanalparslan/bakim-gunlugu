import Foundation

// Canlı ekranın üst bölümünde üç tasarımın ortak bilgisi. Tasarımlar yalnız çizer; neyin yazıldığına burada karar verilir.

public enum LiveTone: Equatable, Sendable {
    case current, low, stale
    /// Gösterilecek ölçüm yok.
    case empty

    /// 70 mg/dL altı genel sınırdır; yüksek değer ayrı bir duruma geçmez.
    public init(_ reading: GlucoseReading?, now: Date) {
        guard let reading else { self = .empty; return }
        self = reading.isStale(now: now) ? .stale : reading.mgdl < generalRange.lowerBound ? .low : .current
    }
}

/// Değerin altındaki başlık. Eski ölçümde yön söylenmez.
public func liveTitle(_ reading: GlucoseReading, now: Date) -> String {
    switch LiveTone(reading, now: now) {
    case .stale: return tr("Güncel değil")
    case .low: return reading.trend.map { tr("Düşük, {0}", $0.spoken) } ?? tr("Düşük")
    case .current, .empty:
        let trend = reading.trend?.spoken ?? tr("yön bilinmiyor")
        return trend.prefix(1).uppercased(with: Language.locale) + trend.dropFirst()
    }
}

/// Eski ölçüm. Büyük yerde değer değil `liveTitle` yazar; bu satır onun altında küçük durur.
public func lastReadingText(_ reading: GlucoseReading) -> String {
    tr("Son: {0}, {1}", reading.valueText, formatClock(reading.time))
}

/// Üst bölümdeki eğrinin bir ölçümü.
public struct CurvePoint: Equatable, Sendable {
    /// Çizilen süre içindeki yer, 0...1; kadranda günün saati.
    public let x: Double
    public let value: Double
    /// Yalnız aynı parçadaki noktalar birleşir; boşluk doldurulmaz.
    public var segment: Int

    public init(x: Double, value: Double, segment: Int = 0) {
        (self.x, self.value, self.segment) = (x, value, segment)
    }
}

/// `hours` saatlik pencere `now` ile biter.
public func liveCurve(_ readings: [GlucoseReading], hours: Double, now: Date) -> [CurvePoint] {
    let start = now.addingTimeInterval(-hours * 3600)
    return points(readings.filter { $0.time >= start && $0.time <= now }) { $0.timeIntervalSince(start) / (hours * 3600) }
}

/// Kadran kendi üstüne binmesin diye son 22 saat çizilir.
public let dialHours = 22.0

public func dialCurve(_ readings: [GlucoseReading], now: Date, zone: TimeZone = .current) -> [CurvePoint] {
    points(readings.filter { $0.time >= now.addingTimeInterval(-dialHours * 3600) && $0.time <= now }) { time in
        let seconds = time.timeIntervalSince1970 + Double(zone.secondsFromGMT(for: time))
        return (seconds / 86_400).truncatingRemainder(dividingBy: 1)
    }
}

private func points(_ readings: [GlucoseReading], _ place: (Date) -> Double) -> [CurvePoint] {
    zip(readings, chartSegments(readings.map(\.time))).map { CurvePoint(x: place($0.time), value: Double($0.mgdl), segment: $1) }
}

/// Eğrinin altındaki saat başları ve yerleri.
public func liveHours(_ hours: Double, every step: Int, now: Date, zone: TimeZone = .current) -> [(x: Double, text: String)] {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = zone
    let start = now.addingTimeInterval(-hours * 3600)
    return chartHours(start...now, calendar: calendar).filter { calendar.component(.hour, from: $0) % step == 0 }
        .map { ($0.timeIntervalSince(start) / (hours * 3600), formatClock($0, timeZone: zone)) }
}

/// Bugünün günlükteki toplamları.
public struct LiveFact: Equatable, Sendable {
    public enum Kind: Sendable { case carbs, bolus }
    public let kind: Kind
    public let name: String
    public let value: String

    public init(kind: Kind, name: String, value: String) {
        (self.kind, self.name, self.value) = (kind, name, value)
    }
}

/// Yalnız kişisel günlükte açık olan bugün için; başka gün veya örnek veri canlı değerin yanına yazılmaz. Paylaşılmayan tür görünmez.
public func liveFacts(_ view: DayView?, personal: Bool, now: Date) -> [LiveFact] {
    guard personal, let view, view.day == view.today, view.day == turkeyDay(now) else { return [] }
    var facts: [LiveFact] = []
    if view.shares("meals"), let overview = view.overview, let meals = overview.meals {
        facts.append(LiveFact(kind: .carbs, name: tr("Karbonhidrat"), value: overview.carbs.map { "\($0) g" } ?? (meals > 0 ? tr("Bilinmiyor") : tr("Kayıt yok"))))
    }
    if view.shares("insulin") {
        facts.append(LiveFact(kind: .bolus, name: tr("Bolus"), value: view.summary.bolus.map { formatUnits($0) } ?? tr("Bilinmiyor")))
    }
    return facts
}
