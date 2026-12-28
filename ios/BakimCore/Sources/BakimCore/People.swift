import Foundation

// contract/openapi.yaml: birden çok günlüklü sunucuda hesap, günlükler ve davetler. Android'deki karşılığı: People.kt.

public struct DiaryChoice: Decodable, Equatable, Sendable, Identifiable {
    public let id: String
    /// Günlüğün kime ait olduğu.
    public let person: String
    public let role: String
    public let owner: Bool
}

public struct Account: Decodable, Equatable, Sendable {
    public let login, name: String
    public let mayCreate: Bool
    public let diaries: [DiaryChoice]
}

public struct InviteInfo: Decodable, Equatable, Sendable {
    public let newFamily: Bool
    public let owner: Bool?
    public let person, name: String?
    public let validUntil: String

    /// Davetin ne için olduğu; hesap açmadan önce ve katılmadan önce aynı cümle gösterilir.
    public var text: String {
        if newFamily { return tr("Kendi hesabınızı açıp kendiniz veya bakım verdiğiniz kişi için günlük kurmaya davet edildiniz. Sizi davet eden kişi kuracağınız günlüğü uygulamada göremez.") }
        if owner == true { return tr("{0} için tutulan günlüğün sahibi olarak davet edildiniz.", person ?? "") }
        return tr("{0} için tutulan günlüğe \"{1}\" adıyla davet edildiniz.", person ?? "", name ?? "")
    }
}

public struct NewPerson: Encodable, Equatable, Sendable {
    public let code, login, name, password: String
    /// Okunan aydınlatma metninin sürümü.
    public let notice: String?

    public init(code: String, login: String, name: String, password: String, notice: String?) {
        (self.code, self.login, self.name, self.password, self.notice) = (code, login, name, password, notice)
    }
}

/// Açık rıza isteniyorsa metnin bilgileri; `givenAt` yoksa kayıt alınmaz.
public struct ConsentInfo: Decodable, Equatable, Sendable {
    public let version, controller, place: String
    public let givenAt: String?
}

/// Girişten önce bilinenler.
public struct ServerInfo: Sendable {
    public let many: Bool
    public let consent: ConsentInfo?
}

public protocol PeopleDiary: Sendable {
    /// Sunucuya sorar; giriş gerekmez.
    func server() async throws -> ServerInfo
    /// Aynı oturumla başka bir günlük; nil ise yalnız hesap istekleri yapılabilir.
    func open(_ diary: String?) -> any Diary
    func account() async throws -> Account
    func lookAtInvite(_ code: String) async throws -> InviteInfo
    /// Hesabı açıp giriş yapar; bir kez gösterilen kurtarma kodunu verir.
    func signUp(_ person: NewPerson) async throws -> String
    func joinDiary(_ code: String) async throws -> DiaryChoice
    func createDiary(_ person: String) async throws -> DiaryChoice
    /// Son `me` yanıtındaki açık rıza bilgisi; istenmiyorsa nil.
    var consent: ConsentInfo? { get }
    func giveConsent(_ version: String) async throws
}

/// Davet bağlantısı: sunucunun adresi, evdeki sunucunun güvenlik kodu (`server`, bulutta boş) ve bir kez kullanılan davet kodu.
/// Web bağlantısında kodlar # sonrasındadır; tarayıcı bu parçayı sunucuya göndermez, sunucu günlüklerine yazılmaz.
public struct InviteLink: Equatable, Sendable {
    public let address: String
    public var server: String
    public let invite: String

    public init(address: String, server: String, invite: String) {
        (self.address, self.server, self.invite) = (address, server, invite)
    }

