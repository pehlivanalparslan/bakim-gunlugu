import Foundation
import Observation

/// Birden çok günlüklü sunucuda davet, hesap ve günlük seçimi. Yetkiyi sunucu denetler.
@MainActor @Observable
public final class PeopleModel {
    public enum Page: Sendable { case account, create, code }

    public struct Invited: Sendable {
        public let info: InviteInfo
        public let consent: ConsentInfo?
    }

    public let day: DayModel
    /// Açık olan hesap sayfası; nil ise günlüğün kendisi görünür.
    public private(set) var page: Page?
    /// Yeni hesabın kurtarma kodu; kişi kaydettiğini söyleyene kadar durur ve telefona yazılmaz.
    public private(set) var recoveryCode: String?
    /// Davetin ne için olduğu ve sunucunun aydınlatma metni.
    public private(set) var invited: Invited?
    /// Davet açılamadı.
    public private(set) var refused: String?
    public private(set) var busy = false
    public private(set) var message: String?

    public init(day: DayModel) { self.day = day }

    private var signedIn: Bool { day.login?.many == true && !day.signedOut }
    /// Davet, bu telefondaki açık hesapla kabul edilebilir.
    public var hasAccount: Bool { signedIn && day.invitation?.address == day.login?.address }
    /// Sekmelerin yerine bu ekranlar açılır.
    public var covers: Bool {
        if recoveryCode != nil || day.invitation != nil && !day.connecting || page != nil && signedIn { return true }
        return switch day.state {
        case .choosing, .consent: true
        default: false
        }
    }

    public func show(_ next: Page?) async {
        guard !busy else { return }
        message = nil
        page = next
        if next == .account { await submit { try await day.loadAccount() } }
    }

    /// Bağlantıyla gelen davet. Evdeki sunucuda ve tek günlüklü sunucuda bilinen bağlanma formu dolu açılır.
    public func receive(_ link: InviteLink) {
        guard !busy, !day.busy else { return }
        page = nil
        day.closeConnect()
        (invited, refused, message) = (nil, nil, nil)
        var link = link
        // Web'den gelen bağlantıda evdeki sunucunun güvenlik kodu yazmaz.
        if link.server.isEmpty, let login = day.login, login.address == link.address { link.server = login.code }
        day.invitation = link
    }

    public func drop() {
        guard !busy else { return }
        day.invitation = nil
        (invited, refused, message) = (nil, nil, nil)
    }

    /// Davetin ne olduğunu sunucuya sorar.
    public func look() async {
        guard let link = day.invitation else { return }
        (invited, refused, message) = (nil, nil, nil)
        if let login = day.login, login.address != link.address {
            refused = tr("Bu telefon başka bir sunucuya bağlı: {0}. Daveti kullanmak için önce Günlük sekmesinin altından bağlantıyı kaldırın, sonra daveti yeniden açın.", login.address)
            return
        }
        do {
            let (server, info) = try await day.look(link)
            guard link == day.invitation, !Task.isCancelled else { return }
            if let info { invited = Invited(info: info, consent: server.consent) }
            else if day.login == nil { day.openConnect(in: day.invitePlace) }
            else { refused = tr("Bu telefon davetin sunucusuna zaten bağlı.") }
        } catch let error as DiaryError {
            if link == day.invitation, !Task.isCancelled { refused = error.message }
        } catch {}
    }

    public func signUp(name: String, login: String, password: String, keep: Bool) async {
        guard let link = day.invitation, let invited else { return }
        await submit {
            recoveryCode = try await day.signUp(link, invited.info, NewPerson(
                code: link.invite, login: login.trimmingCharacters(in: .whitespacesAndNewlines), name: name.trimmingCharacters(in: .whitespacesAndNewlines),
                password: password, notice: invited.consent?.version), keep: keep)
        }
    }

    public func signIn(login: String, password: String, keep: Bool) async {
        guard let link = day.invitation else { return }
        await submit { try await day.signIn(for: link, name: login, password: password, keep: keep) }
    }

    public func join() async {
        guard let link = day.invitation else { return }
        await submit {
            let joined = try await day.request { try await $0.joinDiary(link.invite) }
            day.invitation = nil
            invited = nil
            try await day.loadAccount()
            day.open(joined)
        }
    }

    public func saved() { recoveryCode = nil }

    public func create(_ person: String) async {
        let name = person.trimmingCharacters(in: .whitespacesAndNewlines)
        await submit {
            let made = try await day.request { try await $0.createDiary(name) }
            try await day.loadAccount()
            page = nil
            day.open(made)
        }
    }

    public func open(_ diary: DiaryChoice) { if !busy, day.open(diary) { page = nil } }

    public func consent(_ version: String) async {
        await submit {
            try await day.request { try await $0.giveConsent(version) }
            day.retry()
        }
    }

    public func signOut() {
        guard !busy else { return }
        page = nil
        day.signOut()
    }

    private func submit(_ work: () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        message = nil
        defer { busy = false }
        do { try await work() } catch let error as DiaryError { message = error.message } catch {}
    }
}
