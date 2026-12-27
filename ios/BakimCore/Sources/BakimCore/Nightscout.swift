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
final class NightscoutClient: InsulinSource, LoopStatusSource {
    /// Tek yanıtta istenen en çok tedavi kaydı. 5 dakikada bir mikrobolus ve bazal günde yaklaşık 600 kayıttır.
    static let treatmentLimit = 2000

    /// Döngü ve sensör 5 dakikada bir yazar; bundan eski son kayıt aktarımın durduğunu gösterir.
    static let live: TimeInterval = 15 * 60

    /// Kayıtlar tahmin eğrisi de taşır; son durum için birkaç saatlik kayıt yeter.
    static let statusLimit = 36

    private let login: NightscoutLogin
    private let site: URL
    private let send: Transport

    init(login: NightscoutLogin, baseURL: URL? = nil, send: @escaping Transport = defaultTransport()) {
        self.login = login
        site = baseURL ?? login.site
        self.send = send
    }

    func readings(minutes: Int) async throws -> [GlucoseReading] {
        let since = Int(Date.now.timeIntervalSince1970 - Double(minutes) * 60) * 1000
        return try parseNightscout(try await get("entries/sgv.json", [
            URLQueryItem(name: "find[date][$gte]", value: String(since)),
            // Bazı sensörler dakikada bir ölçer.
            URLQueryItem(name: "count", value: String(minutes)),
        ]))
    }

    func insulin(from: Date, to: Date) async throws -> InsulinLog {
        // Aralıktan önce başlayıp süren bazal ve onu bitiren sonraki kayıt da gelsin diye iki yandan 12 saat fazla istenir.
        let margin: TimeInterval = 12 * 3600
        let formatter = ISO8601DateFormatter()
        let data = try await get("treatments.json", [
            URLQueryItem(name: "find[created_at][$gte]", value: formatter.string(from: from.addingTimeInterval(-margin))),
            URLQueryItem(name: "find[created_at][$lte]", value: formatter.string(from: to.addingTimeInterval(margin))),
            URLQueryItem(name: "count", value: String(Self.treatmentLimit)),
        ])
        let now = Date.now
        // Eski günler tamamlanmıştır; son dakikaların bilindiği ayrıca sınanır.
        let log = try parseTreatments(data, since: from, to: to, now: now, limit: Self.treatmentLimit)
        guard now.timeIntervalSince(to) <= Self.live else { return log }
        let newest = [try await lastUpload(now), log.boluses.first?.time, log.basals.first?.start].compactMap(\.self).max() ?? from
        if now.timeIntervalSince(newest) <= Self.live { return log }
        return InsulinLog(boluses: log.boluses, basals: log.basals, incomplete: log.incomplete, from: from, to: newest)
    }

    /// Kayıtları siteye yazan uygulama durmuşsa "doz yok" ile "doz bilinmiyor" ayrılamaz. Loop ve OpenAPS türevleri her
    /// çalışmada durum yazar; onlar yoksa (xDrip+ ile CareLink gibi) aynı köprüden gelen son şeker ölçümüne bakılır.
    private func lastUpload(_ now: Date) async throws -> Date? {
        let since = now.addingTimeInterval(-3 * 86_400)
        var statuses: [Date] = []
        for kind in ["loop", "openaps"] {
            let data = try await get("devicestatus.json", [
                URLQueryItem(name: "find[created_at][$gte]", value: ISO8601DateFormatter().string(from: since)),
                URLQueryItem(name: "find[\(kind)][$exists]", value: "true"),
                URLQueryItem(name: "count", value: "1"),
            ])
            statuses += try Fields.list(json: data).compactMap { zonedTime($0.text("created_at")) }
        }
        if let newest = statuses.max() { return newest }
        let data = try await get("entries/sgv.json", [
            URLQueryItem(name: "find[date][$gte]", value: String(Int(since.timeIntervalSince1970) * 1000)),
            URLQueryItem(name: "count", value: "1"),
        ])
        return try Fields.list(json: data).compactMap { $0.number("date").map { Date(timeIntervalSince1970: $0 / 1000) } }.max()
    }

    func loopStatus(now: Date) async throws -> LoopStatus {
        func since(_ length: TimeInterval) -> URLQueryItem {
            URLQueryItem(name: "find[created_at][$gte]", value: ISO8601DateFormatter().string(from: now.addingTimeInterval(-length)))
        }
        // Yanıt yeniden eskiye gelir. Aynı yere telefonun pil kaydı gibi başka durumlar da yazılır; yalnız Loop ve OpenAPS kayıtları istenir.
        var statuses: [Data] = []
        for kind in ["loop", "openaps"] {
            statuses.append(try await get("devicestatus.json", [
                since(LoopStatus.lookback),
                URLQueryItem(name: "find[\(kind)][$exists]", value: "true"),
                URLQueryItem(name: "count", value: String(Self.statusLimit)),
            ]))
        }
        let changes = try await get("treatments.json", [
            since(LoopStatus.changeLookback),
            // Sorgudaki / işaretleri Nightscout'ta düzenli ifadedir.
            URLQueryItem(name: "find[eventType]", value: "/^(Sensor|Site) /"),
            URLQueryItem(name: "count", value: "50"),
        ])
        return try parseLoopStatus(statuses, changes: changes, now: now)
    }

