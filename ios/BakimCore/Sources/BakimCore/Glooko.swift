#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif
import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// Glooko: Omnipod 5 ve birçok pompanın veri yüklediği hizmet. Uç noktalar ve alanlar açık kaynaklı nightscout-connect ve
// Nocturne'den öğrenildi; kod onlardan alınmadı. Uygulama kendini Glooko'nun uygulaması gibi tanıtmaz. Canlı değildir.
// Oturum çerezini URLSession bellekte tutar. Android'deki karşılığı: Glooko.kt.

private let firstGuid = "00000000-0000-0000-0000-000000000000"
private let pageSize = 500
private let pageLimit = 200
private let clockTolerance = 5 * 60.0
/// Veri seyrek değişir; hesap her ekran yenilemesinde sorulmaz.
private let keepFor = 10 * 60.0

actor GlookoClient: InsulinSource {
    /// Oturum açılan sunucunun adresi.
    struct Session: Sendable { let server: String }

    private struct Kept<Value: Sendable>: Sendable {
        let value: Value
        let since, at: Date
    }

    private struct Records: Sendable {
        let boluses: [Bolus]
        let basals: [Basal]
        /// En yeni kaydın bittiği an; kayıt yoksa nil.
        let until: Date?
    }

    private let login: AccountLogin
    private let send: Transport
    private let zone: TimeZone
    private let clock: @Sendable () -> Date
    private let session = AccountSession<Session>()
    private var insulin: Kept<Records>?
    private var glucose: Kept<[GlucoseReading]>?

    init(login: AccountLogin, zone: TimeZone = .current, clock: @escaping @Sendable () -> Date = { .now }, send: @escaping Transport = defaultTransport()) {
        self.login = login
        self.zone = zone
        self.clock = clock
        self.send = send
    }

    /// Hesabın hangi bölgede olduğunu Glooko söyler; söylemezse Avrupa sayılır.
    private nonisolated func server() async throws -> String {
        let email = login.email.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let hash = SHA256.hash(data: Data(email.utf8)).map { String(format: "%02x", $0) }.joined()
        let (data, status) = try await perform(accountRequest("https://global.api.glooko.com/api/v2/users/region?emailHash=\(hash)", [:]), send)
        let base = status == 200 ? (try? Fields(json: data)).flatMap { try? Fields($0["urls"]).text("apiBase") } : nil
        // Şifre yalnız bilinen sunuculara gider; yanıttaki adres olduğu gibi kullanılmaz.
        guard let match = (base ?? "").wholeMatch(of: /https:\/\/(?:([a-z-]+)\.)?(?:patient-)?api\.glooko\.com\/?/) else { return "https://eu.api.glooko.com" }
        switch match.1 {
        case nil, "us": return "https://api.glooko.com"
        case "ca", "de-fr": return "https://\(match.1!).api.glooko.com"
        default: return "https://eu.api.glooko.com"
        }
    }

    private nonisolated func signIn() async throws -> Session {
        let server = try await server()
        let body = try JSONEncoder().encode(["user": ["email": login.email, "password": login.password]])
        let (data, status) = try await perform(accountRequest("\(server)/api/v3/users/sign_in", ["Content-Type": "application/json"], body: body), send)
        switch status {
        case 200..<300: break
        case 401, 403, 422: throw SourceError.badLogin
        case 423, 429: throw SourceError.locked
        default: throw SourceError.serviceChanged
        }
        let answer = try Fields(json: data)
        if ["twoFaRequired", "two_fa_required", "twoFactorRequired"].contains(where: { answer.flag($0) == true }) { throw SourceError.actionNeeded }
        return Session(server: server)
    }

    /// `since` anından beri değişen bütün kayıtlar; sayfa eksik kalırsa hiçbiri döndürülmez.
    private nonisolated func feed(_ session: Session, _ path: String, _ name: String, since: Date) async throws -> [Fields] {
        // Sunucunun saati duvar saatiyle karşılaştırıp karşılaştırmadığı bilinmiyor; bir gün pay bırakılır.
        var at = since.addingTimeInterval(-86_400).formatted(.iso8601)
        var guid = firstGuid
        var rows: [Fields] = []
        var places: [String: Int] = [:]
        for _ in 0..<pageLimit {
            let query = formText(["lastUpdatedAt": at, "lastGuid": guid, "limit": "\(pageSize)", "sendSoftDeleted": "false", "allDevicesFlag": "true"])
            let (data, status) = try await perform(accountRequest("\(session.server)/api/v2/\(path)?\(query)", [:]), send)
            if status == 401 { throw AccountSession<Session>.Expired() }
            guard status == 200 else { throw SourceError.serviceChanged }
            let page = try Fields(json: data)
            let batch = try Fields.list(page[name])
            for row in batch {
                // Sayfalar arasında değişen kaydın son hali geçerlidir.
                if let id = row.text("guid") {
                    if let place = places[id] {
                        rows[place] = row
                        continue
                    }
                    places[id] = rows.count
                }
                rows.append(row)
            }
            let last = page.flag("lastPage")
            if last ?? (batch.count < pageSize) { return rows.filter { $0.flag("softDeleted") != true } }
            guard let nextAt = page.text("lastUpdatedAt"), let nextGuid = page.text("lastGuid"), (nextAt, nextGuid) != (at, guid) else { throw SourceError.serviceChanged }
            (at, guid) = (nextAt, nextGuid)
        }
        throw SourceError.serviceChanged
    }

    private func usable<Value>(_ kept: Kept<Value>?, _ since: Date) -> Value? {
        guard let kept, kept.since <= since, (0...keepFor).contains(clock().timeIntervalSince(kept.at)) else { return nil }
        return kept.value
    }

    func readings(minutes: Int) async throws -> [GlucoseReading] {
        let now = clock()
        let since = now.addingTimeInterval(-Double(minutes) * 60)
        let all: [GlucoseReading]
        if let kept = usable(glucose, since) { all = kept } else {
            all = try await session.run(signIn: signIn) { session in
                inOrder(try await self.feed(session, "cgm/egvs", "egvs", since: since).filter { $0.flag("calculated") != true }.map { row in
                    // Değer her zaman mg/dL'nin yüz katıdır.
                    guard let value = row.number("glucoseValue").map({ $0 / 100 }), (1...1000).contains(value) else { throw SourceError.serviceChanged }
                    return GlucoseReading(time: try self.time(row, "displayTime"), mgdl: clamped(value), trend: glookoTrend(row.text("trendArrow")))
                })
            }
            glucose = Kept(value: all, since: since, at: now)
        }
        return all.filter { $0.time >= since }
    }

    func insulin(from: Date, to: Date) async throws -> InsulinLog {
        let records: Records
        if let kept = usable(insulin, from) { records = kept } else {
            let now = clock()
            records = try await session.run(signIn: signIn) { try await self.read($0, since: from) }
            insulin = Kept(value: records, since: from, at: now)
        }
        return InsulinLog(boluses: records.boluses.filter { $0.time >= from && $0.time < to },
                          basals: records.basals.filter { $0.start < to && ($0.end ?? $0.start) >= from },
                          incomplete: false, from: from, to: min(to, records.until ?? from))
    }

    private nonisolated func read(_ session: Session, since: Date) async throws -> Records {
        func rows(_ path: String, _ name: String) async throws -> [Fields] { try await feed(session, "pumps/\(path)", name, since: since) }
        let extended = try await rows("extended_boluses", "extendedBoluses")
        let shared = Set(extended.compactMap { $0.text("guid") })
        // Yayma bolus iki listede de bulunabilir. Kalemle yapılan hızlı insülin ayrı listededir.
        let plain = try await rows("normal_boluses", "normalBoluses").filter { !shared.contains($0.text("guid") ?? "") }
            + rows("injection_boluses", "injectionBoluses")
        let boluses = try (plain.compactMap { try bolus($0, extended: false) } + extended.compactMap { try bolus($0, extended: true) }).sorted { $0.time > $1.time }
        let basals = layered([
            try await rows("suspend_basals", "suspendBasals").map { try basal($0, "durdurma", suspended: true) },
            try await rows("temporary_basals", "temporaryBasals").map { try basal($0, "gecici") },
            try await rows("scheduled_basals", "scheduledBasals").map { try basal($0, "programli") },
        ])
        let newest = (boluses.map(\.time) + basals.map { $0.end ?? $0.start }).max()
        return Records(boluses: boluses, basals: basals.sorted { $0.start > $1.start }, until: newest.map { min($0, clock()) })
    }

    private nonisolated func units(_ row: Fields, _ name: String) -> Double? { row.number(name).flatMap { $0 >= 0 ? $0 : nil } }

    /// Yalnız karbonhidrat yazılmış kayıt doz değildir.
    private nonisolated func bolus(_ row: Fields, extended: Bool) throws -> Bolus? {
        let given = units(row, "insulinDelivered") ?? units(row, "deliveredUnits")
        let asked = units(row, "programmedUnits").flatMap { $0 > 0 ? $0 : nil }
        if given == 0, asked == nil { return nil }
        let time = try time(row)
        return Bolus(id: id(row, time), time: time, units: given, requested: asked, automatic: false, extended: extended, enteredBy: nil)
    }

    private nonisolated func basal(_ row: Fields, _ kind: String, suspended: Bool = false) throws -> Basal {
        let start = try time(row)
        let seconds = row.number("duration").flatMap { $0 > 0 ? $0.rounded(.down) : nil }
        let rate: Basal.Rate = suspended ? .suspended : units(row, "rate").map(Basal.Rate.unitsPerHour) ?? .unknown
        return Basal(id: "\(kind)-\(id(row, start))", start: start, end: seconds.map(start.addingTimeInterval), rate: rate)
    }

    private nonisolated func id(_ row: Fields, _ time: Date) -> String { row.text("guid") ?? time.formatted(.iso8601) }

    /// Cihazın duvar saati, sonunda Z yazsa da UTC değildir. Yüklendiği andan sonraya yazılmış kayıt, cihazın saatinin ileri
    /// olduğunu gösterir; eski doz yeni görüneceği için hiçbiri kullanılmaz.
    private nonisolated func time(_ row: Fields, _ name: String = "pumpTimestamp") throws -> Date {
        let time = try moment(row.text(name).flatMap { $0.isEmpty ? nil : $0 } ?? row.text("timestamp"), zone)
        let now = clock()
        let uploaded = try row.text("syncTimestamp").map { try moment($0, TimeZone(secondsFromGMT: 0)!) } ?? now
        // Eski kayıtta saat, yolculuk veya yaz saatiyle de kaymış olabilir; yalnız son günün kaydına bakılır.
        if now.timeIntervalSince(time) < 86_400, time.timeIntervalSince(min(uploaded, now)) > clockTolerance { throw SourceError.pumpClock }
        return time
    }
}

