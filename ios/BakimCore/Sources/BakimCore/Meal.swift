import Foundation

public struct Portion: Decodable, Hashable, Sendable {
    public let label: String
    public let grams: Double
}

public struct Food: Decodable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let carbsPer100g: Double
    public let margin: Double
    public let portions: [Portion]
}

/// Fotoğrafı inceleyen servis; `test` fotoğrafa bakmaz, uydurma sonuç verir.
public enum PhotoService: String, Decodable, Sendable { case none, test, claude }

/// Karbonhidrat tahmininin yiyecek tablosu ve belirsizlik payları; sunucudan gelir.
public struct FoodTable: Decodable, Sendable {
    public let photo: PhotoService
    public let weighedMargin: Double
    public let photoMargin: Double
    public let foods: [Food]

    /// Türkçe harf yazılmasa da bulur; adı aramayla başlayan önce gelir.
    public func search(_ text: String) -> [Food] {
        let wanted = plain(text.trimmingCharacters(in: .whitespacesAndNewlines))
        if wanted.isEmpty { return [] }
        let found = foods.filter { plain($0.name).contains(wanted) }
        let first = found.filter { plain($0.name).hasPrefix(wanted) }
        return Array((first + found.filter { !plain($0.name).hasPrefix(wanted) }).prefix(8))
    }
}

private func plain(_ text: String) -> String {
    text.lowercased(with: Locale(identifier: "tr_TR")).folding(options: .diacriticInsensitive, locale: nil)
        .replacingOccurrences(of: "ı", with: "i")
}

public struct PhotoItem: Decodable, Sendable {
    public let food: String?
    public let name: String
    public let grams: Double
    public let carbsPer100g: Double
    public let margin: Double
}

public struct PhotoResult: Decodable, Sendable {
    public let test: Bool
    public let items: [PhotoItem]
}

/// Miktarın nasıl belirlendiği; belirsizlik payı buna bağlıdır.
public enum AmountUnit: Hashable, Sendable {
    case photo, weighed, portion(Portion)

    public var label: String {
        switch self {
        case .photo: tr("gram, tahmin")
        case .weighed: tr("gram, tartıldı")
        case .portion(let portion): "\(portion.label) (\(formatNumber(portion.grams)) g)"
        }
    }
}

/// Karbonhidrat ve olabileceği aralık, gram.
public struct CarbEstimate: Equatable, Sendable {
    public let carbs: Double
    public let low: Double
    public let high: Double

    /// "56"
    public var amount: String { String(Int(carbs.rounded())) }
    /// "36–76"
    public var range: String { "\(Int(low.rounded()))–\(Int(high.rounded()))" }

    /// Payların hepsi aynı yöne sapabilir; bu yüzden aralıklar toplanır. Bir miktar bile okunamazsa toplam yoktur.
    init?(_ picks: [FoodPick], _ table: FoodTable) {
        let parts = picks.compactMap { $0.estimate(table) }
        if picks.isEmpty || parts.count < picks.count { return nil }
        self.init(carbs: parts.map(\.carbs).reduce(0, +), low: parts.map(\.low).reduce(0, +), high: parts.map(\.high).reduce(0, +))
    }

    init(carbs: Double, low: Double, high: Double) {
        self.carbs = carbs
        self.low = low
        self.high = high
    }
}

/// Tahmine katılan yiyecek.
public struct FoodPick: Equatable, Sendable {
    public let name: String
    public let carbsPer100g: Double
    public let margin: Double
    public let portions: [Portion]
    public var amount: String
    public private(set) var unit: AmountUnit
    /// Fotoğraftan geldi.
    public let seen: Bool
    /// Uydurma sonuçtan geldi; miktarı düzeltilse de öyle kalır.
    public let test: Bool

    public init(_ food: Food) {
        name = food.name
        carbsPer100g = food.carbsPer100g
        margin = food.margin
        portions = food.portions
        amount = food.portions.isEmpty ? "" : "1"
        unit = food.portions.first.map(AmountUnit.portion) ?? .weighed
        seen = false
        test = false
    }

    init(_ item: PhotoItem, _ table: FoodTable, test: Bool) {
        name = item.name
        carbsPer100g = item.carbsPer100g
        margin = item.margin
        portions = table.foods.first { $0.id == item.food }?.portions ?? []
        amount = formatNumber(item.grams)
        unit = .photo
        seen = true
        self.test = test
    }

    /// Kullanıcının seçebileceği birimler.
    public var units: [AmountUnit] { portions.map(AmountUnit.portion) + [.weighed] }

    /// Miktar okunamazsa nil.
    public func estimate(_ table: FoodTable) -> CarbEstimate? {
        guard let number = parseNumber(amount) else { return nil }
        let grams: Double, spread: Double
        switch unit {
        case .portion(let portion): (grams, spread) = (number * portion.grams, margin)
        case .weighed: (grams, spread) = (number, table.weighedMargin)
        case .photo: (grams, spread) = (number, max(margin, table.photoMargin))
        }
        let carbs = grams * carbsPer100g / 100
        return CarbEstimate(carbs: carbs, low: carbs * (1 - spread), high: carbs * (1 + spread))
    }

    /// Gramdan grama geçince yazılan sayı kalır, porsiyona geçince 1 olur.
    public mutating func change(to next: AmountUnit) {
        if case .portion = next { amount = "1" } else if case .portion = unit { amount = "" }
        unit = next
    }
}

/// Karbonhidrat tahmininde seçilenler.
public struct MealEstimate: Sendable {
    public let table: FoodTable
    public var picks: [FoodPick] = []
    /// Son seçilen, küçültülmüş fotoğraf; yalnız bellektedir.
    public internal(set) var photo: Data?

    public var total: CarbEstimate? { CarbEstimate(picks, table) }
    public var test: Bool { picks.contains(where: \.test) }
}