    private func get(_ path: String, _ items: [URLQueryItem]) async throws -> Data {
        var query = items
        if let token = login.token { query.append(URLQueryItem(name: "token", value: token)) }
        var request = URLRequest(url: site.appendingPathComponent("api/v1/" + path).appending(queryItems: query))
        request.timeoutInterval = 20
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        let (data, status) = try await perform(request, send)
        switch status {
        case 200: return data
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

/// Tedavi kaydı. Alanların çoğunu kaydı yazan uygulama seçer (Loop, AndroidAPS, elle giriş…), bu yüzden hepsi isteğe bağlıdır.
private struct Treatment: Decodable {
    let id: String
    let time: Date?
    let eventType: String
    let insulin, programmed, carbs, rate, percent, minutes: Double?
    let automatic, extended, deleted: Bool
    let enteredBy: String?

    private enum Key: String, CodingKey {
        case _id, identifier, syncIdentifier, created_at, timestamp, eventType, insulin, programmed, carbs
        case absolute, rate, percent, duration, automatic, isSMB, type, isValid, enteredBy
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Key.self)
        func text(_ key: Key) -> String? { try? c.decode(String.self, forKey: key) }
        func flag(_ key: Key) -> Bool? { try? c.decode(Bool.self, forKey: key) }
        // Bazı uygulamalar sayıyı metin olarak yazar.
        func number(_ key: Key) -> Double? {
            let value = (try? c.decode(Double.self, forKey: key)) ?? text(key).flatMap(Double.init)
            return value.flatMap { $0.isFinite ? $0 : nil }
        }
        eventType = text(.eventType) ?? ""
        time = (text(.created_at) ?? text(.timestamp)).flatMap(parseISO)
        // Aynı kayıt iki kez yüklenirse uygulamanın verdiği kimlik aynı kalır, Nightscout'unki değişir.
        id = text(.syncIdentifier) ?? text(.identifier) ?? text(._id) ?? "\(eventType)-\(text(.created_at) ?? "")"
        insulin = number(.insulin)
        programmed = number(.programmed)
        carbs = number(.carbs)
        rate = number(.absolute) ?? number(.rate)
        percent = number(.percent)
        minutes = number(.duration)
        let type = text(.type)?.lowercased()
        automatic = flag(.automatic) == true || flag(.isSMB) == true || type == "smb" || eventType == "SMB"
        extended = eventType == "Combo Bolus" || type == "square" || type == "dual"
        deleted = flag(.isValid) == false
        enteredBy = text(.enteredBy).flatMap { $0.isEmpty ? nil : $0 }
    }

    var isTempBasal: Bool { eventType.contains("Temp Basal") }
    var isSuspend: Bool { eventType.contains("Suspend") }
    var isResume: Bool { eventType.contains("Resume") }

    var isBolus: Bool {
        if isTempBasal { return false }
        if insulin ?? 0 > 0 || programmed != nil { return true }
        // Yalnız karbonhidrat içeren "Meal Bolus" bir öğün kaydıdır.
        return (eventType.contains(tr("Bolus")) || eventType == "SMB") && carbs ?? 0 == 0
    }
}

func parseISO(_ text: String) -> Date? {
    let formatter = ISO8601DateFormatter()
    if let date = formatter.date(from: text) { return date }
    formatter.formatOptions.insert(.withFractionalSeconds)
    return formatter.date(from: text)
}

func parseTreatments(_ data: Data, since: Date, to: Date, now: Date, limit: Int) throws -> InsulinLog {
    guard let all = try? JSONDecoder().decode([Treatment].self, from: data) else { throw SourceError.serviceChanged }
    let insulinRecords = all.filter { !$0.deleted && ($0.isBolus || $0.isTempBasal || $0.isSuspend || $0.isResume) }
    var ids = Set<String>()
    let records = insulinRecords
        .compactMap { record in record.time.map { (time: $0, record: record) } }
        // Henüz başlamamış kayıt gösterilmez; küçük saat farkına izin verilir.
        .filter { $0.time <= now.addingTimeInterval(5 * 60) }
        .sorted { $0.time > $1.time }
        .filter { ids.insert($0.record.id).inserted }

    let boluses = records.filter { $0.record.isBolus && $0.time >= since }.map { time, record in
        // Nightscout v1 sıfırı saklamaz; eksik veya sıfır gelen miktar bu yüzden "bilinmiyor" sayılır.
        Bolus(id: record.id, time: time, units: record.insulin.flatMap { $0 > 0 ? $0 : nil }, requested: record.programmed,
              automatic: record.automatic, extended: record.extended, enteredBy: record.enteredBy)
    }

    var basals: [Basal] = []
    /// Bir sonraki bazal olayının başlangıcı; yeni kayıt eskisinin yerine geçer.
    var next: Date?
    for (time, record) in records where !record.isBolus {
        defer { next = time }
        if record.isResume { continue }
        let planned = record.isSuspend ? nil : time.addingTimeInterval((record.minutes ?? 0) * 60)
        let end = [planned, next].compactMap { $0 }.min()
        // Süresi sıfır olan kayıt, önceki geçici bazalı bitirir.
        if let end, end <= max(time, since) { continue }
        let rate: Basal.Rate = if record.isSuspend { .suspended }
            else if let units = record.rate { .unitsPerHour(units) }
            else if let percent = record.percent { .percent(percent) }
            else { .unknown }
        basals.append(Basal(id: record.id, start: time, end: end, rate: rate))
    }
    return InsulinLog(boluses: boluses, basals: basals,
                      incomplete: all.count >= limit || insulinRecords.contains { $0.time == nil }, from: since, to: to)
}
