import Foundation
import Observation

/// Tıbbi belgeler ve sağlık verilerinde açık olan ekran.
public enum HealthForm: Equatable, Sendable {
    case document(DocumentDraft)
    case measure(MeasureDraft)
    case series(HealthSeries)
}

/// Seçilen veya paylaşılan dosyanın ham içeriği. Okunamadıysa `data` nil'dir.
public struct PickedFile: Sendable {
    public let name: String
    public let data: Data?

    public init(name: String, data: Data?) { (self.name, self.data) = (name, data) }
}

/// Tıbbi belgeler ve sağlık verileri. Günlükle aynı bağlantıyı ve oturumu kullanır.
@MainActor @Observable
public final class HealthModel {
    public let day: DayModel
    public private(set) var failure: String?
    public private(set) var busy = false
    /// Açık formun veya aktarmanın hatası.
    public private(set) var message: String?
    public private(set) var notice: String?

    private var loaded: (address: String?, view: HealthView)?
    private var opened: (address: String?, form: HealthForm)?
    /// Paylaşılan dosyalar, günlük açılana kadar (örneğin giriş beklenirken) burada durur.
    private var waiting: [PickedFile] = []
    private var order = Newest()
    private let shrink: @Sendable (Data) -> Data?

    public init(day: DayModel, shrink: @escaping @Sendable (Data) -> Data?) {
        self.day = day
        self.shrink = shrink
    }

    /// Bağlanılan günlük ve kişi; örnek kipte nil. Yeniden girişte aynı kalır.
    private var address: String? { day.who }
    public var write: Bool { day.may("write") }
    /// Başka bağlantıdan (örnek veya kişisel) okunan veri gösterilmez.
    public var view: HealthView? { loaded.flatMap { $0.address == address ? $0.view : nil } }
    /// Oturum kapansa da yazılanlar durur; bağlantı değişirse kişisel belge başka sunucuya gitmesin diye form kapanır.
    public var form: HealthForm? { opened.flatMap { $0.address == address ? $0.form : nil } }

    public func load() async {
        guard day.may("health") else { return }
        let source = address
        let turn = order.start()
        do {
            let view = try await day.request { try await $0.health() }
            guard source == address, !Task.isCancelled, order.accept(turn) else { return }
            loaded = (source, view)
            failure = nil
        } catch let error as DiaryError {
            if source == address, !Task.isCancelled, order.accept(turn) { failure = error.problem == .other ? error.message : nil }
        } catch {}
    }

    // MARK: Paylaşılan belge

    public var waitingCount: Int { waiting.count }

    /// Kullanıcı kaydetmeden hiçbir şey gönderilmez.
    public func receive(_ files: [PickedFile]) { waiting += files }

    /// Günlük açıksa bekleyen dosyaları formda açar.
    public func openWaiting() async {
        guard !waiting.isEmpty, view != nil, !busy, !day.signedOut else { return }
        let files = waiting
        waiting = []
        guard write else {
            notice = tr("Belge ekleme izniniz yok. Paylaşılan dosya gönderilmedi.")
            return
        }
        // Yazılmakta olan belge kaybolmasın; dosya ona eklenir.
        if case .document = form {} else { addDocument() }
        await add { files }
    }

    // MARK: Form

    public func addDocument() { if let view { open(.document(DocumentDraft(view))) } }
    public func edit(_ document: HealthDocument) { if let view { open(.document(DocumentDraft(document, view))) } }
    public func addMeasure(_ type: String = "weight") { if let view { open(.measure(MeasureDraft(view, type: type))) } }
    public func edit(_ measure: Measure) { open(.measure(MeasureDraft(measure))) }
    public func open(_ series: HealthSeries) { open(.series(series)) }

    private func open(_ new: HealthForm) {
        guard !busy else { return }
        message = nil
        notice = nil
        opened = (address, new)
    }

    public func change(_ next: HealthForm) {
        guard !busy, form != nil, form != next else { return }
        message = nil
        opened = (address, next)
    }

