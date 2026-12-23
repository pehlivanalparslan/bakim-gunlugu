import Foundation

public enum EntryType: String, CaseIterable, Sendable {
    case meal, fingerstick, insulin

    public var label: String {
        switch self {
        case .meal: "Öğün"
        case .fingerstick: "Şeker"
        case .insulin: "İnsülin"
        }
    }
}

/// Sunucuya gönderilen kayıt. Boş alan gönderilmez; bilinmeyen miktar sıfır olmaz.
public struct Entry: Encodable, Equatable, Sendable {
    public let type: String
    public let effectiveAt: String
    public var glucoseMgDl: Decimal?
    public var mealName: String?
    public var carbsG: Decimal?
    public var units: Decimal?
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
    }

    /// Eksik veya hatalıysa InvalidEntry fırlatır. Değer sınırlarını sunucu denetler.
    public func entry(now: Date) throws -> Entry {
        guard let time else { throw InvalidEntry(message: "Saati seçin.") }
        let effectiveAt = "\(date)T\(time):00+03:00"
        var entry = Entry(type: type.rawValue, effectiveAt: effectiveAt)
        switch type {
        case .meal:
            let name = mealName.trimmingCharacters(in: .whitespacesAndNewlines)
            if name.isEmpty { throw InvalidEntry(message: "Ne yendiğini yazın.") }
            entry.mealName = name
            if !carbs.trimmingCharacters(in: .whitespaces).isEmpty {
                entry.carbsG = try number(carbs, "Karbonhidratı sayı olarak yazın, örneğin 45 veya 12,5. Bilmiyorsanız boş bırakın.")
            }
        case .fingerstick:
            entry.glucoseMgDl = try number(glucose, "Şekeri sayı olarak yazın, örneğin 112.")
        case .insulin:
            entry.units = try number(units, "Dozu sayı olarak yazın, örneğin 2,5.")
        }
        if BakimCore.date(effectiveAt) > now {
            throw InvalidEntry(message: "Kayıt zamanı \(turkeyTime(now)) saatinden sonra olamaz.")
        }
        return entry
    }

    private func number(_ text: String, _ message: String) throws -> Decimal {
        let text = text.trimmingCharacters(in: .whitespaces)
        guard text.range(of: "^[0-9]{1,9}([.,][0-9]{1,9})?$", options: .regularExpression) != nil,
              let value = Decimal(string: text.replacingOccurrences(of: ",", with: "."), locale: Locale(identifier: "en_US_POSIX")) else {
            throw InvalidEntry(message: message)
        }
        return value
    }
}
