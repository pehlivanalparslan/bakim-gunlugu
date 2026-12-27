import Foundation

public enum EntryType: String, CaseIterable, Sendable {
    case meal, fingerstick, insulin

    public var label: String {
        switch self {
        case .meal: tr("Öğün")
        case .fingerstick: tr("Şeker")
        case .insulin: tr("İnsülin")
        }
    }
}

/// Formdaki gün ve saatin kaydırılmışı; gece yarısını geçince gün de değişir. Gelecekse nil.
public func shiftTime(_ day: String, _ time: String, minutes: Int, now: Date) -> (day: String, time: String)? {
    let moved = date("\(day)T\(time):00+03:00").addingTimeInterval(Double(minutes) * 60)
    return moved <= now ? (turkeyDay(moved), turkeyTime(moved)) : nil
}

/// "+" menüsündeki kayıt türleri. Öğün, şeker ve insülin günlüğün formunda, ötekiler Bakım bölümünün formlarında açılır.
public enum AddKind: String, CaseIterable, Sendable {
    case meal, fingerstick, insulin, exercise, hypo, ketone, medicine, change, sleep, weight, pressure, hba1c, note

    public var title: String {
        switch self {
        case .meal: tr("Öğün")
        case .fingerstick: tr("Şeker")
        case .insulin: tr("İnsülin")
        case .exercise: tr("Egzersiz")
        case .hypo: tr("Düşük şeker belirtisi")
        case .ketone: tr("Keton")
        case .medicine: tr("İlaç")
        case .change: tr("Set veya sensör")
        case .sleep: tr("Uyku")
        case .weight: tr("Kilo")
        case .pressure: tr("Tansiyon")
        case .hba1c: "HbA1c"
        case .note: tr("Not")
        }
    }

    public var entry: EntryType? {
        switch self {
        case .meal: .meal
        case .fingerstick: .fingerstick
        case .insulin: .insulin
        default: nil
        }
    }

    public var care: CareKind? {
        switch self {
        case .exercise: .exercise
        case .hypo: .hypo
        case .ketone: .ketone
        case .medicine: .medicine
        case .change: .change
        case .sleep: .sleep
        case .hba1c: .checkup
        case .note: .note
        default: nil
        }
    }

    /// Sağlık verisi türünün kodu.
    public var measure: String? {
        switch self {
        case .weight: "weight"
        case .pressure: "bloodPressure"
        default: nil
        }
    }

    var permission: String {
        switch self {
        case .meal: "meals"
        case .fingerstick: "glucose"
        case .insulin: "insulin"
        case .weight, .pressure: "health"
        default: "care"
        }
    }

    var ownerOnly: Bool { self == .sleep || self == .note }
}

/// Uzun etkili doz etkisi süren insüline ve oran tahminine girmez; hızlı etkiliyle karışmamalıdır.
let longActing = "longActing"

/// Sunucuya gönderilen kayıt. Boş alan gönderilmez; bilinmeyen miktar sıfır olmaz.
public struct Entry: Encodable, Equatable, Sendable {
    public let type: String
    public let effectiveAt: String
    public var glucoseMgDl: Decimal?
    public var mealName: String?
    public var carbsG: Decimal?
    public var units: Decimal?
    /// Boşsa hızlı etkili (bolus).
    public var delivery: String?
}

public struct InvalidEntry: Error, Equatable {
    /// Kullanıcıya gösterilir.
    public let message: String
}

/// Formda yazılanlar. `id` form açılınca bir kez üretilir: yanıt kaybolup yeniden kaydedilirse ikinci kayıt oluşmaz.
public struct EntryDraft: Equatable, Identifiable, Sendable {
    public let id: String
    public let editing: Bool
    public var type: EntryType
    public var date: String
    /// SS:DD; geçmiş gün için tahmin edilmez, kullanıcı seçer.
    public var time: String?
    public var mealName = ""
    public var carbs = ""
    public var glucose = ""
    public var units = ""
    public var isLongActing = false
    /// Karbonhidrat tahminle doldurulduysa aralığı; `testEstimate` ise yiyecekler uydurmadır.
    public private(set) var estimate: CarbEstimate?
    public private(set) var testEstimate = false
    /// Tahminde seçilen yiyecekler; tahmin yeniden açılınca düzeltilebilsin.
    public private(set) var picks: [FoodPick] = []

