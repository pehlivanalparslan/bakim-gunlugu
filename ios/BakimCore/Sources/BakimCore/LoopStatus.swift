import Foundation

// Loop'un (veya AndroidAPS, Trio gibi OpenAPS türevlerinin) kaynağa yazdığı durum. Yalnız okunur ve gösterilir: pompaya komut
// gönderilmez, buradaki sayılardan doz hesaplanmaz ve doz hesabına girmez. Android'deki karşılığı: LoopStatus.kt.

public protocol LoopStatusSource: GlucoseSource {
    func loopStatus(now: Date) async throws -> LoopStatus
}

public struct LoopStatus: Equatable, Sendable {
    public struct Reported: Equatable, Sendable {
        public let value: Double
        public let time: Date

        public func isStale(now: Date) -> Bool { now.timeIntervalSince(time) > LoopStatus.limit }
    }

    /// `values`: `start` anından başlayarak 5 dakikada bir, mg/dL.
    public struct Predicted: Equatable, Sendable {
        public let start: Date
        public let values: [Double]
    }

    static let limit: TimeInterval = 15 * 60
    static let lookback: TimeInterval = 24 * 3600
    static let changeLookback: TimeInterval = 30 * 24 * 3600

    /// Son başarılı çalışma; okunan kayıtlarda yoksa nil.
    public let lastRun: Date?
    /// Son başarılı çalışmadan sonra hata yazılmış.
    public let failedSince: Bool
    /// Etkisi süren insülin ve karbonhidrat: sistemin kendi hesabı.
    public let insulin: Reported?
    public let carbs: Reported?
    /// Son 30 gündeki son değişim kaydı.
    public let sensorAt: Date?
    public let setAt: Date?
    /// Loop'un son çalışmasındaki kendi tahmini. OpenAPS türevleri birkaç ayrı eğri yazar; onlar okunmaz.
    public var predicted: Predicted?

    /// Loop 5 dakikada bir çalışır; LoopDocs'ta da 15 dakika tamamlanmayan döngü "kırmızı"dır. Hepsi hatalıysa da durmuştur.
    public func stopped(now: Date) -> Bool {
        lastRun.map { now.timeIntervalSince($0) > Self.limit } ?? failedSince
    }
}

/// "3 gün 4 saat"
public func formatDays(from: Date, now: Date) -> String {
    let hours = max(0, Int(now.timeIntervalSince(from) / 3600))
    return hours < 24 ? tr("{0} saat", hours) : tr("{0} gün {1} saat", hours / 24, hours % 24)
}

private typealias Record = [String: Any]

private extension [String: Any] {
    func part(_ key: String) -> Record? { self[key] as? Record }
    func text(_ key: String) -> String? { (self[key] as? String).flatMap { $0.isEmpty ? nil : $0 } }
    /// Bazı uygulamalar sayıyı metin olarak yazar.
    func number(_ key: String) -> Double? {
        let value = (self[key] as? NSNumber)?.doubleValue ?? text(key).flatMap(Double.init)
        return value.flatMap { $0.isFinite ? $0 : nil }
    }
    func time(_ key: String) -> Date? { text(key).flatMap(parseISO) }
    func isFalse(_ key: String) -> Bool { (self[key] as? Bool) == false }
}

private func records(_ data: Data) throws -> [Record] {
    guard let list = (try? JSONSerialization.jsonObject(with: data)) as? [Record] else { throw SourceError.serviceChanged }
    return list
}

/// Alan adları Nightscout'un durum okuyucularıyla aynıdır. `statuses` ayrı sorguların yanıtlarıdır.
func parseLoopStatus(_ statuses: [Data], changes: Data, now: Date) throws -> LoopStatus {
    // Küçük saat farkına izin verilir; gelecekteki kayıt "az önce çalıştı" gibi görünmesin.
    let latest = now.addingTimeInterval(5 * 60)
    var runs: [Date] = [], failures: [Date] = []
    var insulin: [LoopStatus.Reported] = [], carbs: [LoopStatus.Reported] = []
    var predicted: LoopStatus.Predicted?
    func ran(_ time: Date, failed: Bool) {
        guard time <= latest else { return }
        if failed { failures.append(time) } else { runs.append(time) }
    }
    func note(_ list: inout [LoopStatus.Reported], _ value: Double?, _ time: Date?) {
        if let value, let time, time <= latest { list.append(.init(value: value, time: time)) }
    }
    for record in try statuses.flatMap(records) {
        let written = record.time("created_at")
        if let loop = record.part("loop"), let time = loop.time("timestamp") {
            let failed = loop.text("failureReason") != nil || loop.part("failureReason") != nil || loop.part("enacted")?.isFalse("received") == true
            ran(time, failed: failed)
            if !failed, let own = loop.part("predicted"), let start = own.time("startDate"), start <= latest, start > predicted?.start ?? .distantPast,
               let values = own["values"] as? [NSNumber] {
                predicted = .init(start: start, values: values.map(\.doubleValue))
            }
            if let iob = loop.part("iob") { note(&insulin, iob.number("iob"), iob.time("timestamp") ?? time) }
            if let cob = loop.part("cob") { note(&carbs, cob.number("cob"), cob.time("timestamp") ?? time) }
        }
        if let openaps = record.part("openaps") {
            for name in ["suggested", "enacted"] {
                guard let block = openaps.part(name), let time = block.time("timestamp") ?? written else { continue }
                // Uygulanamayan öneri sistemin çalıştığını değil, hata verdiğini gösterir.
                ran(time, failed: name == "enacted" && (block.isFalse("received") || block.isFalse("recieved")))
                note(&carbs, block.number("COB"), time)
            }
            if let iob = (openaps["iob"] as? [Any])?.first as? Record ?? openaps.part("iob") {
                note(&insulin, iob.number("iob"), iob.time("timestamp") ?? iob.time("time") ?? written)
            }
        }
    }
    let events = try records(changes).filter { !$0.isFalse("isValid") }
    func last(_ types: String...) -> Date? {
        events.filter { types.contains($0.text("eventType") ?? "") }.compactMap { $0.time("created_at") }.filter { $0 <= latest }.max()
    }
    let lastRun = runs.max()
    return LoopStatus(lastRun: lastRun, failedSince: failures.contains { $0 > lastRun ?? .distantPast },
                      insulin: insulin.max { $0.time < $1.time }, carbs: carbs.max { $0.time < $1.time },
                      sensorAt: last("Sensor Start", "Sensor Change"), setAt: last("Site Change"), predicted: predicted)
}
