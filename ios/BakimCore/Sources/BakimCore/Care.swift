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
        public let place: String?
    }
    /// Parçanın bütün yerlerdeki toplamı. Bitiş tahmini yoksa nedeni `note` içindedir.
    public struct Stock: Decodable, Sendable {
        public let item, name: String
        public let remaining: Int
        public let finishFrom, finishTo, note: String?
    }
    public struct Trip: Decodable, Sendable {
        public struct Item: Decodable, Sendable {
            public let code, text: String
            public let need, inBag: Int?
            public let done: Bool

            public var label: String { text + (need.map { ": " + tr("{0} adet", $0) } ?? "") + (inBag.map { " " + tr("(çantada {0})", $0) } ?? "") }
        }
        public let recordId, name, startsOn, endsOn: String
        public let days: Int
        public let items: [Item]
        /// Yola çıkmadan ve yolda yapılacaklar, gün sırasında; eski sunucu bunları ve aşağıdakileri göndermez.
        public let steps: [Step]?
        public let guides: [Guide]?
        public let countryName, note: String?

        public struct Step: Decodable, Sendable {
            public let code, on, text: String
            /// `due`: günü geldi ve yapılmadı.
            public let done, due: Bool

            public var label: String { (due ? tr("Günü geldi, {0}", formatDayMonth(on)) : formatDayMonth(on)) + ": " + text }
        }
        public struct Guide: Decodable, Sendable {
            public struct Source: Decodable, Sendable { public let name, url: String }
            public let title: String
            public let lines: [String]
            public let sources: [Source]
        }

        public var title: String { [name, countryName].compactMap { $0 }.joined(separator: ", ") }
        public var size: Int { items.count + (steps ?? []).count }
        public var doneCount: Int { items.filter(\.done).count + (steps ?? []).filter(\.done).count }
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
    public struct Card: Codable, Equatable, Sendable {
        public struct Section: Codable, Equatable, Sendable { public let title: String; public let steps: [String] }
        public var card: CareCard?
        public let sections: [Section]
        /// Eski sunucu göndermez.
        public var status, offlineUntil: String?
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
    /// Bu kişiyle paylaşılmayan bölümler: "care", "card".
    public let hidden: [String]?
    /// Telefonun kuracağı bildirimler; eski sunucu göndermez.
    public let reminders: [Reminder]?
    public let stocks: [Stock]?
    public let trips: [Trip]?

    /// Daha önce yazılan ilaç adları, en yenisi önce.
    public var medicineNames: [String] {
        var names: [String] = []
        for case let name? in records.filter({ $0.kind == "medicine" }).map(\.name) where !names.contains(name) { names.append(name) }
        return Array(names.prefix(4))
    }

    public func shares(_ part: String) -> Bool { hidden?.contains(part) != true }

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
    public struct Contact: Codable, Equatable, Sendable { public var name = ""; public var phone = ""; public var role: String? }
    public var name: String?
    public var weightKg: Double?
    public var devices, glucagon, notes: String?
    public var contacts: [Contact]
    public var supplies, approvedOn, approvedBy, validUntil: String?
    /// Sunucu yazar; gönderilmez.
    public var updatedAt: String?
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
    public var place: String?
    public var text: String?
    public var share: Bool?
    public var startsOn, endsOn: String?
    public var done: [String]?
    /// Bilinç kaybı, nöbet veya başkasının yardımı.
    public var severe: Bool?
    public var plan: TripPlan?
}

/// `country` yoksa seyahat Türkiye içindedir.
public struct TripPlan: Codable, Equatable, Sendable {
    public var country, zone: String?
    public var flight: Bool?
    public var insulinPerDay: Int?
}

public struct Country: Decodable, Equatable, Sendable {
    public struct Zone: Decodable, Equatable, Sendable { public let id, name: String }
    public let code, name: String
    public let zones: [Zone]
}

extension [Country] {
    /// Yazılanla başlayan ülkeler önce gelir.
    public func search(_ text: String) -> [Country] {
        let wanted = plain(text.trimmingCharacters(in: .whitespaces))
        guard !wanted.isEmpty else { return [] }
        let found = filter { plain($0.name).contains(wanted) }
        return Array((found.filter { plain($0.name).hasPrefix(wanted) } + found.filter { !plain($0.name).hasPrefix(wanted) }).prefix(6))
    }
}

public struct SupplyMove: Codable, Equatable, Sendable {
    public let newId, to: String
    public let count: Int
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

public var careItems: [CareName] { names(["sensor": tr("Sensör"), "set": tr("İnfüzyon seti"), "reservoir": tr("Rezervuar"), "battery": tr("Pompa pili")]) }
public var careSites: [CareName] {
    names([
        "abdomenLeft": tr("Karın sol"), "abdomenRight": tr("Karın sağ"), "thighLeft": tr("Uyluk sol"), "thighRight": tr("Uyluk sağ"),
        "armLeft": tr("Kol sol"), "armRight": tr("Kol sağ"), "buttockLeft": tr("Kalça sol"), "buttockRight": tr("Kalça sağ"),
    ])
}
public var careTests: [CareName] {
    names([
        "hba1c": "HbA1c", "kidney": tr("İdrarda albümin (böbrek)"), "nerve": tr("Ayak ve sinir muayenesi"), "thyroid": tr("Tiroit"),
        "celiac": tr("Çölyak"), "eye": tr("Göz dibi"), "lipid": tr("Kan yağları"),
    ])
}
public var carePlaces: [CareName] { names(["home": tr("Ev"), "school": tr("Okul"), "bag": tr("Çanta"), "other": tr("Başka yer")]) }
public var contactRoles: [CareName] { names(["responsible": tr("Sorumlu"), "backup": tr("Yedek"), "trained": tr("Eğitimli destek kişisi")]) }
public var planStatuses: [String: String] { ["ok": tr("Geçerli"), "soon": tr("Süresi yaklaşıyor"), "expired": tr("Süresi geçti; yeni planı isteyin"), "undated": tr("Geçerlilik tarihi yazılmadı")] }
public var deviceStatuses: [String: String] { ["ok": tr("Süresi var"), "soon": tr("24 saat içinde değişmeli"), "due": tr("Zamanı geçti"), "unrecorded": tr("Kayıt yok")] }
public var supplyStatuses: [String: String] { ["low": tr("Azaldı"), "out": tr("Bitti"), "expiring": tr("Tarihi yaklaşıyor"), "expired": tr("Tarihi geçti")] }
public var checkupStatuses: [String: String] { ["soon": tr("30 gün içinde"), "due": tr("Zamanı geldi"), "unrecorded": tr("Kayıt yok")] }
/// İlk kayıtta önerilen süre; sonrakilerde kullanıcının son yazdığı kullanılır.
private let defaultDays = ["sensor": 10, "set": 3, "reservoir": 3, "battery": 14]

/// "23 Aralık 2026"
public func formatDate(_ day: String) -> String { String(formatDay(String(day.prefix(10))).prefix { $0 != "," }) }

public enum CareKind: String, Sendable {
    case change, ketone, exercise, checkup, supply, sleep, note, question, trip, medicine, hypo

    public var title: String {
        switch self {
        case .change: tr("Değişim kaydet")
        case .ketone: tr("Keton ölçümü")
        case .exercise: tr("Egzersiz kaydet")
        case .checkup: tr("Kontrol kaydet")
        case .supply: tr("Malzeme")
        case .sleep: tr("Uyku kaydet")
        case .note: tr("Beni zorlayan")
        case .question: tr("Doktora sorum")
        case .trip: tr("Seyahat")
        case .medicine: tr("İlaç kaydet")
        case .hypo: tr("Düşük şeker belirtisi")
        }
    }
}

private func number(_ text: String, _ message: String) throws -> Double {
    guard let value = parseNumber(text) else { throw InvalidEntry(message: message) }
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
    public var place: String?
    public var text = ""
    public var share = false
    public var severe = false
    public var startsOn, endsOn: String?
    /// Uykuda uyanma saati; uyku saatinden önceyse ertesi gündür.
    public var until: String?
    /// Yalnız seyahat. Yazı değişince seçilen ülke düşer; yanlış ülke kaydedilmesin.
    public var countryText = "" { didSet { if countryText != oldValue { (country, zone) = (nil, nil) } } }
    public private(set) var country: String?
    public var zone: String?
    public var flight = false
    public var insulin = ""
    /// Seyahat listesinde işaretlenenler; düzeltmede korunur.
    private var done: [String]?

    public init(_ kind: CareKind, _ view: CareView, now: Date, item: String? = nil, test: String = "hba1c") {
        id = UUID().uuidString.lowercased()
        editing = false
        self.kind = kind
        date = turkeyDay(now)
        time = turkeyTime(now)
        place = kind == .supply ? "home" : nil
        // Tarih ve saat seçicileri boş duramaz; kişinin düzelteceği olağan değerlerle açılır.
        if kind == .sleep { (date, time, until) = (addDays(date, -1), "23:00", "07:00") }
        if kind == .trip { (startsOn, endsOn) = (date, date) }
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
        place = record.place ?? (kind == .supply ? "home" : nil)
        text = record.text ?? ""
        share = record.share == true
        severe = record.severe == true
        startsOn = record.startsOn
        endsOn = record.endsOn
        done = record.done
        if let plan = record.plan {
            // init içinde didSet çalışmaz.
            countryText = plan.country.map { code in view.trips?.first { $0.recordId == id }?.countryName ?? code } ?? ""
            (country, zone, flight) = (plan.country, plan.zone, plan.flight == true)
            insulin = plan.insulinPerDay.map(String.init) ?? ""
        }
        if kind == .sleep { until = record.minutes.map { turkeyTime(moment.addingTimeInterval(Double($0) * 60)) } }
    }

    public var onBody: Bool { item == "sensor" || item == "set" }

    public mutating func choose(item next: String?, _ view: CareView) {
        item = next
        guard kind == .change, let next else { return }
        let last = view.records.first { $0.kind == "change" && $0.item == next }?.lastsDays
        days = (last ?? defaultDays[next]).map(String.init) ?? ""
    }

    public mutating func choose(country next: Country) {
        countryText = next.name
        (country, zone) = (next.code, nil)
    }

    private func plan() throws -> TripPlan {
        if country == nil, filled(countryText) != nil { throw InvalidEntry(message: tr("Ülkeyi çıkan listeden seçin. Türkiye içindeyse alanı boş bırakın.")) }
        let units = try filled(insulin) == nil ? nil : whole(insulin, tr("Günlük insülini ünite olarak, tam sayı yazın."))
        return TripPlan(country: country, zone: zone, flight: flight, insulinPerDay: units)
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
            record.lastsDays = try whole(days, tr("Kaç gün kullanılacağını sayı olarak yazın, örneğin 3."))
            record.site = onBody ? site : nil
            record.place = place
        case .ketone:
            record.ketoneMmolL = try number(ketone, tr("Ketonu sayı olarak yazın, örneğin 0,8."))
            record.vomiting = vomiting ? true : nil
        case .exercise:
            record.name = try named(tr("Ne yapıldığını yazın."))
            record.minutes = try whole(minutes, tr("Süreyi dakika olarak yazın, örneğin 45."))
        case .checkup:
            record.test = test
            record.everyMonths = try whole(months, tr("Kaç ayda bir olduğunu sayı olarak yazın."))
            if test == "hba1c", filled(value) != nil { record.valuePercent = try number(value, tr("Sonucu sayı olarak yazın, örneğin 7,2.")) }
        case .supply:
            record.name = try named(tr("Malzemenin adını yazın."))
            record.item = item
            record.count = try whole(count, tr("Kaç adet olduğunu sayı olarak yazın."))
            record.expires = expires
            record.place = place
        case .sleep:
            let minutes = try sleepMinutes()
            record.minutes = minutes
            if BakimCore.date(at).addingTimeInterval(Double(minutes) * 60) > now {
                throw InvalidEntry(message: tr("Uyku uyanınca kaydedilir; uyanma saati gelecekte olamaz."))
            }
        case .note, .question:
            guard let text = filled(text) else { throw InvalidEntry(message: tr("Bir şey yazın.")) }
            record.text = text
            record.share = share ? true : nil
        case .medicine:
            record.name = try named(tr("İlacın adını yazın."))
            record.text = filled(text)
        case .hypo:
            record.text = filled(text)
            record.severe = severe ? true : nil
        case .trip:
            guard let startsOn, let endsOn else { throw InvalidEntry(message: tr("Gidiş ve dönüş gününü seçin.")) }
            if endsOn < startsOn { throw InvalidEntry(message: tr("Dönüş günü gidiş gününden önce olamaz.")) }
            record.name = try named(tr("Seyahatin adını yazın."))
            record.startsOn = startsOn
            record.endsOn = endsOn
            record.done = done
            record.plan = try plan()
        }
        if BakimCore.date(at) > now { throw InvalidEntry(message: tr("Kayıt zamanı {0} saatinden sonra olamaz.", turkeyTime(now))) }
        return record
    }

    private func sleepMinutes() throws -> Int {
        guard let until else { throw InvalidEntry(message: tr("Uyanma saatini seçin.")) }
        let length = Int(BakimCore.date("\(date)T\(until):00+03:00").timeIntervalSince(BakimCore.date("\(date)T\(time):00+03:00")) / 60)
        if length == 0 { throw InvalidEntry(message: tr("Uyku ve uyanma saati aynı olamaz.")) }
        return length < 0 ? length + 1440 : length
    }

    private func named(_ message: String) throws -> String {
        guard let name = filled(name) else { throw InvalidEntry(message: message) }
        return name
    }
}

/// Kutunun bir bölümünü `place` konumundan taşır. `newId` form açılınca bir kez üretilir: yinelenen istek ikinci kez taşımaz.
public struct MoveDraft: Equatable, Sendable {
    public let from, place: String
    public let left: Int
    public let newId = UUID().uuidString.lowercased()
    public var to: String
    public var count = "1"

    init(from: String, place: String, left: Int) {
        self.from = from
        self.place = place
        self.left = left
        to = carePlaces.first { $0.code != place }!.code
    }

    public func move() throws -> SupplyMove {
        let amount = try whole(count, tr("Kaç adet olduğunu sayı olarak yazın."))
        guard amount >= 1, amount <= left else { throw InvalidEntry(message: tr("1 ile {0} arasında bir adet yazın.", left)) }
        return SupplyMove(newId: newId, to: to, count: amount)
    }
}

/// Acil durum kartı formu. Sunucu en çok beş kişi saklar.
public struct CardDraft: Equatable, Sendable {
    public var name, weight, devices, glucagon, supplies, notes, approvedBy: String
    public var approvedOn, validUntil: String?
    public var contacts: [CareCard.Contact]

    public init(_ card: CareCard?) {
        name = card?.name ?? ""
        weight = card?.weightKg.map(formatNumber) ?? ""
        devices = card?.devices ?? ""
        glucagon = card?.glucagon ?? ""
        supplies = card?.supplies ?? ""
        notes = card?.notes ?? ""
        approvedBy = card?.approvedBy ?? ""
        approvedOn = card?.approvedOn
        validUntil = card?.validUntil
        let saved = card?.contacts ?? []
        contacts = (0..<5).map { $0 < saved.count ? saved[$0] : CareCard.Contact() }
    }

    public func card() throws -> CareCard {
        let people = try contacts.compactMap { contact -> CareCard.Contact? in
            switch (filled(contact.name), filled(contact.phone)) {
            case (nil, nil): return nil
            case (let name?, let phone?): return CareCard.Contact(name: name, phone: phone, role: contact.role)
            default: throw InvalidEntry(message: tr("Aranacak her kişi için hem ad hem telefon yazın."))
            }
        }
        return CareCard(name: filled(name), weightKg: filled(weight) == nil ? nil : try number(weight, tr("Kiloyu sayı olarak yazın, örneğin 27,5.")),
                        devices: filled(devices), glucagon: filled(glucagon), notes: filled(notes), contacts: people,
                        supplies: filled(supplies), approvedOn: approvedOn, approvedBy: filled(approvedBy), validUntil: validUntil)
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
        ExerciseCheck(glucoseMgDl: try whole(glucose, tr("Şekeri sayı olarak yazın, örneğin 120.")),
                      ketoneMmolL: filled(ketone) == nil ? nil : try number(ketone, tr("Ketonu sayı olarak yazın, örneğin 0,2.")),
                      falling: falling, severeLow: severeLow, loop: loop)
    }
}
