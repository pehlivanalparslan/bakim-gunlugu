import Foundation

/// "23:30" gibi, alışılmış uyku ve uyanma saati.
public struct SleepHours: Codable, Equatable, Sendable {
    public let sleepAt, wakeAt: String

    public init(sleepAt: String, wakeAt: String) {
        self.sleepAt = sleepAt
        self.wakeAt = wakeAt
    }
}

/// "9 saat 5 dakika"
public func formatLength(_ minutes: Int) -> String {
    let (hours, rest) = minutes.quotientAndRemainder(dividingBy: 60)
    return [hours > 0 ? tr("{0} saat", hours) : nil, rest > 0 || hours == 0 ? tr("{0} dakika", rest) : nil].compactMap { $0 }.joined(separator: " ")
}

/// contract/openapi.yaml, SleepReport. Dönemleri ve metinleri sunucu hazırlar.
public struct SleepReport: Decodable, Sendable {
    public struct Group: Decodable, Sendable {
        public let code, title: String
        public let measuredMinutes: Int
        public var averageMgDl: Int?
        public var belowPercent, inRangePercent, abovePercent: Double?

        public var text: String {
            guard averageMgDl != nil, let belowPercent, let inRangePercent, let abovePercent else { return tr("Ölçüm yok") }
            return tr("Hedefte {0}, altında {1}, üstünde {2}", formatPercent(inRangePercent), formatPercent(belowPercent), formatPercent(abovePercent))
        }
        public var about: String? { averageMgDl.map { tr("Ortalama {0} mg/dL, {1} ölçüm", $0, formatLength(measuredMinutes)) } }
    }
    /// recordId yalnız elle yazılan uykuda vardır.
    public struct Sleep: Decodable, Sendable {
        public let recordId: String?
        public let start, end: String
        public let measuredMinutes: Int
        public let lowestMgDl: Int?
        public let lowMinutes: Int

        public var title: String { "\(formatDateTime(start)) – \(formatTime(end))" }
        public var text: String {
            guard let lowestMgDl else { return tr("Bu uykuda ölçüm yok") }
            return tr("En düşük {0} mg/dL{1}", lowestMgDl, (lowMinutes > 0 ? tr(", {0} 70 altında", formatLength(lowMinutes)) : ""))
        }
    }

    public let days: Int
    public let from, to, now: String
    public let target: Target
    public let usual: SleepHours?
    public let groups: [Group]
    public let sleeps: [Sleep]
    public let notes: [String]
}

/// contract/openapi.yaml, VisitSummary. Seçilmeyen soru ve not sunucudan gelmez.
public struct VisitSummary: Decodable, Sendable {
    public struct Section: Decodable, Sendable { public let title: String; public let lines: [String] }

    public let days: Int
    public let from, to, now: String
    public let name: String?
    public let questions: [String]
    public let sections: [Section]

    /// Kişinin kendi seçtiği uygulamayla paylaşacağı düz metin.
    public var shareText: String {
        var lines = [tr("Randevu özeti: {0} – {1}", formatDate(from), formatDate(to))]
        if let name { lines.append(name) }
        if !questions.isEmpty { lines += ["", tr("Sorularım")] + questions.enumerated().map { "\($0 + 1). \($1)" } }
        for section in sections { lines += ["", section.title] + section.lines.map { "• \($0)" } }
        return (lines + ["", tr("Kayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir.")]).joined(separator: "\n")
    }
}