    /// Sonucu doğrulanamayan kayıt sunucuya ulaşmış olabilir; ekran form kapanınca yeniden okur.
    public func close() {
        guard !busy else { return }
        opened = nil
        message = nil
    }

    public func add(_ read: () async -> [PickedFile]) async {
        await submit {
            let picked = await read(), shrink = shrink
            let files = try await Task.detached { try picked.map { try NewFile(name: $0.name, data: $0.data, shrink: shrink) } }.value
            guard case .document(var draft) = form else { return }
            try draft.add(files)
            opened = (address, .document(draft))
        }
    }

    public func save() async {
        guard let form else { return }
        await submit {
            switch form {
            case .document(var draft):
                let input = try draft.input(), id = draft.id
                try await day.request { try await $0.saveDocument(id: id, input) }
                // Yarıda kalırsa ulaşan dosyalar yeniden gönderilmez, kalanlar aynı kimlikle yinelenir.
                for file in draft.added {
                    try await day.request { try await $0.saveFile(document: id, file) }
                    draft.uploaded(file)
                    opened = (address, .document(draft))
                }
                done(tr("Belge kaydedildi."))
            case .measure(let draft):
                guard let kind = view?.measureType(draft.type) else { return }
                let input = try draft.input(kind)
                try await day.request { try await $0.saveMeasure(id: draft.id, input) }
                done(tr("{0} kaydedildi.", input.name ?? kind.name))
            case .series: break
            }
        }
    }

    public func delete() async {
        guard let form else { return }
        await submit {
            switch form {
            case .document(let draft):
                try await day.request { try await $0.deleteDocument(id: draft.id) }
                done(tr("Belge ve dosyaları silindi."))
            case .measure(let draft):
                try await day.request { try await $0.deleteMeasure(id: draft.id) }
                done(tr("Kayıt silindi."))
            case .series: break
            }
        }
    }

    /// Dosyanın içeriği; alınamazsa nedeni `message` olur.
    public func read(_ file: StoredFile) async -> Data? {
        guard case .document(let draft) = form else { return nil }
        var data: Data?
        await submit { data = try await day.request { try await $0.file(document: draft.id, id: file.id) } }
        return data
    }

    public func delete(_ file: StoredFile) async {
        guard case .document(var draft) = form else { return }
        await submit {
            let id = draft.id
            try await day.request { try await $0.deleteFile(document: id, id: file.id) }
            draft.stored.removeAll { $0 == file }
            opened = (address, .document(draft))
        }
    }

    // MARK: Telefonun sağlık uygulaması

    /// Aynı gün yeniden aktarılınca eskisinin yerine geçer. `read` nil dönerse veri okunamamıştır.
    public func importFrom(_ source: String, days: Int, _ read: () async -> [DailyValue]?) async {
        notice = nil
        let whom = address
        await submit {
            guard let raw = await read() else { throw InvalidEntry(message: tr("{0} okunamadı. Yeniden deneyin.", source)) }
            guard let view else { return }
            let values = importable(raw, view)
            guard !values.isEmpty else {
                throw InvalidEntry(message: tr("Son {0} günde aktarılacak veri bulunamadı. İzin vermediyseniz Sağlık uygulamasında Paylaşım > Uygulamalar bölümünden açabilirsiniz.", days))
            }
            try await day.request(for: whom) { try await $0.importHealth(HealthImport(source: source, measures: values)) }
            done(tr("{0}: {1} günlük değer aktarıldı.", source, values.count))
        }
        await load()
    }

    public func deleteImported(_ source: String) async {
        await submit {
            try await day.request { try await $0.deleteImported(source: source) }
            done(tr("Aktarılan veriler silindi."))
        }
        await load()
    }

    private func done(_ text: String) {
        opened = nil
        notice = text
    }

    private func submit(_ work: () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        message = nil
        defer { busy = false }
        do { try await work() } catch let error as InvalidEntry {
            message = error.message
        } catch let error as DiaryError {
            // Oturum kapandıysa giriş ekranı açılır; yazılanlar girişten sonra yine buradadır.
            if error.problem == .other { message = error.message }
        } catch {}
    }
}
