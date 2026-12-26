#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// LibreLinkUp: Abbott'un takip uygulamasının kullandığı, belgelenmemiş hizmet. Abbott haber vermeden değiştirebilir.
// Uç noktalar ve başlıklar açık kaynaklı pylibrelinkup ile aynıdır.

/// Bir LibreLinkUp hesabının takip ettiği tek kişi. Şifre saklanmaz; girişte alınan oturum anahtarı saklanır.
/// Böylece uygulama ve bileşen her yenilemede yeniden giriş yapıp hesabı kilitletmez.
public struct LibreLogin: Codable, Equatable, Sendable, Identifiable {
    public let email: String
    public let person: String
    let patientId: UUID
    let server: URL
    let token: String
    /// Abbott'un her istekte istediği, hesap kimliğinin SHA-256 özeti.
    let accountId: String

    public var id: UUID { patientId }

    /// Hesabın takip ettiği herkes için birer giriş döndürür; liste boş olmaz.
    /// `server` yalnız arayüz testleri içindir.
    public static func signIn(email: String, password: String, server: URL? = nil) async throws -> [LibreLogin] {
        try await signIn(email: email, password: password, server: server, send: defaultTransport())
    }

    static func signIn(email: String, password: String, server: URL? = nil, send: Transport) async throws -> [LibreLogin] {
        struct Login: Decodable {
            struct User: Decodable { let id: String }
            struct Ticket: Decodable { let token: String }
            let redirect: Bool?
            let region: String?
            let user: User?
            let authTicket: Ticket?
        }
        struct Person: Decodable { let patientId: UUID; let firstName: String?; let lastName: String? }

        var server = server ?? URL(string: "https://api-eu.libreview.io")!
        // Hesap başka bölgedeyse sunucu oraya yönlendirir.
        for _ in 0..<3 {
            var request = libreRequest(server, "llu/auth/login")
            request.httpMethod = "POST"
            request.httpBody = try JSONEncoder().encode(["email": email, "password": password])
            let (data, status) = try await perform(request, send)
            let login: Login = try libreData(data, status, signingIn: true)
            if login.redirect == true {
                server = try regionServer(login.region)
                continue
            }
            guard let user = login.user, let token = login.authTicket?.token, !user.id.isEmpty, !token.isEmpty else {
                throw SourceError.serviceChanged
            }
            let accountId = SHA256.hash(data: Data(user.id.utf8)).map { String(format: "%02x", $0) }.joined()
            let (list, listStatus) = try await perform(
                libreRequest(server, "llu/connections", token: token, accountId: accountId), send)
            let people: [Person] = try libreData(list, listStatus)
            guard !people.isEmpty else { throw SourceError.noPerson }
            return people.map {
                let name = [$0.firstName, $0.lastName].compactMap { $0 }.joined(separator: " ").trimmingCharacters(in: .whitespaces)
                return LibreLogin(email: email, person: name.isEmpty ? tr("Adsız") : name, patientId: $0.patientId,
                                  server: server, token: token, accountId: accountId)
            }
        }
        throw SourceError.serviceChanged
    }
}

/// Şifre bu adrese gönderileceği için bölge adı yalnız Abbott'un alan adında kalacak biçimde kabul edilir.
private func regionServer(_ region: String?) throws -> URL {
    guard let region = region?.lowercased(), (2...4).contains(region.count),
          region.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber) }),
          let url = URL(string: region == "ru" ? "https://api.libreview.ru" : "https://api-\(region).libreview.io")
    else { throw SourceError.serviceChanged }
    return url
}

private func libreRequest(_ server: URL, _ path: String, token: String? = nil, accountId: String? = nil) -> URLRequest {
    var request = URLRequest(url: server.appendingPathComponent(path))
    request.timeoutInterval = 20
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.setValue("application/json", forHTTPHeaderField: "Accept")
    request.setValue("no-cache", forHTTPHeaderField: "Cache-Control")
    request.setValue("llu.ios", forHTTPHeaderField: "product")
    // Abbott eski sürümleri 403 ve durum 920 ile reddeder; yanıttaki minimumVersion buraya yazılır.
    request.setValue("4.16.0", forHTTPHeaderField: "version")
    if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
    if let accountId { request.setValue(accountId, forHTTPHeaderField: "Account-Id") }
    return request
}

