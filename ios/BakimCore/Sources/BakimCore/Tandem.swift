#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// Tandem Source: pompanın telefon uygulamasının veri yüklediği site. Açık kaynaklı tconnectsync ile aynı uç noktalar.
// Veri yaklaşık saatte bir yüklenir; canlı değildir.

private struct TandemRegion: Sendable {
    let accounts, source, clientId, callback: String

    static let us = TandemRegion(
        accounts: "https://tdcservices.tandemdiabetes.com/accounts/api", source: "https://source.tandemdiabetes.com",
        clientId: "0oa4wnbvtladeyVZX4h7", callback: "https://sso.tandemdiabetes.com/auth/callback")
    static let elsewhere = TandemRegion(
        accounts: "https://tdcservices.eu.tandemdiabetes.com/accounts/api", source: "https://source.eu.tandemdiabetes.com",
        clientId: "1519e414-eeec-492e-8c5e-97bea4815a10", callback: "https://source.eu.tandemdiabetes.com/authorize/callback")
}

private let tandemSSO = "https://sso.tandemdiabetes.com/"
/// Site tarayıcı dışından gelen isteği geri çevirir.
private let browser = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
/// Dexcom G6, Libre 2, Dexcom G7 ve Libre 3 ölçümleri.
private let cgmEvents = [256, 372, 399, 480]
private let clockTolerance = 5 * 60.0

/// Yönlendirmeler izlendikten sonra varılan adresi de döndürür.
typealias PageTransport = @Sendable (URLRequest) async throws -> (Data, Int, URL?)

private func pageTransport() -> PageTransport {
    // Çerezler bellekte tutulur, diske yazılmaz.
    let session = URLSession(configuration: .ephemeral)
    return { request in
        let (data, response) = try await session.data(for: request)
        return (data, (response as? HTTPURLResponse)?.statusCode ?? 0, response.url)
    }
}

actor TandemClient: GlucoseSource {
    struct Session: Sendable {
        let token, pumperId: String
    }

    private let login: AccountLogin
    private let send: PageTransport
    private let zone: TimeZone
    private let clock: @Sendable () -> Date
    private let session = AccountSession<Session>()
    private var last: (readings: [GlucoseReading], minutes: Int, at: Date)?

    init(login: AccountLogin, zone: TimeZone = .current, clock: @escaping @Sendable () -> Date = { .now }, send: PageTransport? = nil) {
        self.login = login
        self.zone = zone
        self.clock = clock
        self.send = send ?? pageTransport()
    }

    private nonisolated var region: TandemRegion { login.us ? .us : .elsewhere }

    private nonisolated func signIn() async throws -> Session {
        let headers = ["User-Agent": browser, "Referer": tandemSSO]
        _ = try await perform(accountRequest(tandemSSO, headers), send)

        let credentials = try JSONEncoder().encode(["username": login.email, "password": login.password])
        let (answer, status, _) = try await perform(
            accountRequest("\(region.accounts)/login", headers.merging(["Content-Type": "application/json"]) { $1 }, body: credentials), send)
        if status == 400 || status == 401 { throw SourceError.badLogin }
        guard status == 200, let result = try Fields(json: answer).text("status")?.uppercased() else { throw SourceError.serviceChanged }
        guard result == "SUCCESS" else { throw result.contains("LOCK") ? SourceError.locked : .badLogin }

        let verifier = base64URL(Data((0..<48).map { _ in UInt8.random(in: .min ... .max) }))
        let challenge = base64URL(Data(SHA256.hash(data: Data(verifier.utf8))))
        let query = formText([
            "client_id": region.clientId, "response_type": "code", "scope": "openid profile email",
            "redirect_uri": region.callback, "code_challenge": challenge, "code_challenge_method": "S256",
        ])
        let (_, _, page) = try await perform(accountRequest("\(region.accounts)/connect/authorize?\(query)", headers), send)
        guard let page, page.absoluteString.hasPrefix(region.callback + "?"),
              let code = URLComponents(url: page, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "code" })?.value
        else { throw SourceError.serviceChanged }

        let (tokens, tokenStatus, _) = try await perform(formRequest("\(region.accounts)/connect/token", [
            "grant_type": "authorization_code", "client_id": region.clientId, "code": code,
            "redirect_uri": region.callback, "code_verifier": verifier,
        ], headers: headers), send)
        guard tokenStatus == 200 else { throw SourceError.serviceChanged }
        let body = try Fields(json: tokens)
        let parts = (body.text("id_token") ?? "").split(separator: ".", omittingEmptySubsequences: false)
        guard let token = body.text("access_token"), parts.count > 1, let claims = base64URLData(parts[1]),
              let pumperId = try Fields(json: claims).text("pumperId"), pumperId.wholeMatch(of: /[0-9A-Za-z-]+/) != nil
        else { throw SourceError.serviceChanged }
        return Session(token: token, pumperId: pumperId)
    }

    private nonisolated func get(_ session: Session, _ path: String) async throws -> Fields {
        let (data, status, _) = try await perform(accountRequest("\(region.source)/api/reports/bff/\(path)", [
            "Authorization": "Bearer \(session.token)", "User-Agent": browser,
            // Site, isteğin kendi sayfasından gelmesini bekler.
            "Origin": region.source, "Referer": "\(region.source)/",
        ]), send)
        if status == 401 { throw AccountSession<Session>.Expired() }
        guard status == 200 else { throw SourceError.serviceChanged }
        return try Fields(json: data)
    }

    /// Ekran dakikada bir sorar; veri saatte bir değiştiği için site en çok 10 dakikada bir okunur.
    func readings(minutes: Int) async throws -> [GlucoseReading] {
        let now = clock()
        let readings: [GlucoseReading]
        if let last, minutes <= last.minutes, (0...600).contains(now.timeIntervalSince(last.at)) {
            readings = last.readings
        } else {
            readings = try await read(minutes, now)
            last = (readings, minutes, now)
        }
        return readings.filter { $0.time >= now.addingTimeInterval(-Double(minutes) * 60) }
    }

    private func read(_ minutes: Int, _ now: Date) async throws -> [GlucoseReading] {
        try await session.run(signIn: signIn) { session in
            // Eski pompa hesapta kalır; en son veri yükleyen seçilir.
            let pumps = try Fields.list(await self.get(session, "pumper/\(session.pumperId)")["pumps"])
                .compactMap { pump in try pump.text("maxDateOfEvents").map { (pump: pump, newest: try plainTime($0)) } }
            guard let (pump, newest) = pumps.max(by: { $0.newest < $1.newest }) else { return [] }
            try self.checkClock(newest: newest, uploaded: pump.text("lastUploadDate"))
            guard let id = pump.text("assignmentId"), UUID(uuidString: id) != nil else { throw SourceError.serviceChanged }
            let day = utcFormat("yyyy-MM-dd")
            day.timeZone = self.zone
            let query = formText([
                "pumperId": session.pumperId, "startDate": "\(day.string(from: now.addingTimeInterval(-Double(minutes) * 60)))T00:00:00Z",
                "endDate": "\(day.string(from: now))T23:59:59Z", "eventCodes": cgmEvents.map(String.init).joined(separator: ","),
            ])
            return try tandemReadings(await self.get(session, "pump-logs/\(id)?\(query)"), zone: self.zone)
        }
    }

    /// Pompa saati dilimsiz yazar. İleri olan bir pompa saati, bir saatlik ölçümü yeni gösterir; bu yüzden pompanın son
    /// kaydı yükleme anından sonraysa hiçbir değer gösterilmez. Geri olan saat ölçümü eski gösterir, bu güvenli yöndür.
    private nonisolated func checkClock(newest: Date, uploaded: String?) throws {
        guard let uploaded = zonedTime(uploaded) else { throw SourceError.serviceChanged }
        if onWall(newest, zone).timeIntervalSince(uploaded) > clockTolerance { throw SourceError.pumpClock }
    }
}