    public init(day: String, now: Date) {
        id = UUID().uuidString.lowercased()
        editing = false
        type = .meal
        date = day
        time = day == turkeyDay(now) ? turkeyTime(now) : nil
    }

    public init(_ event: CareEvent) {
        let moment = BakimCore.date(event.effectiveAt)
        id = event.id
        editing = true
        type = EntryType(rawValue: event.type) ?? .meal
        date = turkeyDay(moment)
        time = turkeyTime(moment)
        mealName = event.name ?? ""
        carbs = event.consumedCarbsG.map(formatNumber) ?? ""
        glucose = event.value.map(String.init) ?? ""
        units = event.deliveredUnits.map(formatNumber) ?? ""
        isLongActing = event.delivery == longActing
    }

    /// Karbonhidratı ve boşsa öğün adını doldurur; kaydetmez.
    mutating func fill(_ meal: MealEstimate, _ total: CarbEstimate) {
        carbs = total.amount
        estimate = total
        testEstimate = meal.test
        let written = mealName.trimmingCharacters(in: .whitespacesAndNewlines)
        if written.isEmpty || written == Self.name(picks) { mealName = Self.name(meal.picks) }
        picks = meal.picks
    }

    private static func name(_ picks: [FoodPick]) -> String {
        let names = picks.map(\.name).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return String(names.joined(separator: ", ").prefix(100)).trimmingCharacters(in: .whitespaces)
    }

    /// Sık yenen öğünün adını ve en son yazılan karbonhidratını doldurur; kaydetmez.
    public mutating func fill(_ meal: FrequentMeal) {
        mealName = meal.name
        carbs = meal.carbsG.map(formatNumber) ?? ""
        picks = []
        estimate = nil
        testEstimate = false
    }

    /// Kullanıcının yazdığı sayı artık tahmin değildir; uydurma sonucun uyarısı kalır.
    public mutating func write(carbs text: String) {
        guard text != carbs else { return }
        carbs = text
        if !testEstimate { estimate = nil }
    }

    mutating func clearEstimate() {
        estimate = nil
        testEstimate = false
    }

    /// Eksik veya hatalıysa InvalidEntry fırlatır. Değer sınırlarını sunucu denetler.
    public func entry(now: Date) throws -> Entry {
        guard let time else { throw InvalidEntry(message: tr("Saati seçin.")) }
        let effectiveAt = "\(date)T\(time):00+03:00"
        var entry = Entry(type: type.rawValue, effectiveAt: effectiveAt)
        switch type {
        case .meal:
            let name = mealName.trimmingCharacters(in: .whitespacesAndNewlines)
            if name.isEmpty { throw InvalidEntry(message: tr("Ne yendiğini yazın.")) }
            entry.mealName = name
            if !carbs.trimmingCharacters(in: .whitespaces).isEmpty {
                entry.carbsG = try number(carbs, tr("Karbonhidratı sayı olarak yazın, örneğin 45 veya 12,5. Bilmiyorsanız boş bırakın."))
            }
        case .fingerstick:
            entry.glucoseMgDl = try number(glucose, tr("Şekeri sayı olarak yazın, örneğin 112."))
        case .insulin:
            entry.units = try number(units, tr("Dozu sayı olarak yazın, örneğin 2,5."))
            entry.delivery = isLongActing ? longActing : nil
        }
        if BakimCore.date(effectiveAt) > now {
            throw InvalidEntry(message: tr("Kayıt zamanı {0} saatinden sonra olamaz.", turkeyTime(now)))
        }
        return entry
    }

    private func number(_ text: String, _ message: String) throws -> Decimal {
        guard let value = parseDecimal(text) else { throw InvalidEntry(message: message) }
        return value
    }
}
