import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// Eversense NOW: takip uygulamasının kullandığı hizmet. Açık kaynaklı Esel, EversenseKit ve Nocturne ile aynı uç noktalar.

final class EversenseClient: GlucoseSource {
    private let login: AccountLogin
    private let send: Transport
    private let session = AccountSession<String>()

    init(login: AccountLogin, send: @escaping Transport = defaultTransport()) {
        self.login = login
        self.send = send
    }

    private func signIn() async throws -> String {
        let server = login.us ? "https://usiamapi.eversensedms.com" : "https://ousiamapialpha.eversensedms.com"
        let (data, status) = try await perform(formRequest("\(server)/connect/token", [
            // Uygulamanın herkeste aynı olan kimliği; kişiye ait bir sır değildir.
            "grant_type": "password", "client_id": "eversenseMMAAndroid", "client_secret": "6ksPx#]~wQ3U",
            "username": login.email, "password": login.password,
        ]), send)
        if status == 400 || status == 401, let failure = try? Fields(json: data) {
            // 5005: üç hatalı şifreden sonra hesap 30 dakika kilitli.
            if failure.number("error_code") == 5005 { throw SourceError.locked }
            if failure.text("error") == "invalid_grant" { throw SourceError.badLogin }
        }
        guard status == 200, let token = try Fields(json: data).text("access_token"), !token.isEmpty else { throw SourceError.serviceChanged }
        return token
    }

    private func get(_ token: String, _ path: String) async throws -> [Fields] {
        let server = login.us ? "https://usapialpha.eversensedms.com" : "https://ousalphaapiservices.eversensedms.com"
        let (data, status) = try await perform(accountRequest("\(server)/api/care/\(path)", ["Authorization": "Bearer \(token)"]), send)
        if status == 401 { throw AccountSession<String>.Expired() }
        guard status == 200 else { throw SourceError.serviceChanged }
        return try Fields.list(json: data)
    }

    private func id(_ person: Fields) throws -> String {
        guard let id = person.whole("UserID"), id > 0 else { throw SourceError.serviceChanged }
        return String(id)
    }

    func people() async throws -> [AccountLogin.Person] {
        try await session.run(signIn: signIn) { token in
            try await self.get(token, "GetFollowingPatientList").map {
                let name = [$0.text("FirstName"), $0.text("LastName")].compactMap { $0 }.joined(separator: " ")
                return AccountLogin.Person(id: try self.id($0), name: name.allSatisfy(\.isWhitespace) ? $0.text("UserName") ?? "" : name)
            }
        }
    }

    func readings(minutes: Int) async throws -> [GlucoseReading] {
        try await session.run(signIn: signIn) { token in
            guard let person = try await self.get(token, "GetFollowingPatientList").first(where: { try self.id($0) == self.login.personId }) else {
                throw SourceError.noPerson
            }
            let latest = try eversenseReading(person.number("CurrentGlucose"), person.text("CGTime"), person.whole("GlucoseTrend"))
            let id = try self.id(person)
            let now = Date.now
            let since = now.addingTimeInterval(-Double(minutes) * 60)
            let history = try await historyOrNone {
                let format = utcFormat("yyyy-MM-dd'T'HH:mm:ss")
                let query = formText(["UserID": id, "startDate": format.string(from: since), "endDate": format.string(from: now.addingTimeInterval(300))])
                return try await self.get(token, "GetFollowingUserSensorGlucose?\(query)")
                    // 1: sensör ölçümü; aynı listede kalibrasyon ve parmak ucu ölçümleri de vardır.
                    .filter { $0.number("EventTypeID") == 1 && $0.flag("Deleted") != true && $0.flag("IsValid") != false }
                    .compactMap { try eversenseReading($0.number("Value"), $0.text("EventDate"), nil) }
            }
            return withLatest(history, latest).filter { $0.time >= since }
        }
    }
}

/// Değer her zaman mg/dL, saat UTC'dir. 0 ve 65535 "ölçüm yok" demektir; 40 altı ve 400 üstü, sensörün LO ve HI'ıdır.
private func eversenseReading(_ value: Double?, _ time: String?, _ trend: Int?) throws -> GlucoseReading? {
    if value == 0 || value == 65535 { return nil }
    guard let value, (1...1000).contains(value) else { throw SourceError.serviceChanged }
    // 6 ve 7'nin hangisinin çok hızlı düşüş olduğu bölgeye göre değişir; ters yön göstermektense yön yazılmaz.
    let arrows: [Int: GlucoseReading.Trend] = [1: .down, 2: .slightDown, 3: .flat, 4: .slightUp, 5: .up]
    return GlucoseReading(time: try plainTime(time), mgdl: clamped(value), trend: trend.flatMap { arrows[$0] })
}
