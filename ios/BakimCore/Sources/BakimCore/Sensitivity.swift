/// contract/openapi.yaml, Sensitivity. Hesap ve metinler sunucudadır; `blocked` doluysa hiçbir şey hesaplanmamıştır.
public struct Sensitivity: Decodable, Sendable {
    /// 1 ünitenin düşürdüğü şeker. Aralık yoksa nedeni `text` içindedir.
    public struct Group: Decodable, Sendable {
        public let title: String
        public let records: Int
        public let lows: Int
        public let lowMgDl: Int?
        public let highMgDl: Int?
        public let currentMgDl: Double?
        public let text: String

        public var range: ClosedRange<Double>? {
            guard let lowMgDl, let highMgDl, lowMgDl <= highMgDl else { return nil }
            return Double(lowMgDl)...Double(highMgDl)
        }

        public var rangeText: String? {
            guard let lowMgDl, let highMgDl else { return nil }
            return tr("{0}–{1} mg/dL", lowMgDl, highMgDl)
        }
    }

    /// Birlikte görülen değişim; neden bildirmez.
    public struct Link: Decodable, Sendable {
        public let title: String
        public let text: String
        public let groups: [Group]
    }

    public let from: String
    public let to: String
    public let blocked: String?
    public let records: Int
    public let hours: [Group]
    public let periods: [Group]
    public let links: [Link]
    public let skipped: [DoseEstimate.Skipped]
    public let notes: [String]

    /// Bütün çubuklar aynı ölçekte çizilir ki karşılaştırılabilsin.
    public var scale: Double {
        let highest = (hours + periods + links.flatMap(\.groups)).compactMap { group in group.range.map { max($0.upperBound, group.currentMgDl ?? 0) } }.max()
        return highest.map { $0 * 1.05 } ?? 1
    }
}
