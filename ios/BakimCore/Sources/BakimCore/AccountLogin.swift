import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// Eversense, Medtrum, twiist, Tandem ve Glooko: e-posta ve şifreyle girilen, belgelenmemiş hizmetler. Hiçbiri gerçek bir
// hesapla denenmedi. Uç noktalar her istemcinin başında yazan açık kaynaklı projelerle aynıdır; kod onlardan alınmadı.
// Yalnız okurlar. Birimi veya saati kesin olmayan yanıt gösterilmez, reddedilir. Android'deki karşılığı: AccountLogin.kt.

/// Oturumları kısa sürdüğü için şifre de saklanır. `personId` takip edilen kişidir; kendi hesabıysa boştur.
public struct AccountLogin: Codable, Equatable, Sendable {
    public let vendor: Vendor
    public let email: String
    let password: String
    let us: Bool
    public var person: String?
    var personId: String?

    func makeSource() -> any GlucoseSource {
        switch vendor {
        case .eversense: EversenseClient(login: self)
        case .medtrum: MedtrumClient(login: self)
        case .twiist: TwiistClient(login: self)
        case .tandem: TandemClient(login: self)
        case .glooko: GlookoClient(login: self)
        case .dexcom, .libre, .nightscout, .health: preconditionFailure("\(vendor) bu girişi kullanmaz")
        }
    }

    /// Hesabın takip ettiği herkes için birer giriş döndürür; liste boş olmaz.
    public static func findPeople(_ vendor: Vendor, email: String, password: String, us: Bool) async throws -> [SourceLogin] {
        if vendor == .libre { return try await LibreLogin.signIn(email: email, password: password).map(SourceLogin.libre) }
        return try await findPeople(vendor, email: email, password: password, us: us, send: defaultTransport())
    }

    static func findPeople(_ vendor: Vendor, email: String, password: String, us: Bool, send: @escaping Transport) async throws -> [SourceLogin] {
        let login = AccountLogin(vendor: vendor, email: email, password: password, us: us)
        let people: [Person]
        switch vendor {
        case .eversense: people = try await EversenseClient(login: login, send: send).people()
        case .medtrum: people = try await MedtrumClient(login: login, send: send).people()
        case .twiist: people = try await TwiistClient(login: login, send: send).people()
        case .dexcom, .libre, .nightscout, .tandem, .glooko, .health: preconditionFailure("\(vendor) kişi listesi vermez")
        }
        guard !people.isEmpty else { throw SourceError.noPerson }
        return people.map {
            var found = login
            let name = $0.name.trimmingCharacters(in: .whitespacesAndNewlines)
            (found.person, found.personId) = (name.isEmpty ? tr("Adsız") : name, $0.id)
            return .account(found)
        }
    }

    struct Person: Sendable {
        let id: String
        let name: String
    }
}

/// Oturumu saklar; süresi dolarsa bir kez yeniden giriş yapar.
actor AccountSession<Session: Sendable> {
    /// İstek, oturum geçersiz olduğu için reddedildi.
    struct Expired: Error {}

    private var session: Session?

    func run<T: Sendable>(signIn: @Sendable () async throws -> Session, _ block: @Sendable (Session) async throws -> T) async throws -> T {
        for _ in 0..<2 {
            let current: Session
            if let session { current = session } else {
                current = try await signIn()
                session = current
            }
            do { return try await block(current) } catch is Expired { session = nil }
        }
        throw SourceError.serviceChanged
    }
}

func formText(_ fields: KeyValuePairs<String, String>) -> String {
    let plain = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
    return fields.map { "\($0)=\($1.addingPercentEncoding(withAllowedCharacters: plain) ?? "")" }.joined(separator: "&")
}

func accountRequest(_ url: String, _ headers: [String: String], body: Data? = nil) throws -> URLRequest {
    guard let url = URL(string: url) else { throw SourceError.serviceChanged }
    var request = URLRequest(url: url)
    request.timeoutInterval = 20
    request.setValue("application/json", forHTTPHeaderField: "Accept")
    for (name, value) in headers { request.setValue(value, forHTTPHeaderField: name) }
    if let body {
        request.httpMethod = "POST"
        request.httpBody = body
    }
    return request
}