private func moment(_ text: String?, _ zone: TimeZone) throws -> Date {
    if let text, text.contains(/[+-]\d\d:?\d\d$/) {
        guard let time = zonedTime(text) else { throw SourceError.serviceChanged }
        return time
    }
    return onWall(try plainTime(text), zone)
}

/// Yön adları büyük-küçük harf ve ayraç bakımından değişebilir.
private func glookoTrend(_ text: String?) -> GlucoseReading.Trend? {
    let name = text?.lowercased().filter(\.isLetter)
    return ["DoubleUp", "SingleUp", "FortyFiveUp", "Flat", "FortyFiveDown", "SingleDown", "DoubleDown"]
        .first { $0.lowercased() == name }.flatMap(GlucoseReading.Trend.init(name:))
}

/// Aynı anda iki bazal uygulanmaz: durdurma ötekileri, geçici bazal programlı bazalı keser. Katmanlar önceliklidir.
func layered(_ layers: [[Basal]]) -> [Basal] {
    var above: [Basal] = []
    for layer in layers {
        let cuts = above.compactMap { basal in basal.end.map { (start: basal.start, end: $0) } }.sorted { $0.start < $1.start }
        var left: [Basal] = []
        var first = 0
        for basal in layer.sorted(by: { $0.start < $1.start }) {
            guard let end = basal.end else {
                left.append(basal)
                continue
            }
            while first < cuts.count, cuts[first].end <= basal.start { first += 1 }
            var start = basal.start
            var part = 0
            func keep(until: Date) {
                guard start < until else { return }
                left.append(Basal(id: part == 0 ? basal.id : "\(basal.id)#\(part)", start: start, end: until, rate: basal.rate))
                part += 1
            }
            for cut in cuts[first...] {
                if cut.start >= end { break }
                keep(until: cut.start)
                start = max(start, cut.end)
            }
            keep(until: end)
        }
        above += left
    }
    return above
}
