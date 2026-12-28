import Foundation

/// Günün dört bölümü; saatler Türkiye saatidir.
public enum DayPart: Int, CaseIterable, Sendable {
    case night, morning, afternoon, evening

    public var name: String {
        switch self {
        case .night: tr("Gece")
        case .morning: tr("Sabah")
        case .afternoon: tr("Öğleden sonra")
        case .evening: tr("Akşam")
        }
    }

    public var hours: String { String(format: "%02d:00–%02d:00", rawValue * 6, rawValue * 6 + 6) }
}

/// Bir bölümün kayıtları ve o saatlerdeki sensör eğrisi.
public struct DayPartItems: Identifiable, Sendable {
    public let part: DayPart
    public let items: [Item]
    /// `x` bölümün içindeki yerdir, 0...1.
    public let curve: [CurvePoint]
    public var id: Int { part.rawValue }

    /// "72–212 mg/dL"; ölçüm yoksa nil.
    public var range: String? {
        guard let low = curve.map(\.value).min(), let high = curve.map(\.value).max() else { return nil }
        return low == high ? "\(Int(low)) mg/dL" : "\(Int(low))–\(Int(high)) mg/dL"
    }
}

/// Günün sensör eğrisi; `x` günün saatidir, 0...1.
public func dayCurve(_ view: DayView) -> [CurvePoint] {
    let start = date("\(view.day)T00:00:00+03:00")
    let readings = view.events.compactMap { event in event.type == "sensor" ? event.value.map { (time: date(event.effectiveAt), value: Double($0)) } : nil }
        .filter { (0..<86_400).contains($0.time.timeIntervalSince(start)) }
        .sorted { $0.time < $1.time }
    return zip(readings, chartSegments(readings.map(\.time))).map { CurvePoint(x: $0.time.timeIntervalSince(start) / 86_400, value: $0.value, segment: $1) }
}

/// Kayıtlar gün bölümlerine ayrılır, en yeni bölüm üsttedir ve bölüm içindeki sıra değişmez.
/// Kaydı olmayan bölüm, yalnız süzgeç şekeri de gösteriyorsa ve ölçümü varsa yazılır.
public func dayParts(_ view: DayView, _ items: [Item], _ filter: Filter) -> [DayPartItems] {
    let start = date("\(view.day)T00:00:00+03:00"), curve = dayCurve(view)
    func part(_ item: Item) -> Int {
        // Önceki günden süren doz ilk bölümde kalır.
        min(max(Int((date(item.events[0].effectiveAt).timeIntervalSince(start) / 21_600).rounded(.down)), 0), 3)
    }
    let grouped = Dictionary(grouping: items, by: part)
    return DayPart.allCases.reversed().compactMap { value in
        let index = value.rawValue
        let points = curve.filter { min(Int($0.x * 4), 3) == index }.map { CurvePoint(x: $0.x * 4 - Double(index), value: $0.value, segment: $0.segment) }
        let own = grouped[index] ?? []
        guard !own.isEmpty || (filter == .all || filter == .glucose) && !points.isEmpty else { return nil }
        return DayPartItems(part: value, items: own, curve: points)
    }
}

/// Aralık payları 100 parçaya bölünür; yuvarlama farkı en büyük kalanlara verilir. Payı olan aralık en az bir parçadır.
public func hundredShares(_ bands: [Band]) -> [String] {
    let shown = bands.filter { $0.percent > 0 }
    let sum = shown.reduce(0) { $0 + $1.percent }
    guard sum > 0 else { return [] }
    let exact = shown.map { $0.percent / sum * 100 }
    var counts = exact.map { max(1, Int($0)) }
    while counts.reduce(0, +) != 100 {
        let less = counts.reduce(0, +) < 100
        let gaps = zip(exact, counts).map { $0 - Double($1) }
        let index = less ? gaps.indices.max { gaps[$0] < gaps[$1] }! : counts.indices.max { counts[$0] < counts[$1] }!
        counts[index] += less ? 1 : -1
    }
    return zip(shown, counts).flatMap { Array(repeating: $0.code, count: $1) }
}