    /// Web bağlantısını veya sayfadaki "Uygulamada aç" düğmesinin bağlantısını okur; ikisi de değilse nil.
    public init?(_ text: String) {
        guard let parts = URLComponents(string: text.trimmingCharacters(in: .whitespacesAndNewlines), encodingInvalidCharacters: false),
              let scheme = parts.scheme?.lowercased(), ["bakimgunlugu", "https"].contains(scheme) else { return nil }
        let app = scheme == "bakimgunlugu"
        var values: [String: String] = [:]
        for pair in ((app ? parts.percentEncodedQuery : parts.percentEncodedFragment) ?? "").split(separator: "&") {
            let halves = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            if halves.count == 2, let value = halves[1].replacing("+", with: " ").removingPercentEncoding {
                values[String(halves[0])] = value.trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        let address = app ? values["sunucu"] : parts.encodedHost.map { $0 + (parts.port.map { ":\($0)" } ?? "") }
        guard let invite = values["davet"], !invite.isEmpty, let address, parts.user == nil,
              let login = try? DiaryLogin(address: address, code: values["kod"] ?? "", password: nil) else { return nil }
        self.init(address: login.address, server: login.code, invite: invite)
    }

    public var web: String {
        // Sunucunun ürettiği kodlar harf, rakam ve tiredir; elle yazılan başka karakter bağlantıyı bozmasın.
        let safe = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._")
        let host = address.hasSuffix(":443") ? String(address.dropLast(4)) : address
        return "https://\(host)/#davet=\(invite.addingPercentEncoding(withAllowedCharacters: safe) ?? "")" + (server.isEmpty ? "" : "&kod=\(server)")
    }
}

/// Kayıtlar "adres ad" ile, birden çok günlüklü sunucuda ayrıca günlüğün kimliğiyle ayrılır (`DiaryLogin.who`).
public func sameAccount(_ who: String, _ other: String) -> Bool {
    func account(_ text: String) -> Substring? { text.lastIndex(of: "\n").map { text[..<$0] } }
    guard let first = account(who) else { return false }
    return first == account(other)
}

public struct PrivacyLine: Sendable {
    public let title: String?
    public let text: String
}

/// Aydınlatma metni; web'deki Privacy.tsx ile aynıdır ve sunucudaki Consent.TEXTS sürümünü taşır.
public func privacyLines(_ info: ConsentInfo) -> [PrivacyLine] {
    [
        PrivacyLine(title: tr("Veri sorumlusu"), text: tr("Sunucuyu işleten kişi. Adı ve başvuru adresi: {0}", info.controller)),
        PrivacyLine(title: tr("Ne saklanır"), text: tr("Eklediğiniz veya telefonun aktardığı şeker, insülin, öğün, bakım, sağlık ölçümü ve belge kayıtları; paylaştığınız kişilerin adı, izinleri ve hangi bölüme ne zaman baktıkları; şifrelerin geri çevrilemeyen özeti; bu metni onayladığınız zaman.")),
        PrivacyLine(title: tr("Sensör hesabınız"), text: tr("Girişi telefonunuzda kalır. Yalnız \"Uzaktan güncelle\" özelliğini siz açarsanız sunucuya da şifreli yazılır; kapatınca silinir.")),
        PrivacyLine(title: tr("Hangi amaçla"), text: tr("Günlüğü, raporu ve sizin girdiğiniz ayarlarla yapılan doz hesabını göstermek için. Reklam veya profil çıkarma için kullanılmaz, satılmaz.")),
        PrivacyLine(title: tr("Nerede durur"), text: tr("{0}. Veri Türkiye dışında olabilir. Kayıtların içeriği şifreli saklanır; sunucuyu işleten kişi anahtara sahip olduğu için teknik olarak açabilir.", info.place)),
        PrivacyLine(title: tr("Kim görür"), text: tr("Günlükte siz ve izin verdiğiniz kişiler. Başka bir kişinin günlüğü ayrı veritabanı alanında ve ayrı anahtarla durur. Aşağıdaki şirketlere yalnız o özelliği kullanırsanız veri gider.")),
        PrivacyLine(title: tr("Yapay zeka"), text: tr("Bu özellik açıksa ABD'deki Anthropic'e şeker, insülin, karbonhidrat ve doz ayarlarınız adınız olmadan gider. Açmadan önce onayınız ayrıca istenir. Öğün fotoğrafından karbonhidrat tahmini isterseniz fotoğraf da oraya gider.")),
        PrivacyLine(title: tr("Bildirimler"), text: tr("Kilit ekranını uzaktan güncellemeyi veya telefona uyarıyı açarsanız şeker değeri ve günlükteki ad, bildirim olarak ABD'deki Apple üzerinden geçer.")),
        PrivacyLine(title: tr("Sensör üreticisi"), text: tr("\"Uzaktan güncelle\" açıksa sunucu, ölçümü almak için sensörünüzün üreticisine veya Nightscout adresinize sizin girişinizle bağlanır. Kayıtlarınızı oraya göndermez.")),
        PrivacyLine(title: tr("Ne kadar"), text: tr("Kayıtlar siz silene kadar durur. Silinen kayıt, yedekler eskiyip silinene kadar en çok 35 gün yedekte kalır.")),
        PrivacyLine(title: tr("Haklarınız"), text: tr("Bilgi, düzeltme, kopya ve bütün günlüğün silinmesini başvuru adresinden isteyebilir, sonuç alamazsanız Kişisel Verileri Koruma Kuruluna şikâyet edebilirsiniz. Onayınızı Paylaşım bölümünden geri alabilirsiniz.")),
        PrivacyLine(title: nil, text: tr("Bu uygulama tıbbi cihaz değildir. Doz kararını siz ve sağlık ekibiniz verirsiniz.")),
    ]
}
