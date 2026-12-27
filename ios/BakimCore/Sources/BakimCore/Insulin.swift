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
    /// Geçici bazallar ve pompa durdurmaları, yeniden eskiye. Programlı (temel) bazal yalnız Glooko ve Tandem'den gelir.
    public let basals: [Basal]
    /// Kaynak bütün kayıtları göndermedi veya bazıları okunamadı.
    public let incomplete: Bool
    /// İstenen aralığın başı. Sınırdaki bazal için aralığın biraz dışından kayıt da bulunabilir.
    public let from: Date
    /// Kayıtların buraya kadar geldiği bilinir. Canlı kaynakta istenen aralığın sonudur; geç gelen kaynakta son kaydın
    /// anıdır ve `from` anından önce de olabilir. Sonrası "doz yok" değil, "bilinmiyor" demektir.
    public let to: Date

    /// Bundan geride kalan kaydın son dozları bilinmiyor sayılır; sunucu da aynı süreyi kullanır (PumpEvents).
    public func isLate(now: Date) -> Bool { now.timeIntervalSince(to) > 15 * 60 }

    /// Kayıtların geldiği son an, günüyle birlikte: geç gelen kaynakta dün veya daha eski olabilir.
    public var untilText: String { formatDayClock(to) }

    /// Kayıtlar geride kaldıysa ne zamana kadar bilindiği; değilse nil.
    public func lateText(_ vendor: Vendor, now: Date) -> String? {
        guard isLate(now: now) else { return nil }
        return to <= from ? tr("{0} son 24 saat için insülin kaydı vermedi. Verilen dozlar bilinmiyor; pompanın ekranına bakın.", vendor.title)
            : tr("Kayıtlar {0} zamanına kadar geldi. Sonraki dozlar bilinmiyor; pompanın ekranına bakın.", untilText)
    }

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
