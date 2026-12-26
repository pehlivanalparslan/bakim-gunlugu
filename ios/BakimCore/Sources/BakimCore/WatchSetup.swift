import Foundation

/// Telefondan saate giden kurulum. Saat bununla kaynağa kendisi bağlanır; telefon yanında olmasa da değer güncellenir.
public struct WatchSetup: Codable, Equatable, Sendable {
    /// nil: saatteki giriş silinir.
    public let source: SavedSource?
    public let language: String

    public init(_ saved: SavedSource?, language: String) {
        // Günlüğe aktarma seçimi saati ilgilendirmez.
        source = saved.map { saved in
            var copy = SavedSource(login: saved.login, last: saved.last)
            copy.rejected = saved.rejected
            copy.recent = saved.recent
            copy.name = saved.name
            return copy
        }
        self.language = language
    }

    /// Saat aynı kaynaktan daha yeni ölçüm okuduysa o kalır.
    public func merged(with current: SavedSource?) -> SavedSource? {
        guard var next = source else { return nil }
        if let current, current.login == next.login, let seen = current.last, seen.time > next.last?.time ?? .distantPast {
            next.last = seen
            next.recent = current.recent
        }
        return next
    }

    /// iOS, saati uyandırmaya günde 50 kez izin verir: 30 dakikada bir, ya da değer belirgin değişince veya 70–180 dışına çıkınca, içine girince.
    public static func worthWaking(_ next: GlucoseReading, after sent: GlucoseReading?) -> Bool {
        guard let sent else { return true }
        guard next.time > sent.time else { return false }
        return next.time.timeIntervalSince(sent.time) >= 30 * 60 || abs(next.mgdl - sent.mgdl) >= 25
            || generalRange.contains(next.mgdl) != generalRange.contains(sent.mgdl)
    }
}
