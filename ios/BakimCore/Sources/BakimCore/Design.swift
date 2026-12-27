import Foundation
import Observation

/// Uygulamanın üç görünümü. Yalnız rengi, yazı tipini ve yerleşimi değiştirir; hesap, uyarı ve adımlar her görünümde aynıdır.
public enum Design: String, CaseIterable, Codable, Sendable, Identifiable {
    /// Gün bir manzara: eğri arazi, altında zemin.
    case ufuk
    /// Gün bir saat kadranı.
    case kadran
    /// Renkli bloklar ve damla karakteri.
    case damla

    public var id: String { rawValue }

    public static let standard = Design.ufuk

    /// Görünümden renk okuyan her ekran, seçim değişince kendiliğinden yeniden çizilir (dil ile aynı yöntem).
    private final class Reader: Observable { var design: Void { () } }
    nonisolated(unsafe) private static let reader = Reader()
    private static let registrar = ObservationRegistrar()
    private static let lock = NSLock()
    nonisolated(unsafe) private static var stored = standard

    public static var current: Design {
        registrar.access(reader, keyPath: \.design)
        return lock.withLock { stored }
    }

    public static func use(_ design: Design) {
        registrar.withMutation(of: reader, keyPath: \.design) { lock.withLock { stored = design } }
    }

    /// Kaydı bilinmeyen (daha yeni sürümden kalan) seçimde varsayılana döner.
    public static func named(_ name: String?) -> Design { name.flatMap(Design.init(rawValue:)) ?? standard }

    /// Ürün adı; çevrilmez.
    public var name: String {
        switch self {
        case .ufuk: "Ufuk"
        case .kadran: "Kadran"
        case .damla: "Damla"
        }
    }

    public var about: String {
        switch self {
        case .ufuk: tr("Günün bir manzara gibi görünür: eğri arazidir, üstünde güneş veya ay durur.")
        case .kadran: tr("Günün 24 saatlik bir kadranda döner; sık kullanılan kayıtlar tek dokunuştadır.")
        case .damla: tr("Renkli bloklar ve kısa cümleler; Damla karakteri durumu anlatır.")
        }
    }

    public func shade(_ name: ColorName) -> Shade { Self.tables[self]![name]! }

    /// Köşe yarıçapları.
    public struct Radius: Equatable, Sendable {
        public let card, row, button, control, icon: Double
    }

    public var radius: Radius {
        switch self {
        case .ufuk: Radius(card: 26, row: 24, button: 28, control: 20, icon: 18)
        case .kadran: Radius(card: 14, row: 14, button: 12, control: 11, icon: 10)
        case .damla: Radius(card: 32, row: 26, button: 26, control: 20, icon: 14)
        }
    }

    public enum FontWeight: String, Sendable { case regular = "Regular", semibold = "SemiBold", bold = "Bold" }

    /// Yazı tipinin PostScript adı; dosyalar design/fonts içindedir.
    public func font(_ weight: FontWeight) -> String {
        switch self {
        case .ufuk: "BricolageGrotesque-\(weight.rawValue)"
        case .kadran: "SofiaSans-\(weight.rawValue)"
        case .damla: "Baloo2-\(weight.rawValue)"
        }
    }

    /// Büyük sayıların yazı tipi.
    public var numberFont: String { self == .kadran ? "SofiaSansExtraCondensed-Bold" : font(.bold) }
}

public enum ColorName: String, CaseIterable, Sendable {
    case background, surface, text, textMuted, line, accent, onAccent, accentSoft, glucose, glucoseBand
    case insulin, insulinBasal, insulinSoft, meal, mealSoft, noticeBackground, noticeText, segmentTrack, segmentSelected
    case rangeVeryLow, rangeLow, rangeHigh, rangeVeryHigh
    case sky, onSky, onSkyMuted, ridge, ground, onGround, onGroundMuted, groundButton, sun, add, onAdd
    case chartHigh, chartHighEdge, chartLow, chartUrgent
    case curve, curveHigh, curveLow, curveUrgent, lowCard, lowDeep, onLow, staleCard, onStale
    case blockA, blockB, blockC, blockD, onBlockD
}

/// Bir rengin açık, koyu ve yüksek karşıtlık değerleri.
public struct Shade: Equatable, Sendable {
    public let light, dark, highLight, highDark: UInt32

    init(_ light: UInt32, _ dark: UInt32, high highLight: UInt32, _ highDark: UInt32) {
        (self.light, self.dark, self.highLight, self.highDark) = (light, dark, highLight, highDark)
    }

    public func value(dark isDark: Bool, high: Bool) -> UInt32 {
        isDark ? (high ? highDark : dark) : (high ? highLight : light)
    }
}
