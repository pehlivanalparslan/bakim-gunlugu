import Foundation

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
    /// Kullanıcının elle girdiği kayıt; düzeltilebilir ve silinebilir.
    public let editable: Bool?

    public var isGlucose: Bool { type == "sensor" || type == "fingerstick" }
}

public struct Gap: Decodable, Sendable { public let code: String; public let count: Int? }

public struct Summary: Decodable, Sendable {
    public let total: Double?
    public let bolus: Double?
    public let microbolus: Double?
    public let basal: Double?
    /// Kalemle verilen uzun etkili insülin; kaydı yoksa nil.
    public let longActing: Double?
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
    /// Bu kişiyle paylaşılmayan türler: "glucose", "insulin", "meals". Eksikleri "kayıt yok" anlamına gelmez.
    public let hidden: [String]?
    /// Eski sunucu göndermez.
    public let overview: DayOverview?
    /// Kişinin belirlediği aralık; belirlenmediyse, şeker paylaşılmıyorsa veya sunucu eskiyse nil.
    public let target: Target?

    public func shares(_ kind: String) -> Bool { hidden?.contains(kind) != true }
    /// Paylaşılmayanların adları; hepsi paylaşılıyorsa nil.
    public var hiddenText: String? {
        guard let hidden, !hidden.isEmpty else { return nil }
        let names = ["glucose": tr("şeker değerleri"), "insulin": tr("insülin kayıtları"), "meals": tr("öğünler")]
        return hidden.map { names[$0] ?? $0 }.joined(separator: ", ")
    }
}

/// Günün özeti; sunucu hesaplar. Paylaşılmayan veya bilinmeyen alan nil kalır, sıfır olmaz.
public struct DayOverview: Decodable, Equatable, Sendable {
    public let readings, averageMgDl, lowestMgDl, highestMgDl, meals: Int?
    public let carbsG: Double?
    public let mealsWithoutCarbs: Int?

    /// Karbonhidratı yazılmamış öğün varsa toplam en az değerdir.
    public var carbs: String? { carbsG.map { (mealsWithoutCarbs ?? 0) > 0 ? tr("en az {0}", formatNumber($0)) : formatNumber($0) } }
}

/// Son 30 günde en az iki kez yenen; karbonhidrat en son yazılan miktardır.
public struct FrequentMeal: Decodable, Equatable, Sendable {
    public let name: String
    public let carbsG: Double?
    public let times: Int

    /// Karbonhidratı hiç yazılmamış öğün sıfır görünmez.
    public var label: String { "\(name), \(carbsG.map { "\(formatNumber($0)) g" } ?? tr("miktar yok"))" }
}

public func parseDay(_ data: Data) throws -> DayView { try JSONDecoder().decode(DayView.self, from: data) }
