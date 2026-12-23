import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

public struct NightscoutLogin: Codable, Equatable, Sendable {
    public let site: URL
    /// Nightscout yönetim ekranında açılan erişim anahtarı; herkese açık sitede gerekmez.
    public let token: String?

    /// Adres geçersizse veya şifresizse (http) nil döner.
    public init?(site text: String, token: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let full = trimmed.contains("://") ? trimmed : "https://" + trimmed
        guard var parts = URLComponents(string: full), parts.scheme?.lowercased() == "https",
              let host = parts.host, !host.isEmpty else { return nil }
        // Tarayıcıdan kopyalanan adresin sorgu kısmı atılır.
        parts.query = nil
        parts.fragment = nil
        guard let url = parts.url else { return nil }
        site = url
        let key = token.trimmingCharacters(in: .whitespacesAndNewlines)
        self.token = key.isEmpty ? nil : key
    }
}

/// Nightscout'un belgelenmiş REST API'si (v1), yalnız okuma.
final class NightscoutClient: GlucoseSource {
    private let login: NightscoutLogin
    private let send: Transport

    init(login: NightscoutLogin, send: @escaping Transport = defaultTransport()) {
        self.login = login
        self.send = send
    }

    func readings(minutes: Int) async throws -> [GlucoseReading] {
        let since = Int(Date.now.timeIntervalSince1970 - Double(minutes) * 60) * 1000
        var query = [
            URLQueryItem(name: "find[date][$gte]", value: String(since)),
            // Bazı sensörler dakikada bir ölçer.
            URLQueryItem(name: "count", value: String(minutes)),
        ]
        if let token = login.token { query.append(URLQueryItem(name: "token", value: token)) }
        var request = URLRequest(url: login.site.appendingPathComponent("api/v1/entries/sgv.json").appending(queryItems: query))
        request.timeoutInterval = 20
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        let (data, status) = try await perform(request, send)
        switch status {
        case 200: return try parseNightscout(data)
        case 401, 403: throw SourceError.badLogin
        default: throw SourceError.serviceChanged
        }
    }
}

func parseNightscout(_ data: Data) throws -> [GlucoseReading] {
    struct Entry: Decodable { let sgv: Double; let date: Double; let direction: String? }
    guard let entries = try? JSONDecoder().decode([Entry].self, from: data) else { throw SourceError.serviceChanged }
    var times = Set<Double>()
    return entries
        // 13'ten küçük değerler ölçüm değil, sensör hata kodudur. İki yükleyici aynı ölçümü gönderebilir.
        .filter { $0.sgv >= 13 && times.insert($0.date).inserted }
        .map {
            GlucoseReading(time: Date(timeIntervalSince1970: $0.date / 1000), mgdl: Int($0.sgv.rounded()),
                           trend: $0.direction.flatMap(GlucoseReading.Trend.init(name:)))
        }
        .sorted { $0.time < $1.time }
}
