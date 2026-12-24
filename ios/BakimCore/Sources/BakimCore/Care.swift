import Foundation

/// contract/openapi.yaml, CareView. Süre, stok ve eşik kuralları ile metinler sunucudadır.
public struct CareView: Decodable, Sendable {
    public struct Todo: Decodable, Sendable { public let level: String; public let text: String }
    public struct Device: Decodable, Sendable {
        public let item: String
        public let recordId, changedAt, dueAt, site: String?
        public let status: String
    }
    public struct Site: Decodable, Sendable { public let site: String; public let lastUsedAt: String? }
    public struct Supply: Decodable, Sendable {
        public let recordId, name: String
        public let item: String?
        public let remaining: Int
        public let daysLeft: Int?
        public let expires: String?
        public let status: String
    }
    public struct Checkup: Decodable, Sendable {
        public let test: String
        public let everyMonths: Int
        public let recordId, last, next: String?
        public let status: String
    }
    public struct Ketone: Decodable, Sendable {
        public let recordId, at: String
        public let ketoneMmolL: Double
        public let remeasureDue: Bool
        public let advice: CareAdvice
    }
    public struct Card: Decodable, Sendable {
        public struct Section: Decodable, Sendable { public let title: String; public let steps: [String] }
        public let card: CareCard?
        public let sections: [Section]
    }

    public let now: String
    public let todos: [Todo]
    public let devices: [Device]
    public let sites: [Site]
    public let nextSite: String?
    public let supplies: [Supply]
    public let checkups: [Checkup]
    public let ketone: Ketone?
    public let lowWatchUntil: String?
    public let card: Card
    public let records: [CareRecord]
    /// Telefonun kuracağı bildirimler; eski sunucu göndermez.
    public let reminders: [Reminder]?

    /// Kullanıcının düzeltebileceği kayıt; örnek kayıtlar düzeltilemez.
    public func editable(_ id: String?) -> CareRecord? { records.first { $0.id == id && $0.editable == true } }
}

/// Sunucunun hesapladığı bildirim. id aynı iş için değişmez.
public struct Reminder: Decodable, Equatable, Identifiable, Sendable { public let id, at, title, text: String }

public struct CareAdvice: Decodable, Equatable, Sendable {
    public let level, title: String
    public let steps: [String]
}

public struct CareCard: Codable, Equatable, Sendable {
    public struct Contact: Codable, Equatable, Sendable { public var name = ""; public var phone = "" }
    public var name: String?
    public var weightKg: Double?
    public var devices, glucagon, notes: String?
    public var contacts: [Contact]
}

/// Saklanan kayıt. Gönderilirken `id` ve `editable` boştur ve yazılmaz.
public struct CareRecord: Codable, Equatable, Sendable {
    public var kind: String
    public var at: String
    public var id: String?
    public var editable: Bool?
    public var item: String?
    public var lastsDays: Int?
    public var site: String?
    public var ketoneMmolL: Double?
    public var vomiting: Bool?
    public var name: String?
    public var minutes: Int?
    public var test: String?
    public var everyMonths: Int?
    public var valuePercent: Double?
    public var count: Int?
    public var expires: String?
}

public struct ExerciseCheck: Encodable, Equatable, Sendable {
    public let glucoseMgDl: Int
    public let ketoneMmolL: Double?
    public let falling, severeLow, loop: Bool
}

/// Sözleşmedeki kod ve ekrandaki adı, gösterim sırasıyla.
public struct CareName: Sendable { public let code, title: String }

private func names(_ pairs: KeyValuePairs<String, String>) -> [CareName] { pairs.map { CareName(code: $0.key, title: $0.value) } }

extension [CareName] {
    public subscript(code: String) -> String { first { $0.code == code }?.title ?? code }
}