func formRequest(_ url: String, _ fields: KeyValuePairs<String, String>, headers: [String: String] = [:]) throws -> URLRequest {
    try accountRequest(url, headers.merging(["Content-Type": "application/x-www-form-urlencoded"]) { $1 }, body: Data(formText(fields).utf8))
}

/// Bir JSON nesnesi. Projeler aynı alanı farklı büyük-küçük harfle, sayıyı bazen metin olarak yazar.
struct Fields {
    private let raw: [String: Any]

    init(_ value: Any?) throws {
        guard let raw = value as? [String: Any] else { throw SourceError.serviceChanged }
        self.raw = raw
    }

    init(json data: Data) throws { try self.init(try? JSONSerialization.jsonObject(with: data)) }

    static func list(_ value: Any?) throws -> [Fields] {
        guard let items = value as? [Any] else { throw SourceError.serviceChanged }
        return try items.map(Fields.init)
    }

    static func list(json data: Data) throws -> [Fields] { try list(try? JSONSerialization.jsonObject(with: data)) }

    subscript(name: String) -> Any? {
        let value = raw[name] ?? raw.first { $0.key.caseInsensitiveCompare(name) == .orderedSame }?.value
        return value is NSNull ? nil : value
    }

    func text(_ name: String) -> String? { self[name].flatMap { $0 as? String ?? ($0 as? NSNumber)?.stringValue } }
    func number(_ name: String) -> Double? { text(name).flatMap(Double.init).flatMap { $0.isFinite ? $0 : nil } }
    func flag(_ name: String) -> Bool? { self[name].flatMap { ($0 as? NSNumber)?.boolValue ?? ($0 as? String).map { $0 == "true" } } }
    func whole(_ name: String) -> Int? { number(name).flatMap { Int(exactly: $0.rounded(.towardZero)) } }
}

/// Son ölçüm geçmişten ayrı gelir ve yön yalnız ondadır. Geçmişte de varsa iki kez sayılmaz; ikisinin saati birkaç
/// saniye ayrı yazılabilir.
func withLatest(_ history: [GlucoseReading], _ latest: GlucoseReading?) -> [GlucoseReading] {
    guard let latest else { return inOrder(history) }
    return inOrder(history.filter { abs($0.time.timeIntervalSince(latest.time)) >= 60 } + [latest])
}

func inOrder(_ readings: [GlucoseReading]) -> [GlucoseReading] {
    Dictionary(readings.map { ($0.time, $0) }) { $1 }.values.sorted { $0.time < $1.time }
}

/// Geçmiş okunamazsa son ölçüm yine gösterilir.
func historyOrNone(_ block: () async throws -> [GlucoseReading]) async throws -> [GlucoseReading] {
    do { return try await block() } catch SourceError.serviceChanged { return [] }
}

/// Milisaniye yerine saniye gönderen veya bozuk saatler güncel ölçüm sanılmasın.
func epoch(_ seconds: Double?) throws -> Date {
    guard let seconds, (1.4e9...4e9).contains(seconds) else { throw SourceError.serviceChanged }
    return Date(timeIntervalSince1970: seconds.rounded(.down))
}

/// Sensör 40–400 dışında sayı vermez; sınır dışı 39 ve 401 yazılır.
func clamped(_ value: Double) -> Int {
    let value = Int(value.rounded(.toNearestOrAwayFromZero))
    return value < 40 ? 39 : value > 400 ? 401 : value
}

func utcFormat(_ pattern: String) -> DateFormatter {
    let format = DateFormatter()
    format.locale = Locale(identifier: "en_US_POSIX")
    format.timeZone = TimeZone(secondsFromGMT: 0)
    format.dateFormat = pattern
    return format
}

/// Dilimi yazılmamış saat, UTC sayılarak okunur; saniyenin kesri atılır.
func plainTime(_ text: String?) throws -> Date {
    guard let text, let match = text.wholeMatch(of: /(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(\.\d+)?Z?/),
          let time = utcFormat("yyyy-MM-dd'T'HH:mm:ss").date(from: String(match.1)) else { throw SourceError.serviceChanged }
    return time
}

/// Dilimi yazılmış saat; dilim yoksa nil.
func zonedTime(_ text: String?) -> Date? {
    guard let text else { return nil }
    return ISO8601DateFormatter().date(from: text.replacing(/\.\d+/, with: ""))
}
