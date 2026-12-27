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
/// Bolusun verilişi (280) ve bazal hızı (279); yazmayan pompada bolus sonu (20, 21) ve hız değişikliği (3) kullanılır.
private let insulinEvents = [280, 279, 20, 21, 3]
private let clockTolerance = 5 * 60.0
/// Ekran dakikada bir sorar; veri saatte bir değiştiği için site en çok 10 dakikada bir okunur.
private let keepFor = 600.0
/// Site bir istekte en çok dört haftayı verir.
private let pageDays = 28
private let day = 86_400.0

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

actor TandemClient: InsulinSource {
    struct Session: Sendable {
        let token, pumperId: String
    }

    private let login: AccountLogin
    private let send: PageTransport
    private let zone: TimeZone
    private let clock: @Sendable () -> Date
    private let session = AccountSession<Session>()
    private var last: (readings: [GlucoseReading], minutes: Int, at: Date)?
    private var kept: (records: TandemInsulin, since: Date, at: Date)?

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

    func readings(minutes: Int) async throws -> [GlucoseReading] {
        let now = clock()
        let readings: [GlucoseReading]
        if let last, minutes <= last.minutes, (0...keepFor).contains(now.timeIntervalSince(last.at)) {
            readings = last.readings
        } else {
            readings = try await read(minutes, now)
            last = (readings, minutes, now)
        }
        return readings.filter { $0.time >= now.addingTimeInterval(-Double(minutes) * 60) }
    }

    func insulin(from: Date, to: Date) async throws -> InsulinLog {
        let now = clock()
        if let kept, kept.since <= from, (0...keepFor).contains(now.timeIntervalSince(kept.at)) { return kept.records.log(from: from, to: to) }
        let records = try await session.run(signIn: signIn) { try await self.readInsulin($0, from) }
        kept = (records, from, now)
        return records.log(from: from, to: to)
    }

    private func read(_ minutes: Int, _ now: Date) async throws -> [GlucoseReading] {
        try await session.run(signIn: signIn) { session in
            guard let (pump, newest) = try await self.pumps(session).first else { return [] }
            _ = try self.checkClock(newest: newest, uploaded: pump.text("lastUploadDate"))
            return try tandemReadings(await self.logs(session, pump, since: now.addingTimeInterval(-Double(minutes) * 60), cgmEvents), zone: self.zone)
        }
    }

    private nonisolated func readInsulin(_ session: Session, _ from: Date) async throws -> TandemInsulin {
        let pumps = try await pumps(session)
        guard let (pump, newest) = pumps.first else { return TandemInsulin(boluses: [], basals: [], until: nil) }
        let uploaded = try checkClock(newest: newest, uploaded: pump.text("lastUploadDate"))
        // Gece yarısını aşan bolusun ve süren bazalın başı da okunur; yoksa aynı doz iki güne iki ayrı saatle yazılırdı.
        var records = try tandemInsulin(await logs(session, pump, since: from.addingTimeInterval(-day), insulinEvents), zone: zone,
                                        until: min(onWall(newest, zone), uploaded, clock()))
        // Değiştirilen pompanın dozları burada yoktur; o günler eksik sayılır.
        records.otherPumpUntil = pumps.dropFirst().first.map { onWall($0.newest, zone) }
        return records
    }

    /// En son veri yükleyen başta; eski pompa da hesapta kalır.
    private nonisolated func pumps(_ session: Session) async throws -> [(pump: Fields, newest: Date)] {
        try Fields.list(await get(session, "pumper/\(session.pumperId)")["pumps"])
            .compactMap { pump in try pump.text("maxDateOfEvents").map { (pump: pump, newest: try plainTime($0)) } }
            .sorted { $0.newest > $1.newest }
    }

    private nonisolated func logs(_ session: Session, _ pump: Fields, since: Date, _ codes: [Int]) async throws -> TandemLogs {
        guard let id = pump.text("assignmentId"), UUID(uuidString: id) != nil else { throw SourceError.serviceChanged }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let format = utcFormat("yyyy-MM-dd")
        format.timeZone = zone
        let today = calendar.startOfDay(for: clock())
        var first = calendar.startOfDay(for: since)
        var answers: [Fields] = []
        while first <= today {
            guard let last = calendar.date(byAdding: .day, value: pageDays - 1, to: first), let next = calendar.date(byAdding: .day, value: pageDays, to: first)
            else { throw SourceError.serviceChanged }
            let query = formText([
                "pumperId": session.pumperId, "startDate": "\(format.string(from: first))T00:00:00Z",
                "endDate": "\(format.string(from: min(last, today)))T23:59:59Z", "eventCodes": codes.map(String.init).joined(separator: ","),
            ])
            answers.append(try await get(session, "pump-logs/\(id)?\(query)"))
            first = next
        }
        return try TandemLogs(answers, codes)
    }

    /// Pompa saati dilimsiz yazar. İleri olan bir pompa saati, bir saatlik ölçümü yeni gösterir; bu yüzden pompanın son
    /// kaydı yükleme anından sonraysa hiçbir değer gösterilmez. Geri olan saat ölçümü eski gösterir, bu güvenli yöndür.
    private nonisolated func checkClock(newest: Date, uploaded: String?) throws -> Date {
        guard let uploaded = zonedTime(uploaded) else { throw SourceError.serviceChanged }
        if onWall(newest, zone).timeIntervalSince(uploaded) > clockTolerance { throw SourceError.pumpClock }
        return uploaded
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
func onWall(_ time: Date, _ zone: TimeZone) -> Date {
    var utc = Calendar(identifier: .gregorian), local = utc
    utc.timeZone = TimeZone(secondsFromGMT: 0)!
    local.timeZone = zone
    return local.date(from: utc.dateComponents([.year, .month, .day, .hour, .minute, .second], from: time)) ?? time
}

/// Pompa sıfırlanınca kayıt numarası baştan başlar, grup artar.
private func order(_ event: Fields) throws -> Double {
    guard let number = event.number("sequenceNumber") else { throw SourceError.serviceChanged }
    return (event.number("sequenceGroup") ?? 0) * 4_294_967_296 + number
}

/// Pompanın kayıtları, pompanın yazdığı sırayla.
struct TandemLogs {
    /// Saati bilinen kayıtlar.
    let events: [Fields]
    /// Pompanın saati sonradan değiştirildiği için ne zaman olduğu bilinemeyen kayıtlar.
    let undated: [Fields]

    init(_ answers: [Fields], _ codes: [Int]) throws {
        // Saatin birkaç dakikalık düzeltilmesi sayılmaz. Tarih değişikliğinde bu iki alan yoktur.
        let changes = try answers.flatMap { try $0["clockChanges"].map(Fields.list) ?? [] }.filter { change in
            let fields = (try? Fields(change["eventProperties"])) ?? change
            guard let before = fields.number("timePrior"), let after = fields.number("timeAfter") else { return true }
            return abs(after - before) > clockTolerance * 1000
        }
        let changed = try changes.map(order).max() ?? -1
        var seen = Set<Double>()
        let all = try answers.flatMap { try Fields.list($0["events"]) }
            .filter { $0.whole("eventCode").map(codes.contains) ?? false }.map { (order: try order($0), event: $0) }
            .filter { seen.insert($0.order).inserted }.sorted { $0.order < $1.order }
        undated = all.filter { $0.order <= changed }.map(\.event)
        events = all.filter { $0.order > changed }.map(\.event)
    }
}

struct TandemInsulin: Sendable {
    let boluses: [Bolus]
    let basals: [Basal]
    /// Kayıtların geldiği son an; pompa hiç veri yüklemediyse nil.
    let until: Date?
    /// Saati bilinemeyen dozların yazdığı saatler.
    var undated: [Date] = []
    /// Hesaptaki önceki pompanın son kaydı.
    var otherPumpUntil: Date?

    func log(from: Date, to: Date) -> InsulinLog {
        InsulinLog(boluses: boluses.filter { $0.time >= from && $0.time < to },
                   basals: basals.filter { $0.start < to && ($0.end ?? $0.start) >= from },
                   incomplete: otherPumpUntil.map { $0 > from } ?? false
                       || undated.contains { $0 > from.addingTimeInterval(-day) && $0 < to.addingTimeInterval(day) },
                   from: from, to: min(to, until ?? from))
    }
}

func tandemInsulin(_ logs: TandemLogs, zone: TimeZone, until: Date) throws -> TandemInsulin {
    struct Record {
        let code: Int?
        let at: Date
        let order: Double
        let fields: Fields
        let bolusId: String?

        // 65535 "yazılmadı" demektir.
        func thousandths(_ name: String) -> Double? { fields.number(name).flatMap { (0..<65_535).contains($0) ? $0 / 1000 : nil } }
        func units(_ name: String) -> Double? { fields.number(name).flatMap { $0 >= 0 ? ($0 * 1000).rounded() / 1000 : nil } }
    }
    func wall(_ event: Fields) throws -> Date { onWall(try plainTime(event.text("pumpDateTime")), zone) }
    let records = try logs.events.map { event in
        let fields = try Fields(event["eventProperties"])
        let code = event.whole("eventCode")
        var bolusId: String?
        if let code, [280, 20, 21].contains(code) {
            guard let number = fields.whole("bolusId") else { throw SourceError.serviceChanged }
            // Bolus numarası pompa sıfırlanınca baştan başlar.
            bolusId = "bolus-\(event.whole("sequenceGroup") ?? 0)-\(number)"
        }
        return Record(code: code, at: try wall(event), order: try order(event), fields: fields, bolusId: bolusId)
    }

    let delivered = Dictionary(grouping: records.filter { $0.code == 280 }) { $0.bolusId ?? "" }
    var boluses = delivered.compactMap { id, events -> Bolus? in
        guard let first = events.first, let last = events.last else { return nil }
        let now = last.thousandths("requestedNow"), later = last.thousandths("requestedLater")
        return Bolus(id: id, time: first.at,
                     // Bitmemiş bolusun ne kadarının verileceği bilinmez.
                     units: last.fields.whole("bolusDeliveryStatus") == 0 ? last.thousandths("deliveredTotal") : nil,
                     requested: now == nil && later == nil ? nil : (now ?? 0) + (later ?? 0),
                     automatic: last.fields.whole("bolusSource") == 7, extended: (later ?? 0) > 0, enteredBy: nil)
    }
    for record in records where record.code == 20 || record.code == 21 {
        guard let id = record.bolusId, delivered[id] == nil else { continue }
        let extended = record.code == 21
        boluses.append(Bolus(id: extended ? "\(id)-yayma" : id, time: record.at, units: record.units("insulinDelivered"),
                             requested: record.units("insulinRequested"), automatic: false, extended: extended, enteredBy: nil))
    }

    var rates = records.filter { $0.code == 279 }
    if rates.isEmpty { rates = records.filter { $0.code == 3 } }
    let basals = rates.indices.compactMap { i -> Basal? in
        let record = rates[i]
        // Hız bir sonraki kayda kadar sürer; sonuncusunun bittiği yer bilinmez, yalnız kayıtların geldiği ana kadar yazılır.
        let end = i + 1 < rates.count ? rates[i + 1].at : until
        guard end > record.at else { return nil }
        let hourly = record.code == 3 ? record.units("commandedBasalRate") : record.thousandths("commandedRate")
        let rate: Basal.Rate = record.fields.whole("commandedRateSource") == 0 ? .suspended : hourly.map(Basal.Rate.unitsPerHour) ?? .unknown
        return Basal(id: "bazal-\(Int(record.order))", start: record.at, end: end, rate: rate)
    }
    return TandemInsulin(boluses: boluses.sorted { $0.time > $1.time }, basals: basals.sorted { $0.start > $1.start }, until: until,
                         undated: try logs.undated.map(wall))
}

func tandemReadings(_ logs: TandemLogs, zone: TimeZone) throws -> [GlucoseReading] {
    inOrder(try logs.events.compactMap { event in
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
