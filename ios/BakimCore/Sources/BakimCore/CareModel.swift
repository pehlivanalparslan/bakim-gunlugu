import Foundation
import Observation

/// Bakım bölümünde açık olan form.
public enum CareForm: Equatable, Sendable {
    case record(CareDraft)
    case card(CardDraft)
    case check(CheckDraft)
    case move(MoveDraft)
}

/// Bakım bölümü. Günlükle aynı bağlantıyı ve oturumu kullanır.
@MainActor @Observable
public final class CareModel {
    public let day: DayModel
    public private(set) var failure: String?
    /// Egzersiz kontrolünün yanıtı; değerler değişince kalkar.
    public private(set) var advice: CareAdvice?
    public private(set) var busy = false
    /// Açık formun hatası.
    public private(set) var message: String?
    public private(set) var notice: String?
    /// Seyahat formunun ülke listesi; alınamazsa boştur ve form bunu yazar.
    public private(set) var countries: [Country]?

    private var loaded: (address: String?, view: CareView)?
    private var opened: (address: String?, form: CareForm)?
    private var order = Newest()
    private let clock: () -> Date

    public init(day: DayModel, clock: @escaping () -> Date = { .now }) {
        self.day = day
        self.clock = clock
    }

    /// Bağlanılan günlük ve kişi; örnek kipte nil. Yeniden girişte aynı kalır.
    public var address: String? { day.who }
    public var write: Bool { day.may("write") }
    /// Başka bağlantıdan (örnek veya kişisel) okunan veri gösterilmez.
    public var view: CareView? { loaded.flatMap { $0.address == address ? $0.view : nil } }
    /// Oturum kapansa da yazılanlar durur; bağlantı değişirse kişisel kayıt örnek sunucuya gitmesin diye form kapanır.
    public var form: CareForm? { opened.flatMap { $0.address == address ? $0.form : nil } }
    /// Örnek kipte saat sabittir.
    public var now: Date { day.personal ? clock() : view.map { date($0.now) } ?? clock() }

    public func load() async {
        guard day.may("care") || day.may("card") else { return }
        let source = address
        let turn = order.start()
        do {
            let view = try await day.request { try await $0.care() }
            guard source == address, !Task.isCancelled, order.accept(turn) else { return }
            loaded = (source, view)
            failure = nil
        } catch let error as DiaryError {
            if source == address, !Task.isCancelled, order.accept(turn) { failure = error.problem == .other ? error.message : nil }
        } catch {}
    }

    // MARK: Form

    public func add(_ kind: CareKind, item: String? = nil, test: String = "hba1c") {
        guard let view else { return }
        open(.record(CareDraft(kind, view, now: now, item: item, test: test)))
    }

    /// Düzeltilebilen kayıt yoksa (ilk kayıt veya örnek veri) yeni kayıt açılır.
    public func edit(_ id: String?, orAdd kind: CareKind, item: String? = nil, test: String = "hba1c") {
        guard let view else { return }
        if let draft = view.editable(id).flatMap({ CareDraft($0, view) }) { open(.record(draft)) } else { add(kind, item: item, test: test) }
    }

    public func editCard() {
        if let view { open(.card(CardDraft(view.card.card))) }
    }

    /// Düzeltilen stok kaydının bir bölümünü başka yere taşır.
    public func openMove() {
        guard case .record(let draft) = form, draft.kind == .supply, draft.editing,
              let left = view?.supplies.first(where: { $0.recordId == draft.id })?.remaining else { return }
        // Formda seçilen yer henüz kaydedilmemiş olabilir; kutunun kayıtlı yeri geçerlidir.
        open(.move(MoveDraft(from: draft.id, place: view?.editable(draft.id)?.place ?? "home", left: left)))
    }

    public func openCheck() { open(.check(CheckDraft())) }

    private func open(_ new: CareForm) {
        guard !busy else { return }
        message = nil
        notice = nil
        advice = nil
        opened = (address, new)
    }

    public func change(_ next: CareForm) {
        guard !busy, form != nil, form != next else { return }
        message = nil
        advice = nil
        opened = (address, next)
    }

    /// Sonucu doğrulanamayan kayıt sunucuya ulaşmış olabilir; ekran form kapanınca yeniden okur.
    public func close() {
        guard !busy else { return }
        opened = nil
        advice = nil
    }

    public func save() async {
        guard let form else { return }
        await submit {
            switch form {
            case .record(let draft):
                let record = try draft.record(now: now)
                try await day.request { try await $0.saveCare(id: draft.id, record) }
                done(tr("Kaydedildi."))
            case .card(let draft):
                let card = try draft.card()
                try await day.request { try await $0.saveCard(card) }
                done(tr("Acil durum kartı kaydedildi."))
            case .move(let draft):
                let move = try draft.move()
                try await day.request { try await $0.moveSupply(id: draft.from, move) }
                done(tr("{0} adet taşındı: {1} → {2}.", move.count, carePlaces[draft.place], carePlaces[move.to]))
            case .check(let draft):
                let check = try draft.check()
                advice = try await day.request { try await $0.checkExercise(check) }
            }
        }
    }

    public func delete() async {
        guard case .record(let draft) = form, draft.editing else { return }
        await submit {
            try await day.request { try await $0.deleteCare(id: draft.id) }
            done(tr("Kayıt silindi."))
        }
    }

    public func loadCountries() async {
        countries = nil
        let found = try? await day.request { try await $0.countries() }
        if !Task.isCancelled { countries = found ?? [] }
    }

    /// Seyahat listesindeki maddeyi işaretler. Örnek kayıt değiştirilemez.
    public func toggle(trip id: String, _ code: String) async {
        guard !busy, var record = view?.editable(id) else { return }
        busy = true
        notice = nil
        defer { busy = false }
        let done = record.done ?? []
        record.id = nil
        record.editable = nil
        record.done = done.contains(code) ? done.filter { $0 != code } : done + [code]
        do {
            try await day.request { [record] in try await $0.saveCare(id: id, record) }
            await load()
        } catch let error as DiaryError {
            if error.problem == .other { notice = error.message }
        } catch {}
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
