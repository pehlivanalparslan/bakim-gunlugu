import Foundation
import Observation

/// K/İ ve İDF'nin kayıtlardan tahmini. Kişi uygulamadıkça ayar değişmez. `blocked` doluysa hiçbir değer hesaplanmamıştır.
public struct DoseEstimate: Decodable, Sendable {
    /// offer: bir seferde uygulanabilecek değer; yoksa nedeni `text` içindedir.
    public struct Row: Decodable, Identifiable, Sendable {
        public let id: String
        public let title: String
        public let unit: String
        public let current: Double?
        public let value: Double?
        public let offer: Double?
        public let text: String
        public let records: [Used]

        /// Hiç uygun kaydı olmayan saat; ayrı kart yerine listede durur.
        public var isEmpty: Bool { value == nil && records.isEmpty }
        public func amount(_ value: Double) -> String { "\(formatNumber(value)) \(unit)" }

        public func line(_ used: Used) -> String {
            let parts = [formatDateTime(used.at), used.name, used.carbsG.map { "\(formatNumber($0)) g" }, formatUnits(used.units),
                         tr("şeker {0} → {1}", used.startMgDl, used.endMgDl)].compactMap { $0 }
            return parts.joined(separator: ", ") + (used.value.map { tr("; tek başına {0}", amount($0)) } ?? "")
        }
    }

    public struct Used: Decodable, Identifiable, Sendable {
        public let id: String
        public let at: String
        public let name: String?
        public let carbsG: Double?
        public let units: Double
        public let startMgDl: Int
        public let endMgDl: Int
        public let value: Double?
    }

    public struct Skipped: Decodable, Sendable {
        public let text: String
        public let count: Int
    }

    /// Ayar hiç girilmemişken formu dolduracak değerler; hesaplanamayan boştur.
    public struct Draft: Decodable, Sendable {
        public let from: String
        public let gramsPerUnit: Double?
        public let mgDlPerUnit: Double?
    }

    public struct Previous: Decodable, Sendable {
        public let at: String
        public let periods: [DoseSettings.Period]
    }

    public let days: Int
    public let blocked: String?
    public let rows: [Row]
    public let skipped: [Skipped]
    public let notes: [String]
    public let draft: [Draft]?
    public let previous: Previous?
}

/// Kişinin ekranda görüp seçtiği değişiklikler.
public struct DoseChanges: Encodable, Equatable, Sendable {
    public struct Change: Encodable, Equatable, Sendable {
        public let id: String
        public let from: Double
        public let to: Double
        /// Uygulamanın değil yapay zekanın önerdiği değer; sunucu sınırları yeniden denetler.
        public var ai: Bool?
    }

    public let changes: [Change]
}

@MainActor @Observable
public final class EstimateModel {
    /// Seçilen değeri kimin önerdiği.
    public enum Source: Sendable { case app, ai }

    public private(set) var estimate: DoseEstimate? {
        didSet {
            loads += 1
            ai.update(state: estimate.map { _ in "\(loads)" })
        }
    }
    public private(set) var chosen: [String: Source] = [:]
    /// Her yüklemede artar; yorum yalnız kendi sonucunun yanında durur.
    private var loads = 0
    public let ai: AiModel
    public private(set) var busy = false
    public private(set) var error: String?
    public private(set) var done: String?
    public let day: DayModel
    private let changed: (DoseSettings) -> Void

    public init(day: DayModel, changed: @escaping (DoseSettings) -> Void) {
        self.day = day
        self.changed = changed
        ai = AiModel(day: day) { try await $0.askAiEstimate(again: $1) }
        // Yeni yorumun değeri, önceki seçimle kendiliğinden uygulanmasın.
        ai.asking = { [weak self] in self?.dropAiChoices() }
    }

    public var editable: Bool { day.may("settings") }
    public var offers: [DoseEstimate.Row] { estimate?.rows.filter { $0.offer != nil && $0.current != nil } ?? [] }
    public var selected: [DoseChanges.Change] {
        offers.compactMap { row in
            guard let from = row.current, let offer = row.offer else { return nil }
            switch chosen[row.id] {
            case .app: return .init(id: row.id, from: from, to: offer)
            case .ai: return proposal(row).map { .init(id: row.id, from: $0.from, to: $0.to, ai: true) }
            case nil: return nil
            }
        }
    }

    /// Yalnız uygulamanın da değişiklik önerdiği satırda vardır.
    public func proposal(_ row: DoseEstimate.Row) -> AiAnswer.Proposal? {
        guard row.offer != nil else { return nil }
        return ai.answer?.proposals.first { $0.id == row.id && $0.from == row.current }
    }

    public func toggle(_ id: String, _ source: Source = .app) {
        guard !busy, editable else { return }
        chosen[id] = chosen[id] == source ? nil : source
    }

    private func dropAiChoices() { chosen = chosen.filter { $0.value == .app } }

    public func load() async {
        busy = true
        error = nil
        await reload()
        busy = false
    }

    public func apply() async {
        let changes = DoseChanges(changes: selected)
        guard !changes.changes.isEmpty else { return }
        await change(tr("Seçtiğiniz değerler doz ayarlarınıza yazıldı.")) { try await $0.applyEstimate(changes) }
    }

    public func restore() async { await change(tr("Önceki değerlere dönüldü.")) { try await $0.restoreRatios() } }

    private func change(_ message: String, _ work: @Sendable (any Diary) async throws -> DoseSettings) async {
        guard !busy else { return }
        busy = true
        error = nil
        done = nil
        do {
            changed(try await day.request(work))
            done = message
        } catch {
            self.error = (error as? DiaryError)?.message ?? tr("Uygulandığı doğrulanamadı. Yeniden deneyin.")
        }
        // Reddedildiyse de ekrandaki değerler eskimiştir.
        await reload()
        busy = false
    }

    private func reload() async {
        chosen = [:]
        do {
            estimate = try await day.request { try await $0.doseEstimate() }
        } catch {
            estimate = nil
            // Uygulama hatası varsa o görünür kalır.
            self.error = self.error ?? (error as? DiaryError)?.message ?? tr("Hesap alınamadı. Yeniden deneyin.")
        }
    }
}