public let careItems = names(["sensor": "Sensör", "set": "İnfüzyon seti", "reservoir": "Rezervuar", "battery": "Pompa pili"])
public let careSites = names([
    "abdomenLeft": "Karın sol", "abdomenRight": "Karın sağ", "thighLeft": "Uyluk sol", "thighRight": "Uyluk sağ",
    "armLeft": "Kol sol", "armRight": "Kol sağ", "buttockLeft": "Kalça sol", "buttockRight": "Kalça sağ",
])
public let careTests = names([
    "hba1c": "HbA1c", "kidney": "İdrarda albümin (böbrek)", "nerve": "Ayak ve sinir muayenesi", "thyroid": "Tiroit",
    "celiac": "Çölyak", "eye": "Göz dibi", "lipid": "Kan yağları",
])
public let deviceStatuses = ["ok": "Süresi var", "soon": "24 saat içinde değişmeli", "due": "Zamanı geçti", "unrecorded": "Kayıt yok"]
public let supplyStatuses = ["low": "Azaldı", "out": "Bitti", "expiring": "Tarihi yaklaşıyor", "expired": "Tarihi geçti"]
public let checkupStatuses = ["soon": "30 gün içinde", "due": "Zamanı geldi", "unrecorded": "Kayıt yok"]
/// İlk kayıtta önerilen süre; sonrakilerde kullanıcının son yazdığı kullanılır.
private let defaultDays = ["sensor": 10, "set": 3, "reservoir": 3, "battery": 14]

/// "23 Aralık 2026"
public func formatDate(_ day: String) -> String { String(formatDay(String(day.prefix(10))).prefix { $0 != "," }) }

public enum CareKind: String, Sendable {
    case change, ketone, exercise, checkup, supply

    public var title: String {
        switch self {
        case .change: "Değişim kaydet"
        case .ketone: "Keton ölçümü"
        case .exercise: "Egzersiz kaydet"
        case .checkup: "Kontrol kaydet"
        case .supply: "Malzeme"
        }
    }
}

private func number(_ text: String, _ message: String) throws -> Double {
    let text = text.trimmingCharacters(in: .whitespaces)
    guard text.range(of: "^[0-9]{1,9}([.,][0-9]{1,9})?$", options: .regularExpression) != nil,
          let value = Double(text.replacingOccurrences(of: ",", with: ".")) else { throw InvalidEntry(message: message) }
    return value
}

private func whole(_ text: String, _ message: String) throws -> Int {
    guard let value = Int(text.trimmingCharacters(in: .whitespaces)), value >= 0 else { throw InvalidEntry(message: message) }
    return value
}

private func filled(_ text: String) -> String? {
    let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    return text.isEmpty ? nil : text
}

/// Bakım formunda yazılanlar. `id` form açılınca bir kez üretilir: yinelenen kaydetme ikinci kayıt oluşturmaz.
public struct CareDraft: Equatable, Sendable {
    public let id: String
    public let editing: Bool
    public let kind: CareKind
    public var date: String
    public var time: String
    public private(set) var item: String?
    public var days = ""
    public var site: String?
    public var ketone = ""
    public var vomiting = false
    public var name = ""
    public var minutes = ""
    public private(set) var test = "hba1c"
    public var months = ""
    public var value = ""
    public var count = ""
    public var expires: String?

    public init(_ kind: CareKind, _ view: CareView, now: Date, item: String? = nil, test: String = "hba1c") {
        id = UUID().uuidString.lowercased()
        editing = false
        self.kind = kind
        date = turkeyDay(now)
        time = turkeyTime(now)
        choose(item: item ?? (kind == .change ? "set" : nil), view)
        choose(test: test, view)
    }

    /// Türü bu uygulamada bilinmeyen kayıt düzeltilemez.
    public init?(_ record: CareRecord, _ view: CareView) {
        guard let id = record.id, let kind = CareKind(rawValue: record.kind) else { return nil }
        let moment = BakimCore.date(record.at)
        self.id = id
        editing = true
        self.kind = kind
        date = turkeyDay(moment)
        time = turkeyTime(moment)
        item = record.item
        days = record.lastsDays.map(String.init) ?? ""
        site = record.site
        ketone = record.ketoneMmolL.map(formatNumber) ?? ""
        vomiting = record.vomiting == true
        name = record.name ?? ""
        minutes = record.minutes.map(String.init) ?? ""
        test = record.test ?? "hba1c"
        months = record.everyMonths.map(String.init) ?? ""
        value = record.valuePercent.map(formatNumber) ?? ""
        // Sayım şu andan yeniden başlar; bu yüzden eski sayı değil kalan adet gösterilir.
        count = view.supplies.first { $0.recordId == id }.map { String($0.remaining) } ?? ""
        expires = record.expires
    }

    public var onBody: Bool { item == "sensor" || item == "set" }

