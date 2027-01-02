import Foundation
import Observation

/// Uzman görüşmesinin açık olan sayfası.
public enum AppointmentPage: Equatable, Sendable {
    /// Uzman listesi; `people` nil ise okunuyordur.
    case people([Professional]?, kind: String?)
    /// Uzmanın profili ve boş saatleri.
    case profile(Professional, among: [Professional]?)
    /// `records`: uzmanın bu seçimle göreceği kayıtlar.
    case booking(BookingDraft, records: SharedRecords?)
    /// `changing`: düzenlenmekte olan paylaşım; `records`: uzmanın gördüğü veya göreceği kayıtlar.
    case details(String, changing: SharingInput?, records: SharedRecords?)
    case call(CallPage, who: String)
}

/// Uzman randevuları ve görüntülü görüşme. Günlükle aynı bağlantıyı ve oturumu kullanır; sunucuda kapalıysa hiç görünmez.
@MainActor @Observable
public final class AppointmentsModel {
    public let day: DayModel
    /// Son yenileme başarısız; eski liste görünmeye devam eder.
    public private(set) var stale = false
    public private(set) var busy = false
    public private(set) var message: String?
    public private(set) var notice: String?

    private var loaded: (address: String?, view: AppointmentsView?)?
    private var opened: (address: String?, page: AppointmentPage)?
    private var order = Newest()

    public init(day: DayModel) { self.day = day }

    private var address: String? { day.who }
    /// Kapalıysa, okunmadıysa veya başka günlükten okunduysa nil.
    public var view: AppointmentsView? { loaded.flatMap { $0.address == address ? $0.view : nil } }
    /// Günlük değişirse sayfa kapanır; seçilen kayıtlar başkasının randevusuna gitmez.
    public var page: AppointmentPage? { view == nil ? nil : opened.flatMap { $0.address == address ? $0.page : nil } }
    public var appointment: Appointment? {
        guard case .details(let id, _, _) = page else { return nil }
        return view?.appointments.first { $0.id == id }
    }

    public func load() async {
        let source = address
        let turn = order.start()
        do {
            let view = try await day.request { try await $0.appointments() }
            guard source == address, !Task.isCancelled, order.accept(turn) else { return }
            loaded = (source, view)
            stale = false
        } catch let error as DiaryError {
            if source == address, !Task.isCancelled, order.accept(turn), error.problem == .other { stale = true }
        } catch {}
    }

    // MARK: Randevu alma

    public func startBooking() async {
        guard !busy else { return }
        open(.people(nil, kind: nil))
        await loadPeople()
    }

    /// Boş saatler başkası randevu aldıkça değişir; listeye her dönüşte yenilenir.
    public func loadPeople() async {
        await submit {
            let people = try await ask { try await $0.professionals(visit: Appointment.online) }
            switch page {
            case .people(_, let kind): show(.people(people, kind: kind))
            case .profile(let person, _): show(people.first { $0.id == person.id }.map { .profile($0, among: people) } ?? .people(people, kind: nil))
            default: break
            }
        }
    }

    public func filter(_ kind: String?) { if case .people(let people, _) = page { replace(.people(people, kind: kind)) } }
    public func choose(_ person: Professional) { if case .people(let people, _) = page { replace(.profile(person, among: people)) } }
    public func otherPerson() { if case .profile(_, let people) = page { replace(.people(people, kind: nil)) } }
    public func choose(slot: String) {
        guard case .profile(let person, _) = page, let view else { return }
        replace(.booking(BookingDraft(person, slot, view), records: nil))
    }

    public func otherSlot() async {
        guard case .booking(let draft, _) = page, !busy else { return }
        replace(.profile(draft.person, among: nil))
        await loadPeople()
    }

    /// Paylaşım seçimi değişince eski önizleme geçmez.
    public func change(_ draft: BookingDraft) {
        guard case .booking(let old, let records) = page else { return }
        replace(.booking(draft, records: draft.sharing.sameRecords(old.sharing) ? records : nil))
    }

    public func preview() async {
        let sharing: SharingInput
        switch page {
        case .booking(let draft, _): sharing = draft.sharing
        case .details(_, let changing?, _): sharing = changing
        default: return
        }
        await submit {
            let records = try await ask { try await $0.previewSharing(sharing) }
            switch page {
            case .booking(let draft, _) where draft.sharing.sameRecords(sharing): show(.booking(draft, records: records))
            case .details(let id, let changing, _) where sharing.sameRecords(changing): show(.details(id, changing: changing, records: records))
            default: break
            }
        }
    }

