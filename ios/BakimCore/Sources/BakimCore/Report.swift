import Foundation

/// Rapor dönemleri: gün sayısı ve adı.
public var reportPeriods: [(value: Int, title: String)] { [(7, tr("7 gün")), (14, tr("14 gün")), (30, tr("30 gün")), (90, tr("3 ay"))] }

/// Bundan az ölçülen dönemin özeti yanıltabilir.
public let enoughCoverage = 70.0

public struct Target: Codable, Equatable, Sendable {
    public let lowMgDl: Int
    public let highMgDl: Int
    public let goalPercent: Int

    public init(lowMgDl: Int, highMgDl: Int, goalPercent: Int) {
        self.lowMgDl = lowMgDl
        self.highMgDl = highMgDl
        self.goalPercent = goalPercent
    }
}

public struct Band: Decodable, Sendable {
    public let code: String
    public let fromMgDl: Int?
    public let toMgDl: Int?
    public let minutes: Int
    public let percent: Double

    public var title: String {
        switch code {
        case "VERY_LOW": tr("Çok düşük")
        case "LOW": tr("Düşük")
        case "IN_RANGE": tr("Hedef aralıkta")
        case "HIGH": tr("Yüksek")
        default: tr("Çok yüksek")
        }
    }

    public var limits: String {
        switch (fromMgDl, toMgDl) {
        case (nil, let to?): tr("{0} mg/dL altı", to + 1)
        case (let from?, nil): tr("{0} mg/dL üstü", from - 1)
        case (let from?, let to?): "\(from)–\(to) mg/dL"
        case (nil, nil): ""
        }
    }
}

public struct HourBand: Decodable, Equatable, Sendable {
    public let hour: Int
    public let p10: Int
    public let p25: Int
    public let median: Int
    public let p75: Int
    public let p90: Int
    public let days: Int
}

public struct ReportDay: Decodable, Equatable, Sendable {
    public let day: String
    public let measuredMinutes: Int
    public let belowPercent: Double?
    public let inRangePercent: Double?
    public let abovePercent: Double?
}

/// Ölçüm yoksa ilgili alan nil kalır; sıfır varsayılmaz.
public struct Report: Decodable, Sendable {
    public struct Previous: Decodable, Sendable { public let inRangePercent: Double; public let coveragePercent: Double }
    public struct Count: Decodable, Sendable { public let name: String; public let readings: Int }
    public struct Advice: Decodable, Sendable { public let kind: String; public let title: String; public let finding: String; public let action: String }

    public let days: Int
    public let from: String
    public let to: String
    public let now: String
    public let target: Target
    public let measuredMinutes: Int
    public let coveragePercent: Double
    public let daysWithData: Int
    public let bands: [Band]
    public let averageMgDl: Double?
    public let variationPercent: Double?
    /// Eski sunucuda yoktur.
    public let deviationMgDl: Double?
    public let lowEpisodes: Int?
    public let highEpisodes: Int?
    public let estimatedA1cPercent: Double?
    public let previous: Previous?
    public let hours: [HourBand]
    public let daily: [ReportDay]
    public let sources: [Count]
    public let adviceDays: Int
    public let advice: [Advice]

    public var inRange: Band? { bands.first { $0.code == "IN_RANGE" } }

    /// Önceki dönemle fark; karşılaştırılamıyorsa nil.
    public var changeText: String? {
        guard let inRange, let previous else { return nil }
        let change = ((inRange.percent - previous.inRangePercent) * 10).rounded() / 10
        if change == 0 { return tr("Önceki {0} güne göre değişmedi", days) }
        return change > 0 ? tr("Önceki {0} güne göre {1} puan arttı", days, formatNumber(change)) : tr("Önceki {0} güne göre {1} puan azaldı", days, formatNumber(-change))
    }

    public var sourcesText: String {
        sources.isEmpty ? tr("Bu dönemde sensör ölçümü yok") : sources.map { tr("{0}: {1} ölçüm", $0.name, $0.readings) }.joined(separator: "; ")
    }
}

/// Saatler; ölçümü olmayan saatte çizgi kesilsin diye bitişik parçalara ayrılır.
public func hourRuns(_ hours: [HourBand]) -> [[HourBand]] {
    hours.reduce(into: []) { runs, hour in
        if runs.last?.last?.hour == hour.hour - 1 { runs[runs.count - 1].append(hour) } else { runs.append([hour]) }
    }
}

public func formatPercent(_ n: Double) -> String { tr("%{0}", formatNumber(n)) }

/// Yüzdenin bir gündeki karşılığı.
public func perDay(_ percent: Double) -> String {
    let minutes = Int((percent / 100 * 1440).rounded())
    let parts = [minutes >= 60 ? tr("{0} saat", minutes / 60) : nil, minutes % 60 > 0 || minutes < 60 ? tr("{0} dakika", minutes % 60) : nil]
    return parts.compactMap { $0 }.joined(separator: " ")
}

/// "23 Aralık".
public func formatDayMonth(_ day: String) -> String { formatDateTime("\(day)T12:00:00+03:00").components(separatedBy: " ").prefix(2).joined(separator: " ") }

public func hourText(_ h: HourBand) -> String {
    let from = String(format: "%02d:00", h.hour), to = String(format: "%02d:00", h.hour + 1)
    return tr("{0}–{1}: tipik {2} mg/dL, sürenin yarısı {3}–{4}, yüzde 80'i {5}–{6} arasında ({7} gün)", from, to, h.median, h.p25, h.p75, h.p10, h.p90, h.days)
}

public func dayText(_ d: ReportDay) -> String {
    guard let inRange = d.inRangePercent else { return tr("{0}: ölçüm yok", formatDayMonth(d.day)) }
    return tr("{0}: aralıkta {1}, altında {2}, üstünde {3} ({4} ölçüldü)", formatDayMonth(d.day), formatPercent(inRange), formatPercent(d.belowPercent ?? 0), formatPercent(d.abovePercent ?? 0), perDay(Double(d.measuredMinutes) / 14.4))
}
