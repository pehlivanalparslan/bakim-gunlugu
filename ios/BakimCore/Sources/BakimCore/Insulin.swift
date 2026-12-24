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

    public var title: String { automatic ? tr("Otomatik bolus") : extended ? tr("Yayma bolus") : tr("Bolus") }

    public var amountText: String {
        var text = units.map { tr("{0} ünite", formatNumber($0)) } ?? tr("Verilen miktar bilinmiyor")
        if let requested, requested != units { text += tr(" ({0} ünite istenmişti)", formatNumber(requested)) }
        if extended { text += tr(" · yayılan kısım dahil olmayabilir") }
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
        case .unitsPerHour(let rate): tr("{0} ünite/saat", formatNumber(rate))
        case .percent(let change): tr("programlı bazalın %{0} kadarı", formatNumber(100 + change))
        case .suspended: tr("Pompa durduruldu")
        case .unknown: tr("Hız bilinmiyor")
        }
    }
}
