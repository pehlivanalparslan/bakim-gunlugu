import Foundation

public struct Portion: Decodable, Hashable, Sendable {
    public let label: String
    public let grams: Double
}

/// İçecek etiketleri mililitreye göre yazılır; değerler o zaman 100 ml içindir.
public enum FoodUnit: String, Codable, Sendable { case g, ml }

public struct Food: Decodable, Equatable, Sendable {
    public let id: String
    /// Listedeki başlığı; kişinin kendi besininde yoktur.
    public var group: String?
    public let name: String
    public let carbsPer100g: Double
    public let margin: Double
    public let portions: [Portion]
    private var measure: FoodUnit?
    private var own: Bool?
    private var staple: Bool?

    public var unit: FoodUnit { measure ?? .g }
    /// Kişinin etiketten kaydettiği besin; listeden silinebilir.
    public var isOwn: Bool { own ?? false }

    var isStaple: Bool { staple ?? false }
    /// Porsiyonunda sayılacak karbonhidrat yoksa toplamı değiştirmez.
    var hasCarbs: Bool { (portions.first?.grams ?? 100) * carbsPer100g / 100 >= 0.5 }

    /// Listede adın altında yazar: "1 dilim (25 g): 13 g karbonhidrat"; porsiyonu yoksa 100 gramdaki.
    public var hint: String {
        guard let portion = portions.first else { return tr("100 {0}: {1} g", unit.rawValue, formatNumber(carbsPer100g)) }
        let carbs = Int((portion.grams * carbsPer100g / 100).rounded())
        return tr("1 {0}: {1} g karbonhidrat", AmountUnit.portion(portion).label(unit), carbs)
    }
}

extension Food {
    init(id: String, _ food: OwnFood, margin: Double, own: Bool) {
        self.init(id: id, name: food.name, carbsPer100g: food.carbsPer100g, margin: margin,
                  portions: food.portion.map { [Portion(label: tr("porsiyon"), grams: $0)] } ?? [], measure: food.measure, own: own)
    }
}

/// Etiketten kaydedilen besin. `carbsPer100g`, ölçü mililitreyse 100 ml içindir.
public struct OwnFood: Encodable, Equatable, Sendable {
    let name: String
    let carbsPer100g: Double
    let portion: Double?
    let measure: FoodUnit
}

/// Fotoğrafı inceleyen servis; `test` fotoğrafa bakmaz, uydurma sonuç verir.
public enum PhotoService: String, Decodable, Sendable { case none, test, claude }

/// Karbonhidrat tahmininin yiyecek tablosu ve belirsizlik payları; sunucudan gelir.
public struct FoodTable: Decodable, Sendable {
    public let photo: PhotoService
    public let weighedMargin: Double
    public let photoMargin: Double
    public internal(set) var foods: [Food]
    var labelMargin: Double?

    public var own: [Food] { foods.filter(\.isOwn) }

    /// Aynı adla kaydedilmiş eski besinin yerine geçer; sunucu da öyle yapar.
    mutating func add(_ food: Food) {
        func key(_ food: Food) -> String { food.name.lowercased(with: Locale(identifier: "tr_TR")) }
        foods = [food] + foods.filter { !$0.isOwn || key($0) != key(food) }
    }

    /// Yazılan sözcüklerin hepsi adda geçmelidir; Türkçe harf yazılmasa da bulur, "ekmek" yazınca "ekmeği" de çıkar.
    /// Sıra: adı aranan sözcükle başlayan, adı aramayla başlayan, bir sözcüğü aramayla başlayan, ötekiler.
    public func search(_ text: String) -> [Food] {
        let words = plain(text).split(whereSeparator: \.isWhitespace).map(String.init), wanted = words.joined(separator: " ")
        if words.isEmpty { return [] }
        let ranked: [(rank: Int, food: Food)] = foods.compactMap { food in
            let name = plain(food.name)
            guard words.allSatisfy({ name.contains($0) || $0.count > 2 && $0.hasSuffix("k") && name.contains($0.dropLast() + "g") }) else { return nil }
            if name.hasPrefix(wanted) { return (name.dropFirst(wanted.count).first?.isLetter == true ? 1 : 0, food) }
            return (" \(name)".contains(" \(wanted)") ? 2 : 3, food)
        }
        return (0...3).flatMap { rank in ranked.filter { $0.rank == rank }.map(\.food) }
    }

    /// Besin tablosunun başlıkları, tablodaki sırayla.
    public var groups: [String] {
        foods.compactMap(\.group).reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
    }

    /// Öne çıkarılan temel yiyecekler; sık yenenlerde olan yinelenmez.
    public func staples(besides eaten: [Food]) -> [Food] { foods.filter { $0.isStaple && !eaten.contains($0) } }

