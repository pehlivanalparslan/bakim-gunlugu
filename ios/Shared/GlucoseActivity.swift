import ActivityKit
import BakimCore
import Foundation

/// Canlı etkinlik: kilit ekranı, Dynamic Island, StandBy ve eşlenmiş Apple Watch'ta görünen değer.
struct GlucoseActivityAttributes: ActivityAttributes {
    typealias ContentState = LiveState

    /// Hesap birden çok kişiyi takip edebiliyorsa değerin kime ait olduğu.
    let person: String?
    let startedAt: Date
    /// Grafik yerine büyük değer; sunucunun başlattığı etkinlikte yoktur.
    var large: Bool?
}
