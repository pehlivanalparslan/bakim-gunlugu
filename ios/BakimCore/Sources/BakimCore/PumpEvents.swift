import Foundation

/// Kişisel günlüğe aktarılan insülin kayıtları (PUT /pump-events). Sunucuda [from, to) aralığındaki eski kayıtların
/// yerine geçer; tekilleştirme ve toplam kuralları orada uygulanır.
public struct PumpEvents: Encodable, Equatable, Sendable {
    public struct Source: Encodable, Equatable, Sendable {
        let kind: String
        let name: String
    }

    public struct Item: Encodable, Equatable, Sendable {
        let id: String
        let delivery: String
        let at: String
        var endsAt: String?
        var requestedUnits: Double?
        var deliveredUnits: Double?
        var rateUnitsPerHour: Double?
    }

    public let source: Source
    public let from: String
    public let to: String
    public let events: [Item]
}

extension InsulinLog {
    /// Liste eksikse veya aralığa henüz kayıt ulaşmadıysa nil döner: gönderilirse sunucudaki sağlam kayıtlar silinir.
    func forDiary(_ sourceName: String) -> PumpEvents? {
        guard !incomplete, to > from else { return nil }
        // Sunucunun göreceği yazıyla karşılaştırılır; yuvarlama sınırdaki kaydı aralığın dışına taşımasın.
        let range = iso(from)..<iso(to)
        func inRange(_ time: Date) -> Bool { range.contains(iso(time)) }
        // Sunucu bozuk bir değer yüzünden bütün listeyi geri çevirmesin; aşırı değer bilinmiyor sayılır.
        func plausible(_ value: Double?) -> Double? { value.flatMap { (0...100).contains($0) ? $0 : nil } }
        let doses = boluses.filter { inRange($0.time) }.map {
            PumpEvents.Item(id: $0.id, delivery: $0.automatic ? "microbolus" : "bolus", at: iso($0.time),
                            // Yayma bolusta kaynağın yazdığı miktarın ne kadarının verildiği bilinmez.
                            requestedUnits: plausible($0.extended ? $0.requested ?? $0.units : $0.requested),
                            deliveredUnits: plausible($0.extended ? nil : $0.units))
        }
        let rates = basals.filter { inRange($0.start) }.map { basal in
            let rate: Double? = switch basal.rate {
            case .unitsPerHour(let value): plausible(value)
            case .suspended: 0
            case .percent, .unknown: nil
            }
            let end = basal.end.flatMap { $0.timeIntervalSince(basal.start) <= 86_400 ? iso($0) : nil }
            return PumpEvents.Item(id: basal.id, delivery: "basal", at: iso(basal.start), endsAt: end, rateUnitsPerHour: rate)
        }
        return PumpEvents(source: .init(kind: "loop", name: sourceName), from: range.lowerBound, to: range.upperBound, events: doses + rates)
    }
}

/// Saniyeye yuvarlanmaz: aralığın son saniyesindeki kayıt aralığın dışında görünürdü.
private func iso(_ date: Date) -> String { date.formatted(Date.ISO8601FormatStyle(includingFractionalSeconds: true)) }