    /// Sık yenen öğünlerin adında geçen, karbonhidratlı yiyecekler; tahmin formu öğün adına yiyecekleri virgülle yazar.
    public func eaten(in meals: [FrequentMeal]) -> [Food] {
        meals.reduce(into: []) { found, meal in
            let names = ", \(plain(meal.name)), "
            found += foods.filter { food in food.hasCarbs && names.contains(", \(plain(food.name)), ") && !found.contains(food) }
        }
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

    public func label(_ measure: FoodUnit) -> String {
        switch self {
        case .photo: tr("gram, tahmin")
        case .weighed: measure == .ml ? tr("ml, ölçüldü") : tr("gram, tartıldı")
        case .portion(let portion): "\(portion.label) (\(formatNumber(portion.grams)) \(measure.rawValue))"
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
public struct FoodPick: Equatable, Sendable, Identifiable {
    public let id = UUID()
    public let name: String
    public let carbsPer100g: Double
    public let margin: Double
    public let portions: [Portion]
    public let measure: FoodUnit
    public var amount: String
    public private(set) var unit: AmountUnit
    /// Fotoğraftan geldi.
    public let seen: Bool
    /// Uydurma sonuçtan geldi; miktarı düzeltilse de öyle kalır.
    public let test: Bool
    /// Tariften geldi; gramı bilinmez, yalnız porsiyonla sayılır.
    public let recipe: Bool

    public init(_ food: Food) {
        name = food.name
        carbsPer100g = food.carbsPer100g
        margin = food.margin
        portions = food.portions
        measure = food.unit
        amount = food.portions.isEmpty ? "" : "1"
        unit = food.portions.first.map(AmountUnit.portion) ?? .weighed
        seen = false
        test = false
        recipe = false
    }

    /// Porsiyon 100 g sayılır ki 100 gramdaki karbonhidrat porsiyondakine eşit olsun; bu gram ekranda gösterilmez.
    init(serving name: String, carbs: Double, margin: Double) {
        self.name = name
        carbsPer100g = carbs
        self.margin = margin
        portions = [Portion(label: tr("porsiyon"), grams: 100)]
        measure = .g
        amount = "1"
        unit = .portion(portions[0])
        seen = false
        test = false
        recipe = true
    }

    init(_ item: PhotoItem, _ table: FoodTable, test: Bool) {
        name = item.name
        carbsPer100g = item.carbsPer100g
        margin = item.margin
        portions = table.foods.first { $0.id == item.food }?.portions ?? []
        measure = .g
        amount = formatNumber(item.grams)
        unit = .photo
        seen = true
        self.test = test
        recipe = false
    }

    /// Kullanıcının seçebileceği birimler.
    public var units: [AmountUnit] { portions.map(AmountUnit.portion) + (recipe ? [] : [.weighed]) }

    public func label(_ unit: AmountUnit) -> String {
        if recipe, case .portion(let portion) = unit { return portion.label }
        return unit.label(measure)
    }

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

    /// "2 dilim (50 g)" veya "150 g"
    public var summary: String {
        guard let number = parseNumber(amount) else { return tr("Miktar yazılmadı") }
        guard case .portion(let portion) = unit else { return "\(formatNumber(number)) \(measure.rawValue)" }
        if recipe { return "\(formatNumber(number)) \(portion.label)" }
        return "\(formatNumber(number)) \(portion.label) (\(formatNumber(number * portion.grams)) \(measure.rawValue))"
    }

    /// Porsiyonu yarım, gramı onar değiştirir; sıfıra inmez.
    public func stepped(up: Bool) -> FoodPick? {
        let step: Double
        if case .portion = unit { step = 0.5 } else { step = 10 }
        let next = (parseNumber(amount) ?? 0) + (up ? step : -step)
        guard next > 0 else { return nil }
        var pick = self
        pick.amount = formatNumber(next)
        return pick
    }

    /// Aynı yiyecek aynı porsiyonla yeniden eklenirse satır çoğalmaz, miktar artar. Uydurma sonuç gerçeğe karışmaz.
    func joined(_ other: FoodPick) -> FoodPick? {
        guard case .portion = unit, unit == other.unit, name == other.name, carbsPer100g == other.carbsPer100g, test == other.test, recipe == other.recipe,
              let mine = parseNumber(amount), let more = parseNumber(other.amount) else { return nil }
        var pick = self
        pick.amount = formatNumber(mine + more)
        return pick
    }

    /// Gramdan grama geçince yazılan sayı kalır, porsiyona geçince 1 olur.
    public mutating func change(to next: AmountUnit) {
        if case .portion = next { amount = "1" } else if case .portion = unit { amount = "" }
        unit = next
    }
}

/// Karbonhidrat tahmininde seçilenler.
public struct MealEstimate: Sendable {
    public internal(set) var table: FoodTable
    public var picks: [FoodPick] = []
    /// Son seçilen, küçültülmüş fotoğraf; yalnız bellektedir.
    public internal(set) var photo: Data?
    /// Açıksa kişi bir paketin etiketini okutuyor.
    public internal(set) var label: LabelEntry?
    /// Listeye girmeden önce miktarı sorulacak yiyecek; tarif ekranından gelir.
    public internal(set) var asked: FoodPick?

    public var total: CarbEstimate? { CarbEstimate(picks, table) }
    public var test: Bool { picks.contains(where: \.test) }

    /// Yiyeceği öğüne ekler; öğünde olan bir satırsa onu değiştirir.
    func putting(_ pick: FoodPick) -> [FoodPick] {
        var next = picks
        if let index = next.firstIndex(where: { $0.id == pick.id }) {
            next[index] = pick
        } else if let (index, sum) = next.indices.lazy.compactMap({ i in next[i].joined(pick).map { (i, $0) } }).first {
            next[index] = sum
        } else {
            next.append(pick)
        }
        return next
    }
}
