import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// Medtrum EasyFollow: takip uygulamasının kullandığı hizmet. Açık kaynaklı nightscout-easyview ve easyview-easyfollow
// ile aynı uç noktalar.

final class MedtrumClient: GlucoseSource {
    /// Oturum çerezdedir; çerezi URLSession taşır.
    private struct Cookie: Sendable {}
    private typealias Expired = AccountSession<Cookie>.Expired

    private let login: AccountLogin
    private let send: Transport
    private let session = AccountSession<Cookie>()

    init(login: AccountLogin, send: @escaping Transport = defaultTransport()) {
        self.login = login
        self.send = send
    }

    private static let server = "https://easyview.medtrum.eu/mobile/ajax"

    private func signIn() async throws -> Cookie {
        let (data, status) = try await perform(formRequest("\(Self.server)/login", [
            "apptype": "Follow", "user_name": login.email, "password": login.password, "platform": "google", "user_type": "M",
        ]), send)
        if status == 401 || status == 403 { throw SourceError.badLogin }
        guard status == 200 else { throw SourceError.serviceChanged }
        if try Fields(json: data).text("res") == "ERR" { throw SourceError.badLogin }
        return Cookie()
    }

    private func get(_ path: String) async throws -> Fields {
        let (data, status) = try await perform(accountRequest("\(Self.server)/\(path)", [:]), send)
        if status == 401 || status == 403 { throw Expired() }
        guard status == 200 else { throw SourceError.serviceChanged }
        let body = try Fields(json: data)
        if body.text("res") == "ERR" { throw Expired() }
        return body
    }

    private func followed() async throws -> [Fields] { try await get("logindata")["monitorlist"].map(Fields.list) ?? [] }

    func people() async throws -> [AccountLogin.Person] {
        try await session.run(signIn: signIn) { _ in
            try await self.followed().map { person in
                guard let id = person.text("username"), !id.isEmpty else { throw SourceError.serviceChanged }
                let name = [person.text("alias"), person.text("real_name")].compactMap { $0 }.first { !$0.allSatisfy(\.isWhitespace) }
                return AccountLogin.Person(id: id, name: name ?? id)
            }
        }
    }

    func readings(minutes: Int) async throws -> [GlucoseReading] {
        try await session.run(signIn: signIn) { _ in
            guard let person = try await self.followed().first(where: { $0.text("username") == self.login.personId }) else { throw SourceError.noPerson }
            let latest = try (try? Fields(person["sensor_status"])).flatMap {
                try medtrumReading(normal: $0.number("status") == 3, $0.number("glucose"), $0.number("updateTime"), $0.whole("glucoseRate"))
            }
            let now = Date.now
            let since = now.addingTimeInterval(-Double(minutes) * 60)
            let history = try await historyOrNone {
                let format = utcFormat("yyyy-MM-dd HH:mm:ss")
                let query = formText(["flag": "sg", "st": format.string(from: since), "et": format.string(from: now.addingTimeInterval(60)),
                                      "user_name": self.login.personId ?? ""])
                // Oturum az önce kabul edildi; burada gelen hata geçmişle ilgilidir.
                let answer: Fields
                do { answer = try await self.get("download?\(query)") } catch is Expired { throw SourceError.serviceChanged }
                guard let records = answer["data"] as? [Any] else { throw SourceError.serviceChanged }
                return try records.compactMap(medtrumRecord)
            }
            return withLatest(history, latest).filter { $0.time >= since }
        }
    }
}

/// [kimlik, saat, akım, şeker, durum, yön]; durum C: normal, H: ısınıyor, XC: kalibrasyon istiyor.
private func medtrumRecord(_ record: Any) throws -> GlucoseReading? {
    guard let fields = record as? [Any], fields.count >= 6 else { throw SourceError.serviceChanged }
    func number(_ i: Int) -> Double? { (fields[i] as? NSNumber)?.doubleValue ?? (fields[i] as? String).flatMap(Double.init) }
    return try medtrumReading(normal: fields[4] as? String == "C", number(3), number(1), number(5).flatMap { Int(exactly: $0) })
}

/// Şeker mmol/L gelir ve sensör en çok 22,2 gösterir. Daha büyük sayı birimin değiştiğini gösterir; çevrilmez, reddedilir.
private func medtrumReading(normal: Bool, _ mmol: Double?, _ time: Double?, _ rate: Int?) throws -> GlucoseReading? {
    if !normal || mmol == 0 { return nil }
    guard let mmol, (0.5...30).contains(mmol) else { throw SourceError.serviceChanged }
    let arrows: [Int: GlucoseReading.Trend] = [0: .flat, 8: .flat, 1: .slightUp, 2: .up, 3: .doubleUp, 4: .slightDown, 5: .down, 6: .doubleDown]
    return GlucoseReading(time: try epoch(time), mgdl: clamped(mmol * 18), trend: rate.flatMap { arrows[$0] })
}
