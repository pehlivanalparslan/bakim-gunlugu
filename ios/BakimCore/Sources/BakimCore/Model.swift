import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// contract/openapi.yaml ile aynı tipler. Sayı alanı yoksa nil kalır; sıfır varsayılmaz.
public struct Source: Decodable, Sendable { public let kind: String; public let name: String }

public struct MergedRecord: Decodable, Sendable {
    public let source: Source
    public let sourceEventId: String
    public let receivedAt: String
    public let status: String
    public let deliveredUnits: Double?
}

public struct CareEvent: Decodable, Identifiable, Sendable {
    public let type: String
    public let id: String
    public let sourceEventId: String
    public let source: Source
    public let effectiveAt: String
    public let receivedAt: String
    public let verification: String
    public let unit: String?
    public let value: Int?
    public let name: String?
    public let consumedCarbsG: Double?
    public let delivery: String?
    public let status: String?
    public let requestedUnits: Double?
    public let deliveredUnits: Double?
    public let countedUnits: Double?
    public let rateUnitsPerHour: Double?
    public let endsAt: String?
    public let possibleDuplicateOf: String?
    public let mergedFrom: [MergedRecord]?
    public let carriedOver: Bool?
    public let splitEstimate: Bool?
    public let separateConfirmable: Bool?
    public let separateFrom: String?

    public var isGlucose: Bool { type == "sensor" || type == "fingerstick" }
}

public struct Gap: Decodable, Sendable { public let code: String; public let count: Int? }

public struct Summary: Decodable, Sendable {
    public let total: Double?
    public let bolus: Double?
    public let microbolus: Double?
    public let basal: Double?
    public let lastBolusId: String?
    public let estimated: Bool?
    public let gaps: [Gap]
}

public struct DayView: Decodable, Sendable {
    public let day: String
    public let today: String
    public let now: String
    public let summary: Summary
    public let events: [CareEvent]
}

public func parseDay(_ data: Data) throws -> DayView { try JSONDecoder().decode(DayView.self, from: data) }

public func fetchDay(baseURL: URL, day: String) async throws -> DayView {
    var request = URLRequest(url: baseURL.appendingPathComponent("api/v1/days/\(day)"))
    request.timeoutInterval = 10
    // Sağlık kaydı görünümü diskte önbelleğe alınmaz.
    request.cachePolicy = .reloadIgnoringLocalCacheData
    let (data, response) = try await URLSession(configuration: .ephemeral).data(for: request)
    guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
    return try parseDay(data)
}

/// Kullanıcının "ayrı doz" onayını kaydeder veya geri alır.
public func sendSeparate(baseURL: URL, id: String, otherId: String, separate: Bool) async throws {
    let url = baseURL.appending(components: "api", "v1", "insulin", id, "separate-from", otherId)
    var request = URLRequest(url: url)
    request.httpMethod = separate ? "PUT" : "DELETE"
    request.timeoutInterval = 10
    let (_, response) = try await URLSession(configuration: .ephemeral).data(for: request)
    guard (response as? HTTPURLResponse)?.statusCode == 204 else { throw URLError(.badServerResponse) }
}
