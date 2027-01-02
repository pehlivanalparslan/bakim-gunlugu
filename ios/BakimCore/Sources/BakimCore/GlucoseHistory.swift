#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation

/// Canlı grafiğin geçmişi. Kaynakların çoğu yalnız son 12–24 saati verir; daha eskisi telefonda biriktirilir. Yalnız grafikte
/// kullanılır: uyarılar, tahmin ve günlüğe yazma kaynağın verdiği ölçümlere bakar. Android'deki karşılığı: GlucoseHistory.kt.
public struct GlucoseHistory: Codable, Equatable, Sendable {
    private struct Kept: Codable, Equatable {
        /// Saniye.
        let at: Int
        let mgdl: Int
    }

    public static let span: TimeInterval = 48 * 3600

    /// Hangi hesabın ölçümleri olduğu; başka hesabın geçmişi gösterilmez.
    public let owner: String
    private var kept: [Kept] = []

    public init(owner: String) { self.owner = owner }

    public var readings: [GlucoseReading] { kept.map { GlucoseReading(time: Date(timeIntervalSince1970: Double($0.at)), mgdl: $0.mgdl, trend: nil) } }

    /// Kaynağın şimdi verdiği aralıkta yalnız onun ölçümleri geçerlidir: düzeltilen veya silinen ölçüm eski hâliyle kalmaz.
    public func adding(_ latest: [GlucoseReading], now: Date) -> GlucoseHistory {
        let new = latest.map { Kept(at: Int($0.time.timeIntervalSince1970.rounded(.down)), mgdl: $0.mgdl) }.sorted { $0.at < $1.at }
        guard let from = new.first?.at, let to = new.last?.at else { return self }
        let oldest = Int(now.timeIntervalSince1970 - Self.span)
        var next = self
        next.kept = (kept.filter { $0.at < from || $0.at > to } + new).filter { $0.at >= oldest }.sorted { $0.at < $1.at }
        return next
    }

    /// Hesap adı kayıtta açık yazmasın diye özeti tutulur.
    public static func owner(_ login: SourceLogin) -> String {
        SHA256.hash(data: Data("\(login.vendor)|\(login.account)|\(login.personId ?? "")".utf8)).map { String(format: "%02x", $0) }.joined()
    }
}

/// Grafiğin gösterdiği süre, saat: kaynağın verdiği kadar, telefonda daha eskisi varsa en çok 48.
public func chartHours(_ readings: [GlucoseReading], usual: Int, now: Date) -> Int {
    guard let oldest = readings.first?.time else { return usual }
    return min(max(Int((now.timeIntervalSince(oldest) / 3600).rounded(.up)), usual), Int(GlucoseHistory.span / 3600))
}
