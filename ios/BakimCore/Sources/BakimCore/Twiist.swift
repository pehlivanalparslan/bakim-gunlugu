import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// twiist insiight: takip uygulamasının kullandığı hizmet; giriş Amazon Cognito iledir. Açık kaynaklı Nocturne ile
// aynı uç noktalar ve ikili biçim.

/// 2008-01-01T00:00:00Z; twiist ve Tandem saniyeleri buradan sayar.
let pumpEpoch = 1_199_145_600.0

final class TwiistClient: GlucoseSource {
    private let login: AccountLogin
    private let send: Transport
    private let session = AccountSession<String>()

    init(login: AccountLogin, send: @escaping Transport = defaultTransport()) {
        self.login = login
        self.send = send
    }

    private func signIn() async throws -> String {
        struct Body: Encodable {
            let AuthFlow = "USER_PASSWORD_AUTH"
            let ClientId = "65ev2vbkr2mle7uu4cqkn7ohgl"
            let AuthParameters: [String: String]
        }
        let body = try JSONEncoder().encode(Body(AuthParameters: ["USERNAME": login.email, "PASSWORD": login.password]))
        let (data, status) = try await perform(accountRequest("https://cognito-idp.us-east-1.amazonaws.com/", [
            "Content-Type": "application/x-amz-json-1.1", "X-Amz-Target": "AWSCognitoIdentityProviderService.InitiateAuth",
        ], body: body), send)
        if status == 400 {
            let failure = try Fields(json: data)
            switch failure.text("__type")?.split(separator: "#").last {
            case "NotAuthorizedException": throw failure.text("message")?.contains("attempts exceeded") == true ? SourceError.locked : .badLogin
            case "UserNotFoundException": throw SourceError.badLogin
            case "PasswordResetRequiredException", "UserNotConfirmedException": throw SourceError.actionNeeded
            default: throw SourceError.serviceChanged
            }
        }
        guard status == 200 else { throw SourceError.serviceChanged }
        let answer = try Fields(json: data)
        // Yeni şifre veya ikinci adım isteniyor; kişi bunu twiist'in uygulamasında yapar.
        if answer.text("ChallengeName") != nil { throw SourceError.actionNeeded }
        guard let token = try Fields(answer["AuthenticationResult"]).text("AccessToken") else { throw SourceError.serviceChanged }
        return token
    }

    private func get(_ token: String, _ path: String) async throws -> Data {
        let (data, status) = try await perform(accountRequest("https://follower-service.mytwiistportal.com/pwd/\(path)", [
            "Accept": "*/*", "Authorization": "Bearer \(token)",
            "User-Agent": "twiist insiight/1.0.2 CFNetwork/1568.100.1.2.3 Darwin/24.0.0",
        ]), send)
        if status == 401 { throw AccountSession<String>.Expired() }
        guard status == 200 else { throw SourceError.serviceChanged }
        return data
    }

    func people() async throws -> [AccountLogin.Person] {
        try await session.run(signIn: signIn) { token in
            try Fields.list(json: await self.get(token, "overviews")).map {
                guard let id = $0.text("pwdId").flatMap(UUID.init(uuidString:)) else { throw SourceError.serviceChanged }
                return AccountLogin.Person(id: id.uuidString.lowercased(), name: $0.text("pwdNickname") ?? "")
            }
        }
    }

    func readings(minutes: Int) async throws -> [GlucoseReading] {
        try await session.run(signIn: signIn) { token in
            let since = Date.now.addingTimeInterval(-Double(minutes) * 60)
            return try twiistReadings(await self.get(token, "\(self.login.personId ?? "")/package")).filter { $0.time >= since }
        }
    }
}

func twiistReadings(_ data: Data) throws -> [GlucoseReading] {
    let status = try Fields(Fields(json: data)["status"])
    guard let blob = (try? Fields(status["glucoseHistory"]))?.text("data"), !blob.isEmpty else { return [] }
    let readings = inOrder(try twiistRecords(blob))
    guard let summary = try? Fields(status["summary"]) else { return readings }
    // Yön yalnız özetin saatindeki ölçüme aittir. Dilim yazmıyorsa UTC sayılır; yanlışsa ölçüm bulunmaz, yön yazılmaz.
    let written = summary.text("lastGlucoseDate")
    guard let at = written == nil ? readings.last?.time : zonedTime(written) ?? (try? plainTime(written)) else { return readings }
    let trend = twiistTrend(summary.text("lastGlucoseTrend"))
    return readings.map { abs($0.time.timeIntervalSince(at)) < 30 ? GlucoseReading(time: $0.time, mgdl: $0.mgdl, trend: trend) : $0 }
}

/// Hem "FortyFiveUp" hem "FORTY_FIVE_UP" biçimi görülmüş; tek ok "UP" de yazılır.
private func twiistTrend(_ name: String?) -> GlucoseReading.Trend? {
    switch name?.replacingOccurrences(of: "_", with: "").lowercased() {
    case "doubleup": .doubleUp
    case "singleup", "up": .up
    case "fortyfiveup": .slightUp
    case "flat": .flat
    case "fortyfivedown": .slightDown
    case "singledown", "down": .down
    case "doubledown": .doubleDown
    default: nil
    }
}

/// base64 içinde başlıksız deflate; her kayıt 8 bayt: 2008'den beri saniye ve mg/dL'nin 100 katı.
private func twiistRecords(_ blob: String) throws -> [GlucoseReading] {
    guard let packed = Data(base64Encoded: blob), let plain = try? (packed as NSData).decompressed(using: .zlib) as Data,
          !plain.isEmpty, plain.count % 8 == 0 else { throw SourceError.serviceChanged }
    let bytes = [UInt8](plain)
    func number(_ at: Int) -> UInt32 { (0..<4).reduce(0) { $0 | UInt32(bytes[at + $1]) << (8 * UInt32($1)) } }
    return try stride(from: 0, to: bytes.count, by: 8).compactMap {
        let hundredths = number($0 + 4)
        if hundredths == 0 { return nil }
        // 20'nin altı mg/dL olamaz; birim mmol/L'ye dönmüş olabilir.
        guard (2_000...100_000).contains(hundredths) else { throw SourceError.serviceChanged }
        return GlucoseReading(time: try epoch(pumpEpoch + Double(number($0))), mgdl: clamped(Double(hundredths) / 100), trend: nil)
    }
}