    public mutating func choose(item next: String?, _ view: CareView) {
        item = next
        guard kind == .change, let next else { return }
        let last = view.records.first { $0.kind == "change" && $0.item == next }?.lastsDays
        days = (last ?? defaultDays[next]).map(String.init) ?? ""
    }

    public mutating func choose(test next: String, _ view: CareView) {
        test = next
        months = view.checkups.first { $0.test == next }.map { String($0.everyMonths) } ?? ""
    }

    /// Eksik veya hatalıysa InvalidEntry fırlatır. Değer sınırlarını sunucu denetler.
    public func record(now: Date) throws -> CareRecord {
        // Stok sayımı kaydetme anına aittir; sonraki değişimler bundan düşer.
        let at = kind == .supply ? "\(turkeyDay(now))T\(turkeyTime(now)):00+03:00" : "\(date)T\(time):00+03:00"
        var record = CareRecord(kind: kind.rawValue, at: at)
        switch kind {
        case .change:
            record.item = item
            record.lastsDays = try whole(days, "Kaç gün kullanılacağını sayı olarak yazın, örneğin 3.")
            record.site = onBody ? site : nil
        case .ketone:
            record.ketoneMmolL = try number(ketone, "Ketonu sayı olarak yazın, örneğin 0,8.")
            record.vomiting = vomiting ? true : nil
        case .exercise:
            record.name = try named("Ne yapıldığını yazın.")
            record.minutes = try whole(minutes, "Süreyi dakika olarak yazın, örneğin 45.")
        case .checkup:
            record.test = test
            record.everyMonths = try whole(months, "Kaç ayda bir olduğunu sayı olarak yazın.")
            if test == "hba1c", filled(value) != nil { record.valuePercent = try number(value, "Sonucu sayı olarak yazın, örneğin 7,2.") }
        case .supply:
            record.name = try named("Malzemenin adını yazın.")
            record.item = item
            record.count = try whole(count, "Kaç adet olduğunu sayı olarak yazın.")
            record.expires = expires
        }
        if BakimCore.date(at) > now { throw InvalidEntry(message: "Kayıt zamanı \(turkeyTime(now)) saatinden sonra olamaz.") }
        return record
    }

    private func named(_ message: String) throws -> String {
        guard let name = filled(name) else { throw InvalidEntry(message: message) }
        return name
    }
}

/// Acil durum kartı formu. Üç kişi gösterilir; web'den eklenen fazlası korunur.
public struct CardDraft: Equatable, Sendable {
    public var name, weight, devices, glucagon, notes: String
    public var contacts: [CareCard.Contact]
    private let others: [CareCard.Contact]

    public init(_ card: CareCard?) {
        name = card?.name ?? ""
        weight = card?.weightKg.map(formatNumber) ?? ""
        devices = card?.devices ?? ""
        glucagon = card?.glucagon ?? ""
        notes = card?.notes ?? ""
        let saved = card?.contacts ?? []
        contacts = (0..<3).map { $0 < saved.count ? saved[$0] : CareCard.Contact() }
        others = Array(saved.dropFirst(3))
    }

    public func card() throws -> CareCard {
        let people = try contacts.compactMap { contact -> CareCard.Contact? in
            switch (filled(contact.name), filled(contact.phone)) {
            case (nil, nil): return nil
            case (let name?, let phone?): return CareCard.Contact(name: name, phone: phone)
            default: throw InvalidEntry(message: "Aranacak her kişi için hem ad hem telefon yazın.")
            }
        }
        return CareCard(name: filled(name), weightKg: filled(weight) == nil ? nil : try number(weight, "Kiloyu sayı olarak yazın, örneğin 27,5."),
                        devices: filled(devices), glucagon: filled(glucagon), notes: filled(notes), contacts: people + others)
    }
}

/// Egzersiz öncesi kontrol formu; saklanmaz.
public struct CheckDraft: Equatable, Sendable {
    public var glucose = ""
    public var ketone = ""
    public var falling = false
    public var loop = false
    public var severeLow = false

    public init() {}

    public func check() throws -> ExerciseCheck {
        ExerciseCheck(glucoseMgDl: try whole(glucose, "Şekeri sayı olarak yazın, örneğin 120."),
                      ketoneMmolL: filled(ketone) == nil ? nil : try number(ketone, "Ketonu sayı olarak yazın, örneğin 0,2."),
                      falling: falling, severeLow: severeLow, loop: loop)
    }
}
