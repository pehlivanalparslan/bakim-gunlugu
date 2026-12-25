import Foundation

/// contract/openapi.yaml, CareTask. Durumlar, yapılabilecek işler ve metinler sunucudan gelir.
public struct CareTask: Decodable, Equatable, Identifiable, Sendable {
    public struct Stage: Decodable, Equatable, Sendable { public let code, name, state, text: String }
    public struct Candidate: Decodable, Equatable, Sendable {
        public let eventId, at: String
        public let units: Double
        public let source: String
        public let device: Bool
    }

    public let id: String
    public let version: Int
    public let kind, title: String
    public let note, dueAt: String?
    public let plannedUnits: Double?
    public let createdBy: String
    public let audience: [String]
    public let status, statusText: String
    public let late, closed: Bool?
    public let stages: [Stage]
    public let actions: [String]?
    public let candidates: [Candidate]?
    public let history: [HistoryLine]?

    public func can(_ action: String) -> Bool { actions?.contains(action) == true }
    public var isClosed: Bool { closed == true }
    public var taken: Bool { status == "taken" }
    /// Yeni bildirim öncekinin yerine geçer; nedeni istenir ve ilki geçmişte kalır.
    public var correcting: Bool { isClosed && status != "cancelled" || status == "review" }
}

public struct TaskPerson: Decodable, Equatable, Sendable { public let id, name: String }

public struct TasksView: Decodable, Equatable, Sendable {
    public let now: String
    public let people: [TaskPerson]
    public let tasks: [CareTask]
}

public struct TaskInput: Encodable, Equatable, Sendable {
    public let kind, title: String
    public let audience: [String]
    public var note, dueAt: String?
    public var plannedUnits: Decimal?
}

/// `version` ekrandaki görevin sürümüdür; arada başkası davrandıysa sunucu kabul etmez.
public struct TaskAction: Encodable, Equatable, Sendable {
    public let action: String
    public let version: Int
    public var outcome: String?
    public var units: Decimal?
    public var givenAt, note, reason, eventId: String?
    public var replace, separate: Bool?

    public init(_ action: String, _ task: CareTask, eventId: String? = nil, replace: Bool? = nil, separate: Bool? = nil) {
        self.action = action
        version = task.version
        self.eventId = eventId
        self.replace = replace
        self.separate = separate
    }
}

public enum TaskKind: String, CaseIterable, Sendable {
    case insulin, longInsulin, glucose, meal, other

    /// Formun ilk seçimi; uzun etkili, insülin seçilince ayrıca sorulur.
    public static let main = allCases.filter { $0 != .longInsulin }

    public var isInsulin: Bool { self == .insulin || self == .longInsulin }

    public var title: String {
        switch self {
        case .insulin: tr("İnsülin")
        case .longInsulin: tr("Uzun etkili insülin")
        case .glucose: tr("Şeker")
        case .meal: tr("Öğün")
        case .other: tr("Diğer")
        }
    }
}

public enum Outcome: String, CaseIterable, Sendable {
    case done, partial, notDone

    public var title: String {
        switch self {
        case .done: tr("Yapıldı")
        case .partial: tr("Kısmen")
        case .notDone: tr("Yapılmadı")
        }
    }
}

private func units(_ text: String) throws -> Decimal? {
    if text.trimmingCharacters(in: .whitespaces).isEmpty { return nil }
    guard let value = parseDecimal(text) else {
        throw InvalidEntry(message: tr("Miktarı sayı olarak yazın, örneğin 2,5. Bilmiyorsanız boş bırakın."))
    }
    return value
}

private func filled(_ text: String) -> String? {
    let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    return text.isEmpty ? nil : text
}

/// Yeni görev formu. `id` form açılınca bir kez üretilir: yinelenen kaydetme ikinci görev oluşturmaz.
public struct TaskDraft: Equatable, Sendable {
    public let id: String
    public var kind = TaskKind.insulin
    public var title = ""
    public var units = ""
    public var date: String
    public var time: String?
    public var note = ""
    public var audience: [String]

    init(_ view: TasksView, now: Date) {
        id = UUID().uuidString.lowercased()
        date = turkeyDay(now)
        audience = view.people.map(\.id)
    }

    func input() throws -> TaskInput {
        guard let title = filled(title) else { throw InvalidEntry(message: tr("Ne yapılacağını yazın.")) }
        return TaskInput(kind: kind.rawValue, title: title, audience: audience, note: filled(note), dueAt: time.map { "\(date)T\($0):00+03:00" },
                         plannedUnits: kind.isInsulin ? try BakimCore.units(units) : nil)
    }
}

/// Sonuç bildirimi. Bilinmeyen miktar boş gönderilir; sıfır sayılmaz.
public struct ReportDraft: Equatable, Sendable {
    public let task: CareTask
    public var outcome: Outcome?
    public var units = ""
    public var date, time: String
    public var note = ""
    public var reason = ""

    init(_ task: CareTask, now: Date) {
        self.task = task
        date = turkeyDay(now)
        time = turkeyTime(now)
    }

    func action() throws -> TaskAction {
        guard let outcome else { throw InvalidEntry(message: tr("Sonucu seçin.")) }
        if task.correcting, filled(reason) == nil { throw InvalidEntry(message: tr("Neden düzelttiğinizi yazın.")) }
        var action = TaskAction("report", task)
        action.outcome = outcome.rawValue
        if outcome != .notDone {
            if TaskKind(rawValue: task.kind)?.isInsulin == true { action.units = try BakimCore.units(units) }
            action.givenAt = "\(date)T\(time):00+03:00"
        }
        action.note = filled(note)
        if task.correcting { action.reason = filled(reason) }
        return action
    }
}

public struct CancelDraft: Equatable, Sendable {
    public let task: CareTask
    public var reason = ""

    init(_ task: CareTask) { self.task = task }

    func action() -> TaskAction {
        var action = TaskAction("cancel", task)
        action.reason = filled(reason)
        return action
    }
}

/// Aynı işlem yeniden gönderilirse aynı kimliği verir; yanıt kaybolduysa sunucu ikinci işlem oluşturmaz.
/// İşlem veya görevin sürümü değişince kimlik de değişir.
struct RequestIds {
    private var last: (task: String, action: TaskAction, id: String)?

    mutating func id(_ task: String, _ action: TaskAction) -> String {
        if let last, last.task == task, last.action == action { return last.id }
        let id = UUID().uuidString.lowercased()
        last = (task, action, id)
        return id
    }
}
