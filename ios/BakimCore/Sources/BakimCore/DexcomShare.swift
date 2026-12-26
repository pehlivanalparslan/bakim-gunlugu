import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// Dexcom Share: Follow'un da veri aldığı, belgelenmemiş hizmet. Dexcom haber vermeden değiştirebilir.
// Uç noktalar ve uygulama kimlikleri açık kaynaklı pydexcom ile aynıdır.

public enum DexcomRegion: String, CaseIterable, Codable, Sendable {
    case outsideUS, us, japan

    public var title: String {
        switch self {
        case .outsideUS: tr("Türkiye ve diğer ülkeler")
        case .us: tr("ABD")
        case .japan: tr("Japonya")
        }
    }

    var baseURL: URL {
        switch self {
        case .outsideUS: URL(string: "https://shareous1.dexcom.com/ShareWebServices/Services")!
        case .us: URL(string: "https://share2.dexcom.com/ShareWebServices/Services")!
        case .japan: URL(string: "https://share.dexcom.jp/ShareWebServices/Services")!
        }
    }

    var applicationId: String {
        self == .japan ? "d8665ade-9673-4e27-9ff6-92db4ce13d13" : "d89443d2-327c-4a6f-89e5-496bbb0317db"
    }
}

/// Sensörü takan kişinin Dexcom hesabı; Follow hesabı değil.
public struct DexcomCredentials: Codable, Equatable, Sendable {
    public let username: String
    public let password: String
    public let region: DexcomRegion

    public init(username: String, password: String, region: DexcomRegion) {
        self.username = username
        self.password = password
        self.region = region
    }
}

private let trendNames = [
    "None", "DoubleUp", "SingleUp", "FortyFiveUp", "Flat", "FortyFiveDown", "SingleDown", "DoubleDown",
    "NotComputable", "RateOutOfRange",
]

private struct ShareReading: Decodable {
    let time: Date
    let value: Int
    let trend: String?

    enum CodingKeys: String, CodingKey { case WT, DT, Value, Trend }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        value = try c.decode(Int.self, forKey: .Value)
        // Eski yanıtlarda yön sayı, yenilerde addır.
        if let number = try? c.decode(Int.self, forKey: .Trend) {
            trend = trendNames.indices.contains(number) ? trendNames[number] : nil
        } else {
            trend = try? c.decode(String.self, forKey: .Trend)
        }
        // "Date(1766498400000)" veya "/Date(1766498400000+0300)/": sayı UTC'dir, ek yalnız saat dilimidir.
        let text = try (try? c.decode(String.self, forKey: .WT)) ?? c.decode(String.self, forKey: .DT)
        guard let open = text.firstIndex(of: "("),
              let ms = Double(text[text.index(after: open)...].prefix { $0.isNumber }), ms > 0
        else { throw SourceError.serviceChanged }
        time = Date(timeIntervalSince1970: ms / 1000)
    }
}

/// Ölçümler eskiden yeniye döner. Bozuk tek bir kayıt sessizce atlanmaz, bütün yanıt reddedilir.
func parseShareReadings(_ data: Data) throws -> [GlucoseReading] {
    guard let raw = try? JSONDecoder().decode([ShareReading].self, from: data) else { throw SourceError.serviceChanged }
    return raw.map { GlucoseReading(time: $0.time, mgdl: $0.value, trend: $0.trend.flatMap(GlucoseReading.Trend.init(name:))) }.sorted { $0.time < $1.time }
}

private struct SessionExpired: Error {}

actor DexcomShareClient: GlucoseSource {
    private let credentials: DexcomCredentials
    private let baseURL: URL
    private let send: Transport
    private var session: String?

    /// `baseURL` yalnız testler içindir; verilmezse bölgenin sunucusu kullanılır.
    init(credentials: DexcomCredentials, baseURL: URL? = nil, send: @escaping Transport = defaultTransport()) {
        self.credentials = credentials
        self.baseURL = baseURL ?? credentials.region.baseURL
        self.send = send
    }

    /// Son `minutes` dakikanın ölçümleri. Süresi dolan oturum bir kez yenilenir.
    func readings(minutes: Int) async throws -> [GlucoseReading] {
        for _ in 0..<2 {
            let id = try await signIn()
            do { return try await fetch(id, minutes) } catch is SessionExpired { session = nil }
        }
        throw SourceError.serviceChanged
    }

    private func signIn() async throws -> String {
        if let session { return session }
        let account = try await identifier("General/AuthenticatePublisherAccount", ["accountName": credentials.username])
        let id = try await identifier("General/LoginPublisherAccountById", ["accountId": account])
        session = id
        return id
    }

    private func identifier(_ path: String, _ fields: [String: String]) async throws -> String {
        var body = fields
        body["password"] = credentials.password
        body["applicationId"] = credentials.region.applicationId
        let data = try await post(path, body: body)
        guard let text = try? JSONDecoder().decode(String.self, from: data), let id = UUID(uuidString: text) else {
            throw SourceError.serviceChanged
        }
        // Sıfırlardan oluşan kimlik, hesabın bulunamadığı anlamına gelir.
        guard id != UUID(uuidString: "00000000-0000-0000-0000-000000000000") else { throw SourceError.badLogin }
        return text
    }

    private func fetch(_ id: String, _ minutes: Int) async throws -> [GlucoseReading] {
        let data = try await post("Publisher/ReadPublisherLatestGlucoseValues", query: [
            URLQueryItem(name: "sessionId", value: id),
            URLQueryItem(name: "minutes", value: String(minutes)),
            URLQueryItem(name: "maxCount", value: String(max(1, minutes / 5))),
        ], body: [:])
        return try parseShareReadings(data)
    }

    private func post(_ path: String, query: [URLQueryItem] = [], body: [String: String]) async throws -> Data {
        var url = baseURL.appendingPathComponent(path)
        if !query.isEmpty { url.append(queryItems: query) }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.timeoutInterval = 20
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.httpBody = try JSONEncoder().encode(body)
        let (data, status) = try await perform(request, send)
        guard status == 200 else { throw shareError(data) }
        return data
    }
}

private func shareError(_ data: Data) -> any Error {
    struct Body: Decodable { let Code: String?; let Message: String? }
    let body = try? JSONDecoder().decode(Body.self, from: data)
    let message = body?.Message ?? ""
    switch body?.Code {
    case "SessionIdNotFound", "SessionNotValid": return SessionExpired()
    case "AccountPasswordInvalid": return SourceError.badLogin
    case "SSO_AuthenticateMaxAttemptsExceeded": return SourceError.locked
    case "SSO_InternalError" where message.contains("Cannot Authenticate by Account"): return SourceError.badLogin
    case "InvalidArgument" where message.contains("accountName") || message.contains("password"): return SourceError.badLogin
    default: return SourceError.serviceChanged
    }
}
