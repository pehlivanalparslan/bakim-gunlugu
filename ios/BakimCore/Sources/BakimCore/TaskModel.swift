import Foundation
import Observation

/// Bakım devrinde açık olan form.
public enum TaskForm: Equatable, Sendable {
    case new(TaskDraft)
    case report(ReportDraft)
    case cancel(CancelDraft)
}

/// Bakım devri. Kimin üstlendiğine ve toplama neyin gireceğine sunucu karar verir; burada yalnız gösterilir.
@MainActor @Observable
public final class TaskModel {
    public let day: DayModel
    public private(set) var opened = false
    public private(set) var failure: String?
    /// Ayrıntısı açık görev.
    public private(set) var expanded: String?
    public private(set) var busy = false
    /// Açık formun veya son işlemin hatası.
    public private(set) var message: String?
    public private(set) var notice: String?

    private struct Read: Hashable { let who: String?; let task: String }

    private var loaded: (who: String?, view: TasksView)?
    private var openForm: (who: String?, form: TaskForm)?
    private var read: Set<Read> = []
    private var order = Newest()
    private var requests = RequestIds()

    public init(day: DayModel) { self.day = day }

    /// Başka bağlantıdan veya başka kişiyle okunan görevler gösterilmez.
    public var view: TasksView? { loaded.flatMap { $0.who == day.who ? $0.view : nil } }
    public var form: TaskForm? { openForm.flatMap { $0.who == day.who ? $0.form : nil } }
    /// Örnek kipte saat sabittir.
    public var now: Date { day.personal ? day.now : view.map { date($0.now) } ?? day.now }

    public func open() { opened = true }

    public func leave() {
        guard !busy else { return }
        opened = false
        openForm = nil
        expanded = nil
        message = nil
        notice = nil
    }

    public func load() async {
        guard day.may("tasks") else { return }
        let who = day.who
        let turn = order.start()
        do {
            let view = try await day.request { try await $0.tasks() }
            guard who == day.who, !Task.isCancelled, order.accept(turn) else { return }
            loaded = (who, view)
            failure = nil
        } catch let error as DiaryError {
            if who == day.who, !Task.isCancelled, order.accept(turn) { failure = error.problem == .other ? error.message : nil }
        } catch {}
    }

    /// Ayrıntıyı açmak "okundu" sayılır; üstlenmek ayrı bir işlemdir.
    public func expand(_ task: CareTask) async {
        message = nil
        if expanded == task.id {
            expanded = nil
            return
        }
        expanded = task.id
        let key = Read(who: day.who, task: task.id)
        guard read.insert(key).inserted else { return }
        do {
            try await day.request { try await $0.readTask(id: task.id) }
            await load()
        } catch { read.remove(key) }
    }

    // MARK: Form

    public func add() { if let view { open(.new(TaskDraft(view, now: now))) } }
    public func report(_ task: CareTask) { open(.report(ReportDraft(task, now: now))) }
    public func cancel(_ task: CareTask) { open(.cancel(CancelDraft(task))) }

    private func open(_ form: TaskForm) {
        guard !busy else { return }
        message = nil
        notice = nil
        openForm = (day.who, form)
    }

    public func change(_ next: TaskForm) {
        guard !busy, form != nil, form != next else { return }
        message = nil
        openForm = (day.who, next)
    }

    /// Sonucu doğrulanamayan işlem sunucuya ulaşmış olabilir; ekran form kapanınca yeniden okur.
    public func close() {
        guard !busy else { return }
        openForm = nil
        message = nil
    }

    // MARK: Gönderme

    public func act(_ task: CareTask, _ action: TaskAction) async { await submit { try await send(task, action) } }

    public func save() async {
        guard let form else { return }
        await submit {
            switch form {
            case .new(let draft):
                let input = try draft.input()
                try await day.request { try await $0.createTask(id: draft.id, input) }
                done(tr("Görev eklendi."))
            case .report(let draft):
                try await send(draft.task, draft.action())
                done(tr("Bildirildi."))
            case .cancel(let draft):
                try await send(draft.task, draft.action())
                done(tr("Görev iptal edildi."))
            }
        }
    }

    private func send(_ task: CareTask, _ action: TaskAction) async throws {
        let request = requests.id(task.id, action)
        try await day.request { try await $0.act(task: task.id, request: request, action) }
    }

    private func done(_ text: String) {
        openForm = nil
        notice = text
    }

    private func submit(_ work: () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        message = nil
        notice = nil
        do { try await work() } catch let error as InvalidEntry {
            message = error.message
        } catch let error as DiaryError {
            // Oturum kapandıysa giriş ekranı açılır; yazılanlar girişten sonra yine buradadır.
            if error.problem == .other { message = error.message }
        } catch {}
        busy = false
        // Hata da olsa başkasının ne yaptığı görünsün.
        if form == nil { await load() }
    }
}