    public func book() async {
        guard case .booking(let draft, _) = page, let view else { return }
        await submit {
            let booking = try draft.booking(view)
            try await ask { try await $0.book(id: draft.id, booking) }
            finish(tr("Randevu alındı: {0}, {1}.", draft.person.name, formatDateTime(draft.slot)))
        }
        await reload()
    }

    // MARK: Alınmış randevu

    public func open(_ appointment: Appointment) { if !busy { open(.details(appointment.id, changing: nil, records: nil)) } }

    public func startSharing() {
        guard let appointment, let view else { return }
        let live = appointment.sharing.flatMap { $0.ended ? nil : SharingInput(parts: $0.parts, days: $0.days, keep: $0.keep, consent: false) }
        replace(.details(appointment.id, changing: live ?? view.nothingShared, records: nil))
    }

    /// nil: değiştirmekten vazgeçildi.
    public func change(_ sharing: SharingInput?) {
        guard case .details(let id, let old, let records) = page else { return }
        replace(.details(id, changing: sharing, records: sharing?.sameRecords(old) == true ? records : nil))
    }

    public func saveSharing() async {
        guard case .details(let id, let sharing?, _) = page else { return }
        await submit {
            if sharing.parts.isEmpty { throw InvalidEntry(message: tr("En az bir kayıt seçin. Paylaşmak istemiyorsanız vazgeçin veya paylaşımı durdurun.")) }
            try sharing.check()
            try await ask { try await $0.share(id: id, sharing) }
            sharingChanged(id, tr("Paylaşım kaydedildi."))
        }
        await load()
    }

    public func stopSharing() async {
        guard let id = appointment?.id else { return }
        await submit {
            try await ask { try await $0.stopSharing(id: id) }
            sharingChanged(id, tr("Paylaşım durdu."))
        }
        await load()
    }

    private func sharingChanged(_ id: String, _ text: String) {
        show(.details(id, changing: nil, records: nil))
        notice = text
    }

    public func showShared() async {
        guard let id = appointment?.id else { return }
        await submit {
            let records = try await ask { try await $0.sharedRecords(id: id) }
            if case .details(id, let changing, _) = page { show(.details(id, changing: changing, records: records)) }
        }
    }

    public func cancel() async {
        guard let id = appointment?.id else { return }
        await submit {
            try await ask { try await $0.cancelAppointment(id: id) }
            finish(tr("Randevu iptal edildi."))
        }
        await reload()
    }

    public func join() async {
        guard let appointment else { return }
        await submit { show(.call(try await ask { try await $0.joinCall(id: appointment.id) }, who: appointment.professional.name)) }
    }

    /// Görüşme sayfası kapandı; `text` boş değilse nedeni.
    public func left(_ text: String) {
        guard case .call = page else { return }
        finish(text.isEmpty ? nil : text)
    }

    /// Sonucu doğrulanamayan istek sunucuya ulaşmış olabilir; ekran sayfa kapanınca yeniden okur.
    public func close() { if !busy { finish(nil) } }

    private func open(_ page: AppointmentPage) {
        guard view != nil else { return }
        message = nil
        notice = nil
        opened = (address, page)
    }

    /// Yanıt beklenirken gelen dokunuş sayfayı değiştirmez.
    private func replace(_ next: AppointmentPage) {
        guard !busy, next != page else { return }
        message = nil
        notice = nil
        show(next)
    }

    private func show(_ next: AppointmentPage) { if let opened { self.opened = (opened.address, next) } }

    private func finish(_ text: String?) {
        opened = nil
        message = nil
        notice = text
    }

    /// Başarılıysa liste yenilenir; hata varsa sayfa açık kalır.
    private func reload() async { if opened == nil { await load() } }

    private func ask<Value: Sendable>(_ action: @Sendable (any Diary) async throws -> Value) async throws -> Value {
        try await day.request(for: opened?.address, action)
    }

    private func submit(_ work: () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        message = nil
        notice = nil
        defer { busy = false }
        do { try await work() } catch let error as InvalidEntry {
            message = error.message
        } catch let error as DiaryError {
            if error.problem == .other { message = error.message }
        } catch {}
    }
}
