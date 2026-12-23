import Foundation

// İnsülin yalnız okunur ve gösterilir. Toplam hesaplanmaz, doz önerilmez; tekilleştirme kuralı arka uçtadır.

/// İnsülin kaydı da verebilen kaynaklar bunu ayrıca uygular; uygulamayan kaynakta ekranda insülin bölümü olmaz.
public protocol InsulinSource: GlucoseSource {
    /// `from` ile `to` arasının kayıtları. Son 24 saat her seferinde baştan okunur; böylece kaynakta
    /// sonradan düzeltilen veya silinen kayıt burada da düzelir.
    func insulin(from: Date, to: Date) async throws -> InsulinLog
}

public struct InsulinLog: Equatable, Sendable {
    /// Yeniden eskiye.
    public let boluses: [Bolus]
    /// Geçici bazallar ve pompa durdurmaları, yeniden eskiye. Programlı (temel) bazal burada yoktur.
    public let basals: [Basal]
    /// Kaynak bütün kayıtları göndermedi veya bazıları okunamadı.
    public let incomplete: Bool
    /// İstenen aralık. Sınırdaki bazal için aralığın biraz dışından kayıt da bulunabilir.
    public let from: Date
    public let to: Date

    /// `now` anında süren geçici bazal veya pompa durdurması.
    public func currentBasal(now: Date) -> Basal? {
        basals.first { $0.start <= now && $0.end.map { $0 > now } ?? true }
    }
}

public struct Bolus: Equatable, Identifiable, Sendable {
    public let id: String
    public let time: Date
    /// Kaynağın bildirdiği miktar; nil "bilinmiyor" demektir, sıfır değildir.
    public let units: Double?
    /// İstenen miktar; kaynak ayrıca bildirdiyse.
    public let requested: Double?
    public let automatic: Bool
    /// Bir kısmı zamana yayılır; `units` tamamı olmayabilir.
    public let extended: Bool
    /// Kaydı Nightscout'a yazan uygulama.
    public let enteredBy: String?

    public var title: String { automatic ? "Otomatik bolus" : extended ? "Yayma bolus" : "Bolus" }

    public var amountText: String {
        var text = units.map { "\(formatNumber($0)) ünite" } ?? "Verilen miktar bilinmiyor"
        if let requested, requested != units { text += " (\(formatNumber(requested)) ünite istenmişti)" }
        if extended { text += " · yayılan kısım dahil olmayabilir" }
        return text
    }
}

public struct Basal: Equatable, Identifiable, Sendable {
    public enum Rate: Equatable, Sendable {
        case unitsPerHour(Double)
        /// Programlı bazala göre değişim; +50 yarı yarıya artış, -100 tamamen kapalı.
        case percent(Double)
        case suspended
        case unknown
    }

    public let id: String
    public let start: Date
    /// Planlanan bitiş veya yerine geçen kaydın başlangıcı. Yalnız pompa durdurmasında nil olabilir.
    public let end: Date?
    public let rate: Rate

    /// Hız, verilmiş miktar değildir; bu yüzden üniteye çevrilmez.
    public var rateText: String {
        switch rate {
        case .unitsPerHour(let rate): "\(formatNumber(rate)) ünite/saat"
        case .percent(let change): "programlı bazalın %\(formatNumber(100 + change)) kadarı"
        case .suspended: "Pompa durduruldu"
        case .unknown: "Hız bilinmiyor"
        }
    }
}
