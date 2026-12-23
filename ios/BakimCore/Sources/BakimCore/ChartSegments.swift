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
