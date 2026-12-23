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

/// Grafikteki genel aralık. Kişisel hedef değildir; değerler buna göre yorumlanmaz.
public let generalRange = 70...180

/// Değer ekseni 50–250'dir; dışına çıkan ölçüm varsa kesilmesin diye 50'şer genişler.
public func chartValueRange(_ values: [Int]) -> ClosedRange<Int> {
    let low = values.min() ?? 50, high = values.max() ?? 250
    return (low < 50 ? 0 : 50)...max(250, (high + 49) / 50 * 50)
}
