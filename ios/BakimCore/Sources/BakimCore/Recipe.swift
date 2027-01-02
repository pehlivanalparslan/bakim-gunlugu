import Foundation
import Observation

/// contract/openapi.yaml, Recipe. Karbonhidratı sunucu malzemelerin gramından hesaplar.
public struct Recipe: Decodable, Equatable, Sendable, Identifiable {
    public enum Meal: String, Decodable, CaseIterable, Sendable {
        case breakfast, lunch, dinner, snack

        public var title: String {
            switch self {
            case .breakfast: tr("Kahvaltı")
            case .lunch: tr("Öğle yemeği")
            case .dinner: tr("Akşam yemeği")
            case .snack: tr("Ara öğün")
            }
        }

        /// Türkiye saatine göre sıradaki öğün.
        static func next(at now: Date) -> Meal {
            switch Int(turkeyTime(now).prefix(2)) ?? 0 {
            case 4..<11: .breakfast
            case 11..<15: .lunch
            case 17..<22: .dinner
            default: .snack
            }
        }
    }

    /// Bir porsiyondaki değerler; karbonhidrat lif hariçtir.
    public struct Nutrition: Decodable, Equatable, Sendable {
        public let carbs, kcal, protein, fat, fiber: Double
    }

    public struct Ingredient: Decodable, Equatable, Sendable {
        public let name: String
        public let grams: Double
        /// Ev ölçüsüyle yaklaşık miktar.
        public let amount: Double?
        public let unit: String?
        /// Tarifin tamamındaki bu malzemenin karbonhidratı.
        public let carbs: Double
    }

    public let id: String
    public let meal: Meal
    public let name, about: String
    /// `ingredients` içindeki miktarların porsiyon sayısı.
    public let servings: Int
    /// Porsiyonun ne olduğu, örneğin "2 kurabiye"; nil ise eşit pay.
    public let serving: String?
    public let prepMinutes, cookMinutes, level: Int
    public let margin: Double
    public let perServing: Nutrition
    public let contains: [String]
    public let ingredients: [Ingredient]
    public let steps: [String]

    /// Bir porsiyonun karbonhidratı ve olabileceği aralık.
    public var carbs: CarbEstimate {
        CarbEstimate(carbs: perServing.carbs, low: perServing.carbs * (1 - margin), high: perServing.carbs * (1 + margin))
    }

    public var minutes: Int { prepMinutes + cookMinutes }
    public var picture: String { "tarif-\(id)" }

    public var difficulty: String {
        switch level {
        case 1: tr("Kolay")
        case 2: tr("Orta")
        default: tr("Zor")
        }
    }

    /// "Gluten, Süt"; yoksa nil.
    public var allergens: String? { contains.isEmpty ? nil : contains.map(allergen).joined(separator: ", ") }

    /// "1½ su bardağı · 300 g"
    public func amount(_ ingredient: Ingredient, servings wanted: Int) -> String {
        let scale = Double(wanted) / Double(servings), grams = "\(max(1, Int((ingredient.grams * scale).rounded()))) g"
        guard let amount = ingredient.amount, let unit = ingredient.unit else { return grams }
        return "\(quarters(amount * scale)) \(unit) · \(grams)"
    }

    /// Malzemenin istenen porsiyon sayısındaki karbonhidratı.
    public func carbs(_ ingredient: Ingredient, servings wanted: Int) -> String {
        tr("{0} g karbonhidrat", Int((ingredient.carbs * Double(wanted) / Double(servings)).rounded()))
    }
}

/// Ev ölçüsü mutfakta ölçülebilecek en yakın çeyreğe yuvarlanır; gram her zaman yanında yazar.
func quarters(_ value: Double) -> String {
    let parts = value >= 10 ? Int(value.rounded()) * 4 : max(1, Int((value * 4).rounded()))
    let part = ["", "¼", "½", "¾"][parts % 4]
    return parts < 4 ? part : "\(parts / 4)\(part)"
}

private func allergen(_ code: String) -> String {
    switch code {
    case "egg": tr("Yumurta")
    case "fish": tr("Balık")
    case "gluten": tr("Gluten")
    case "milk": tr("Süt")
    case "nuts": tr("Kuruyemiş")
    case "peanut": tr("Yer fıstığı")
    case "sesame": tr("Susam")
    default: code
    }
}

public enum RecipeFilter: CaseIterable, Sendable {
    case lowCarb, quick, noGluten

    public var title: String {
        switch self {
        case .lowCarb: tr("20 g karbonhidrata kadar")
        case .quick: tr("30 dakikaya kadar")
        case .noGluten: tr("Gluten içeren malzemesi yok")
        }
    }

    func keeps(_ recipe: Recipe) -> Bool {
        switch self {
        // Ekranda yazan, yuvarlanmış sayıya bakılır.
        case .lowCarb: recipe.perServing.carbs.rounded() <= 20
        case .quick: recipe.minutes <= 30
        case .noGluten: !recipe.contains.contains("gluten")
        }
    }
}

extension [Recipe] {
    public func of(_ meal: Recipe.Meal, _ filter: RecipeFilter?) -> [Recipe] { self.filter { $0.meal == meal && filter?.keeps($0) != false } }

    /// Sıradaki öğün için her gün değişen bir tarif.
    public func suggestion(at now: Date) -> Recipe? {
        let list = of(.next(at: now), nil)
        // Türkiye saatinin günü: 1970'ten bu yana gün sayısı, UTC+3.
        return list.isEmpty ? nil : list[Int((now.timeIntervalSince1970 + 3 * 3600) / 86400) % list.count]
    }
}

extension FoodPick {
    /// Pişen yemeğin ağırlığı bilinmez; tarif yalnız porsiyonla eklenir.
    public init(_ recipe: Recipe) {
        self.init(serving: recipe.name, carbs: recipe.perServing.carbs, margin: recipe.margin)
    }
}

/// Tarifler bütün günlüklerde aynıdır; kişiyle ilgili bilgi içermez.
@MainActor @Observable
public final class RecipeModel {
    public let day: DayModel
    public private(set) var opened = false
    public private(set) var failure: String?
    /// Açık olan tarif.
    public var shown: Recipe?
    /// Tarif ekranı kapanınca öğüne eklenecek olan; iki pencere üst üste açılamaz.
    private var waiting: Recipe?
    private var loaded: (language: String, recipes: [Recipe])?

    public init(day: DayModel) { self.day = day }

    /// Metinler sunucudan seçili dilde gelir; dil değişince eskisi gösterilmez.
    public var recipes: [Recipe]? { loaded.flatMap { $0.language == Language.code ? $0.recipes : nil } }
    public var canAdd: Bool { day.canAdd && day.entryTypes.contains(.meal) }

    public func open() { (opened, shown) = (true, nil) }
    public func leave() { opened = false }

    public func load() async {
        let language = Language.code
        guard recipes == nil else { return }
        failure = nil
        do {
            let recipes = try await day.request { try await $0.recipes() }
            if !Task.isCancelled { loaded = (language, recipes) }
        } catch let error as DiaryError {
            guard !Task.isCancelled else { return }
            if error.problem == .other { failure = error.message } else { opened = false }
        } catch {}
    }

    public func choose(_ recipe: Recipe) {
        waiting = recipe
        opened = false
    }

    /// Ekran kapanınca: yeni öğün formu açılır, miktarı kişi onaylar.
    public func closed() async {
        guard let recipe = waiting else { return }
        waiting = nil
        await day.add(FoodPick(recipe))
    }
}
