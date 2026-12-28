import Foundation

/// Sensörden uzaktaki iPhone için: kişisel günlüğün sunucusu kaynağı okur ve her yeni ölçümü Apple üzerinden yollar.
/// Kaynağın girişi telefondan yalnız kullanıcı bunu açarsa çıkar ve yalnız kendi sunucusuna gider.
public struct LivePushRequest: Codable, Equatable, Sendable {
    /// Sunucudaki LiveSource.Login ile aynı alanlar.
    struct Login: Codable, Equatable, Sendable {
        var vendor: String
        var username, password, region: String?
        var server: URL?
        var token, accountId: String?
        var patientId: UUID?
        var site: URL?
    }

    let login: Login
    let person: String?
    /// iOS bununla uygulama açılmadan yeni canlı etkinlik başlatır.
    public let startToken: String?

    /// Sunucu kaynağı okuyamıyorsa nil; giriş telefondan çıkmaz.
    public init?(_ source: SourceLogin, person: String? = nil, startToken: String?) {
        var login = Login(vendor: source.vendor.rawValue)
        switch source {
        case .dexcom(let d):
            (login.username, login.password, login.region) = (d.username, d.password, d.region.rawValue)
        case .libre(let l):
            (login.server, login.token, login.accountId, login.patientId) = (l.server, l.token, l.accountId, l.patientId)
        case .account, .health: return nil
        case .nightscout(let n):
            (login.site, login.token) = (n.site, n.token)
        }
        self.login = login
        self.person = person ?? source.person
        self.startToken = startToken
    }
}

public protocol LivePushServer: Sendable {
    /// Telefonun abone olacağı Apple yayın kanalını döndürür.
    func startLivePush(_ request: LivePushRequest) async throws -> String
    func stopLivePush() async throws
}

extension DiaryClient: LivePushServer {
    public func startLivePush(_ request: LivePushRequest) async throws -> String {
        struct Reply: Decodable { let channel: String }
        let reply = try await send("PUT", ["live-push"], body: JSONEncoder().encode(request))
        guard reply.status == 200 else { throw failure(reply) }
        let body: Reply = try decode(reply.body)
        return body.channel
    }

    public func stopLivePush() async throws {
        let reply = try await send("DELETE", ["live-push"])
        guard reply.status == 204 else { throw failure(reply) }
    }
}

extension DayModel {
    /// `request` nil ise sunucudaki güncellemeyi kapatır ve girişi siler. Oturum kapalıysa saklı şifreyle yeniden açılır.
    /// `other`: birden çok günlüklü sunucuda sensörün günlüğü; ekranda başkası açık olabilir.
    public func livePush(_ request: LivePushRequest?, diary other: String? = nil) async throws -> String? {
        try await ask { diary in
            guard let server = (other.map { diary.open($0) } ?? diary) as? any LivePushServer else { throw DiaryError(tr("Önce Günlük sekmesinden kişisel günlüğe bağlanın.")) }
            guard let request else {
                try await server.stopLivePush()
                return nil
            }
            return try await server.startLivePush(request)
        }
    }
}

/// Şeker uyarısını ve haberleri telefonun uyanmasını beklemeden sunucu göndersin diye verilen ayar. `profiles` nil ise şeker uyarısı istenmez.
public struct PhoneAlertsRequest: Codable, Equatable, Sendable {
    let token, zone: String
    let news: Bool
    let profiles: AlertProfiles?

    public init(token: String, news: Bool, profiles: AlertProfiles?, zone: TimeZone = .current) {
        self.token = token
        self.zone = zone.identifier
        self.news = news
        self.profiles = profiles
    }
}

public protocol PhoneAlertsServer: Sendable {
    func savePhoneAlerts(_ request: PhoneAlertsRequest) async throws
}

extension DiaryClient: PhoneAlertsServer {
    public func savePhoneAlerts(_ request: PhoneAlertsRequest) async throws {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        let reply = try await send("PUT", ["phone-alerts"], body: encoder.encode(request))
        guard reply.status == 204 else { throw failure(reply) }
    }
}