private func base64URL(_ data: Data) -> String {
    data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
}

private func base64URLData(_ text: Substring) -> Data? {
    let plain = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
    return Data(base64Encoded: plain + String(repeating: "=", count: (4 - plain.count % 4) % 4))
}

/// UTC sayılarak okunmuş duvar saatini `zone` dilimindeki ana çevirir.
private func onWall(_ time: Date, _ zone: TimeZone) -> Date {
    var utc = Calendar(identifier: .gregorian), local = utc
    utc.timeZone = TimeZone(secondsFromGMT: 0)!
    local.timeZone = zone
    return local.date(from: utc.dateComponents([.year, .month, .day, .hour, .minute, .second], from: time)) ?? time
}

func tandemReadings(_ answer: Fields, zone: TimeZone) throws -> [GlucoseReading] {
    /// Pompa sıfırlanınca kayıt numarası baştan başlar, grup artar.
    func order(_ event: Fields) throws -> Double {
        guard let number = event.number("sequenceNumber") else { throw SourceError.serviceChanged }
        return (event.number("sequenceGroup") ?? 0) * 4_294_967_296 + number
    }
    // Pompanın saati değiştirildiyse öncesindeki kayıtların saati bilinemez; yalnız sonrası okunur.
    let changed = try (answer["clockChanges"].map(Fields.list) ?? []).map(order).max() ?? -1
    return inOrder(try Fields.list(answer["events"]).compactMap { event in
        guard let code = event.whole("eventCode"), cgmEvents.contains(code), try order(event) > changed else { return nil }
        let fields = try Fields(event["eventProperties"])
        let value: Int
        switch fields.whole("glucoseValueStatus") {
        case 0:
            let shown = fields.number("currentGlucoseDisplayValue") ?? 0
            guard shown <= 1000 else { throw SourceError.serviceChanged }
            value = clamped(shown)
        case 1: value = 401
        case 2: value = 39
        // Sensörün gösterilmesini istemediği ölçüm.
        default: return nil
        }
        // Sonradan tamamlanan ölçümün kendi saati ayrıdır; kayıttan sonraki bir saat olamaz.
        var time = try plainTime(event.text("pumpDateTime"))
        if let seconds = fields.number("egvTimeStamp"), seconds > 0 {
            let measured = Date(timeIntervalSince1970: pumpEpoch + seconds)
            if measured <= time.addingTimeInterval(clockTolerance) { time = measured }
        }
        return GlucoseReading(time: onWall(time, zone), mgdl: value, trend: tandemTrend(fields.number("rate")))
    })
}

/// Dakikada mg/dL'nin on katı. Uçtaki değer (127) hesaplanamadı demektir.
private func tandemTrend(_ rate: Double?) -> GlucoseReading.Trend? {
    guard let rate, (-100...100).contains(rate) else { return nil }
    return switch rate {
    case 30...: .doubleUp
    case 20...: .up
    case 10...: .slightUp
    case _ where rate > -10: .flat
    case _ where rate > -20: .slightDown
    case _ where rate > -30: .down
    default: .doubleDown
    }
}
