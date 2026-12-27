import Foundation

/// Bağlantı ekranındaki alanlar. Bağlı kaynak düzenlenirken şifre yeniden istenmez: boş bırakılırsa ve hesap
/// değişmediyse saklanan kullanılır. Android'deki karşılığı: SourceDraft.kt.
public struct SourceDraft: Equatable, Sendable {
    public enum Request: Equatable, Sendable {
        case login(SourceLogin)
        /// Sağlık'a kayıt yazan uygulamalar önce telefondan sorulur.
        case apps
        /// Hesabın takip ettiği kişiler önce sunucudan sorulur.
        case people(Vendor, email: String, password: String, us: Bool)
        case invalidSite
    }

    public private(set) var vendor: Vendor
    /// Ekranda ve bildirimlerde değerin yanında yazan ad.
    public var name: String
    /// Kullanıcı adı, e-posta veya Nightscout sitesinin adresi.
    public var account = ""
    public var secret = ""
    public var region = DexcomRegion.outsideUS

    private let saved: SourceLogin?
    private let savedName: String
    private let savedWorks: Bool

    /// `rejected`: kaynak saklanan girişi reddetti; hesap kilitlenmesin diye aynı şifre yeniden denenmez.
    public init(saved: SourceLogin? = nil, name: String? = nil, rejected: Bool = false) {
        self.saved = saved
        savedName = name ?? ""
        savedWorks = saved != nil && !rejected
        self.name = savedName
        vendor = saved?.vendor ?? .dexcom
        fill()
    }

    /// Bir kaynağın şifresi yanlışlıkla ötekine gönderilmesin diye hesap alanları boşalır; ad kalır.
    public mutating func choose(_ vendor: Vendor) {
        guard vendor != self.vendor else { return }
        self.vendor = vendor
        fill()
    }

    private mutating func fill() {
        account = ""
        secret = ""
        region = .outsideUS
        guard let saved, saved.vendor == vendor else { return }
        switch saved {
        case .dexcom(let login): (account, region) = (login.username, login.region)
        case .libre(let login): account = login.email
        case .account(let login): (account, region) = (login.email, login.us ? .us : .outsideUS)
        case .nightscout(let login): account = login.site.absoluteString
        case .health: break
        }
    }

    private var trimmed: String { account.trimmingCharacters(in: .whitespacesAndNewlines) }

    /// Şifre yazılmadıysa kullanılacak giriş. Hesap veya site değiştiyse yoktur; saklanan şifre başka yere gitmez.
    private var reused: SourceLogin? {
        guard savedWorks, let saved, secret.isEmpty else { return nil }
        switch (vendor, saved) {
        case (.dexcom, .dexcom(let login)) where login.username == trimmed:
            return .dexcom(DexcomCredentials(username: login.username, password: login.password, region: region))
        case (.libre, .libre(let login)) where login.email == trimmed: return saved
        case (_, .account(let login)) where login.vendor == vendor && login.email == trimmed && login.us == us: return saved
        case (.nightscout, .nightscout(let login)) where NightscoutLogin(site: account, token: "")?.site == login.site: return saved
        case (.health, .health): return saved
        default: return nil
        }
    }

    private var us: Bool { region == .us }

    public var usesSavedSecret: Bool { reused != nil }

    public var complete: Bool { vendor == .health || (!trimmed.isEmpty && (vendor == .nightscout || !secret.isEmpty || usesSavedSecret)) }

    public var request: Request {
        if let reused { return .login(reused) }
        switch vendor {
        case .dexcom: return .login(.dexcom(DexcomCredentials(username: trimmed, password: secret, region: region)))
        case .libre, .eversense, .medtrum, .twiist: return .people(vendor, email: trimmed, password: secret, us: us)
        // Pompa hesabı takip hesabı değildir; kişi seçilmez.
        case .tandem, .glooko: return .login(.account(AccountLogin(vendor: vendor, email: trimmed, password: secret, us: us)))
        case .health: return .apps
        case .nightscout: return NightscoutLogin(site: account, token: secret).map { .login(.nightscout($0)) } ?? .invalidSite
        }
    }

    /// Kişinin yazdığı ad; yazmadıysa nil. Aynı hesapta başka biri seçildiyse öncekinin adı ona verilmez.
    public func chosenName(for login: SourceLogin) -> String? {
        let text = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(40))
        if text.isEmpty { return nil }
        if let saved, saved.vendor == login.vendor, saved.personId != login.personId, name == savedName { return nil }
        return text
    }
}

/// Pompa bağlantısı denemesinin sonucu.
public func pumpResult(_ log: InsulinLog, _ vendor: Vendor) -> String {
    if log.incomplete { return tr("Giriş kabul edildi, ama bazı insülin kayıtları okunamadı.") }
    if log.to <= log.from { return tr("Giriş kabul edildi, ama son 24 saatte insülin kaydı yok. {0}", vendor.emptyNote) }
    return tr("Bağlantı çalışıyor. Son 24 saatte {0} bolus var; kayıtlar {1} zamanına kadar geldi.", log.boluses.count, log.untilText)
}

/// Bağlantı denemesinin sonucu; giriş kabul edildikten sonra yazılır.
public func connectionResult(_ readings: [GlucoseReading], _ vendor: Vendor, now: Date) -> String {
    guard let last = readings.last else {
        return tr("Giriş kabul edildi, ama son {0} saatte ölçüm yok. {1}", vendor.historyHours, vendor.emptyNote)
    }
    return tr("Bağlantı çalışıyor. Son ölçüm: {0}, {1}.", last.valueText, formatAge(last.ageMinutes(now: now)))
}
