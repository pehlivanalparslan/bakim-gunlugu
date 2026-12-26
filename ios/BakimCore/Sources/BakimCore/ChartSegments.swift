import Foundation

/// Her ölçümün hangi çizgi parçasında olduğunu verir; yalnız aynı parçadaki komşu noktalar birleştirilir.
/// Ölçümler arası, olağan aralığın iki katını biraz aşınca (5 dakikalık sensörde 11 dakika) çizgi kesilir,
/// eksik veri uydurulmaz. `times` eskiden yeniye sıralı olmalıdır.
public func chartSegments(_ times: [Date]) -> [Int] {
    let steps = zip(times.dropFirst(), times).map { $0.timeIntervalSince($1) }
    let typical = steps.isEmpty ? 0 : steps.sorted()[(steps.count - 1) / 2]
    let limit = max(11 * 60, typical * 2.2)
    var segment = 0
    return times.isEmpty ? [] : [0] + steps.map { step in
        if step > limit { segment += 1 }
        return segment
    }
}

/// `domain` içindeki saat başları.
public func chartHours(_ domain: ClosedRange<Date>, calendar: Calendar) -> [Date] {
    guard let first = calendar.dateInterval(of: .hour, for: domain.lowerBound)?.start else { return [] }
    return stride(from: first, through: domain.upperBound, by: 3600).filter { domain.contains($0) }
}

/// Grafikteki genel aralık. Kişisel hedef değildir; değerler buna göre yorumlanmaz.
public let generalRange = 70...180

/// Değer ekseni 50–250'dir; dışına çıkan ölçüm varsa kesilmesin diye 50'şer genişler.
public func chartValueRange(_ values: [Int]) -> ClosedRange<Int> {
    let low = values.min() ?? 50, high = values.max() ?? 250
    return (low < 50 ? 0 : 50)...max(250, (high + 49) / 50 * 50)
}

/// Grafikte işaretin yanında yazan miktar. Kenarda kesilen "10,8", "0,8" diye okunabilir;
/// bu yüzden yazı ancak bütünüyle görünüyorsa gösterilir.
public struct ChartLabel: Equatable, Identifiable, Sendable {
    public let id: String
    public let time: Date
    public let text: String
    /// true: işaretin sağında; false: solunda.
    public let trailing: Bool
    private let isHour: Bool

    /// Swift Charts saat yazısını çizginin sağına koyar: iPhone 17 Pro'da çizgiden 4 dakika sonra başlayıp 28. dakikada
    /// biter. En dar telefonda ve en büyük yazıda yaklaşık 41 dakika tutar.
    static let hourRoom: TimeInterval = 42 * 60

    /// Grafiğin altındaki saat yazısı.
    public init(hour: Date) {
        id = "saat-\(Int(hour.timeIntervalSince1970))"
        time = hour
        text = ""
        trailing = false
        isHour = true
    }

    /// Grafiğin başında soldaki, sonunda sağdaki yazı hiçbir kaydırmada sığmaz; orada öteki yana geçer.
    /// `fixed` ise (eşinin yanındaki olası kopya) yer değiştirmez.
    public init(id: String, time: Date, text: String, trailing: Bool, fixed: Bool = false, domain: ClosedRange<Date>) {
        self.id = id
        self.time = time
        self.text = text
        isHour = false
        let room = Self.room(text)
        self.trailing = fixed ? trailing
            : trailing ? domain.upperBound.timeIntervalSince(time) >= room : time.timeIntervalSince(domain.lowerBound) < room
    }

    /// Yazının grafikte kapladığı süre: 4 saatin en dar telefona sığdığı ölçekte, işaret payıyla.
    private static func room(_ text: String) -> TimeInterval { Double(12 + 7 * text.count) * 60 }

    public func fits(from start: Date, to end: Date) -> Bool {
        if isHour { return time >= start && time.addingTimeInterval(Self.hourRoom) <= end }
        let room = Self.room(text)
        return trailing ? time >= start && time.addingTimeInterval(room) <= end
            : time.addingTimeInterval(-room) >= start && time <= end
    }
}