private struct LibreStatus: Decodable { let status: Int }

private struct LibrePending: Decodable {
    struct Payload: Decodable { let step: Step }
    struct Step: Decodable { let type: String }
    let data: Payload
}

private struct LibreBody<T: Decodable>: Decodable { let data: T }

/// Hata, HTTP 200 yanıtının içindeki `status` alanında da gelebilir.
private func libreData<T: Decodable>(_ data: Data, _ http: Int, signingIn: Bool = false) throws -> T {
    let decoder = JSONDecoder()
    let status = (try? decoder.decode(LibreStatus.self, from: data))?.status
    if http == 401 { throw signingIn ? SourceError.badLogin : .sessionEnded }
    // Veri okurken gelen 429 geçicidir; sorgu aralığı açılarak yeniden denenir.
    if signingIn, http == 429 || status == 429 { throw SourceError.locked }
    guard http == 200 else { throw SourceError.serviceChanged }
    // Kullanım koşulu, gizlilik metni veya e-posta onayı bekliyor; onayı kişi Abbott'un uygulamasında verir.
    if (try? decoder.decode(LibrePending.self, from: data)) != nil { throw SourceError.actionNeeded }
    if signingIn, status == 2 { throw SourceError.badLogin }
    guard status == 0, let body = try? decoder.decode(LibreBody<T>.self, from: data) else { throw SourceError.serviceChanged }
    return body.data
}

final class LibreLinkUpClient: GlucoseSource {
    private let login: LibreLogin
    private let send: Transport

    init(login: LibreLogin, send: @escaping Transport = defaultTransport()) {
        self.login = login
        self.send = send
    }

    /// LibreLinkUp en çok yaklaşık son 12 saati verir.
    func readings(minutes: Int) async throws -> [GlucoseReading] {
        let path = "llu/connections/\(login.patientId.uuidString.lowercased())/graph"
        let (data, status) = try await perform(
            libreRequest(login.server, path, token: login.token, accountId: login.accountId), send)
        let since = Date.now.addingTimeInterval(-Double(minutes) * 60)
        return try libreReadings(libreData(data, status)).filter { $0.time >= since }
    }
}

struct LibreGraph: Decodable {
    struct Item: Decodable {
        let FactoryTimestamp: String
        let ValueInMgPerDl: Double
        let TrendArrow: Int?
        let isHigh: Bool?
        let isLow: Bool?
    }
    struct Connection: Decodable { let glucoseMeasurement: Item? }
    let connection: Connection
    let graphData: [Item]?
}

/// Son ölçüm grafikten ayrı gelir ve yön yalnız ondadır. Bozuk tek bir kayıt sessizce atlanmaz, bütün yanıt reddedilir.
func libreReadings(_ graph: LibreGraph) throws -> [GlucoseReading] {
    let format = DateFormatter()
    format.locale = Locale(identifier: "en_US_POSIX")
    // FactoryTimestamp UTC'dir; Timestamp ise telefonun saatiyle yazılır ve saat dilimi içermez.
    format.timeZone = TimeZone(secondsFromGMT: 0)
    format.dateFormat = "M/d/yyyy h:mm:ss a"
    let trends: [Int: GlucoseReading.Trend] = [1: .down, 2: .slightDown, 3: .flat, 4: .slightUp, 5: .up]

    var byTime: [Date: GlucoseReading] = [:]
    for item in (graph.graphData ?? []) + [graph.connection.glucoseMeasurement].compactMap({ $0 }) {
        guard let time = format.date(from: item.FactoryTimestamp), (0...1000).contains(item.ValueInMgPerDl) else {
            throw SourceError.serviceChanged
        }
        var value = Int(item.ValueInMgPerDl.rounded())
        // Sensör sınırının dışında değer sınırda kalır ve işaretlenir; diğer kaynaklar gibi 39 ve 401 yazılır.
        if item.isLow == true, value <= 40 { value = 39 }
        if item.isHigh == true, value >= 400 { value = 401 }
        guard value > 0 else { throw SourceError.serviceChanged }
        byTime[time] = GlucoseReading(time: time, mgdl: value, trend: item.TrendArrow.flatMap { trends[$0] })
    }
    return byTime.values.sorted { $0.time < $1.time }
}
