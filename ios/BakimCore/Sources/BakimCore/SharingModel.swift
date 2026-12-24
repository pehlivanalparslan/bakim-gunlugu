import Foundation
import Observation

/// Paylaşım bölümünde listenin yerine açılan sayfa.
public enum SharingPage: Equatable, Sendable {
    case member(MemberDraft)
    /// Kaydedilecek bilgi ve sunucunun hazırladığı önizleme; önizlenmeyen paylaşım kaydedilmez.
    case preview(MemberDraft, MemberInput, AccessPreview)
    /// Kod yalnız bir kez gösterilir ve telefonda saklanmaz.
    case invite(name: String, Invite)
    case ownerName(String)
}

/// Kişiler, izinler, davet ve erişim geçmişi. Yetkiyi sunucu denetler.
@MainActor @Observable
public final class SharingModel {
    public let day: DayModel
    public private(set) var view: MembersView?
    public private(set) var history: AccessHistory?
    public private(set) var page: SharingPage?
    public private(set) var busy = false
    public private(set) var message: String?

    private var openedBy: String?

    public init(day: DayModel) { self.day = day }

    /// Kişi değişirse veya izin kalkarsa ekran kapanır.
    public var opened: Bool { openedBy != nil && openedBy == day.who && day.may("sharing") }

    public func open() {
        clear()
        openedBy = day.who
    }

    public func leave() {
        guard !busy else { return }
        clear()
        openedBy = nil
    }

    private func clear() {
        view = nil
        history = nil
        show(nil)
    }

    private func show(_ next: SharingPage?) {
        page = next
        message = nil
    }

    public func load() async {
        let who = openedBy
        do {
            let next = try await day.request { try await $0.members() }
            guard who == openedBy, opened else { return }
            view = next
        } catch let error as DiaryError {
            if who == openedBy, !Task.isCancelled, error.problem == .other { message = error.message }
        } catch {}
    }

    // MARK: Sayfalar

    public func add() { if !busy { show(.member(MemberDraft())) } }
    public func edit(_ member: Member) { if !busy, let view { show(.member(MemberDraft(member, view))) } }
    public func editName() { if !busy, let view { show(.ownerName(view.ownerName)) } }

    public func change(_ next: SharingPage) {
        guard !busy, page != nil, page != next else { return }
        show(next)
    }

    /// Önizlemeden forma, formdan listeye döner.
    public func back() {
        guard !busy else { return }
        if case .preview(let draft, _, _) = page { show(.member(draft)) } else { show(nil) }
    }

    // MARK: Gönderme

    public func preview() async {
        guard case .member(let draft) = page else { return }
        await submit {
            let input = try draft.input()
            show(.preview(draft, input, try await day.request { try await $0.previewMember(input) }))
        }
    }

    public func save() async {
        guard case .preview(let draft, let input, _) = page else { return }
        await submit {
            try await day.request { try await $0.saveMember(id: draft.id, input) }
            if draft.fresh { try await invite(draft.id, input.name) } else { show(nil) }
            await load()
        }
    }

    public func invite() async {
        guard case .member(let draft) = page, let saved = draft.saved else { return }
        await submit {
            try await invite(saved.id, saved.name)
            await load()
        }
    }

    private func invite(_ id: String, _ name: String) async throws {
        show(.invite(name: name, try await day.request { try await $0.inviteMember(id: id) }))
    }

    public func withdraw() async {
        guard case .member(let draft) = page else { return }
        await submit {
            try await day.request { try await $0.withdrawMember(id: draft.id) }
            show(nil)
            await load()
        }
    }

    public func saveName() async {
        guard case .ownerName(let text) = page else { return }
        await submit {
            let name = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if name.isEmpty { throw InvalidEntry(message: tr("Adınızı yazın.")) }
            try await day.request { try await $0.nameOwner(name) }
            day.ownerRenamed()
            openedBy = day.who
            show(nil)
            await load()
        }
    }

    public func loadHistory() async {
        await submit { history = try await day.request { try await $0.accessHistory() } }
    }

    private func submit(_ work: () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        message = nil
        defer { busy = false }
        do { try await work() } catch let error as InvalidEntry {
            message = error.message
        } catch let error as DiaryError {
            if error.problem == .other { message = error.message }
        } catch {}
    }
}
