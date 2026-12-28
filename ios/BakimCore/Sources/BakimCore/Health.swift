import Foundation

/// Tıbbi belgeler ve sağlık verileri. Kimlikleri telefon üretir; yinelenen gönderim ikinci kayıt oluşturmaz.
public protocol HealthDiary: Sendable {
    func health() async throws -> HealthView
    func saveDocument(id: String, _ document: DocumentInput) async throws
    /// Dosyalarıyla birlikte siler.
    func deleteDocument(id: String) async throws
    /// Belge önce kaydedilmiş olmalıdır.
    func saveFile(document: String, _ file: NewFile) async throws
    func file(document: String, id: String) async throws -> Data
    func deleteFile(document: String, id: String) async throws
    func saveMeasure(id: String, _ measure: MeasureInput) async throws
    func deleteMeasure(id: String) async throws
    func importHealth(_ data: HealthImport) async throws
    func deleteImported(source: String) async throws
}

/// contract/openapi.yaml, HealthView. Tür adları, birimler ve süre kuralları sunucudadır.
public struct HealthView: Decodable, Sendable {
    public struct DocumentType: Decodable, Sendable { public let code, name: String; public let hint: String?; public let noticeDays: Int? }
    public struct MeasureType: Decodable, Sendable {
        public let code, name, unit, group: String
        public let decimals: Int
        public let min, max: Double
    }

    public let today: String
    public let documentTypes: [DocumentType]
    public let measureTypes: [MeasureType]
    public let documents: [HealthDocument]
    public let series: [HealthSeries]
    public let sources: [String]

    public func documentType(_ code: String) -> DocumentType? { documentTypes.first { $0.code == code } }
    public func measureType(_ code: String) -> MeasureType? { measureTypes.first { $0.code == code } }
}

public struct StoredFile: Decodable, Equatable, Sendable {
    public let id, type: String
}

public struct HealthDocument: Decodable, Sendable {
    public let id, type, title: String
    public let issued, validUntil, institution, notes: String?
    public let files: [StoredFile]
    public let status: String
    public let daysLeft, noticeDays: Int?
    public let editable: Bool?

    public var urgent: Bool { status == "expired" || status == "soon" }

    public var validity: String? {
        switch status {
        case "expired": tr("Süresi doldu")
        case "soon": daysLeft == 0 ? tr("Bugün doluyor") : tr("{0} gün kaldı", daysLeft ?? 0)
        case "replaced": tr("Yenisi var")
        case "ok": tr("Geçerli")
        default: nil
        }
    }
}

/// Hatırlatma seçenekleri; ilki türün önerisidir ve gün göndermez (kodu boştur).
public func noticeOptions(_ kind: HealthView.DocumentType?, chosen: Int?) -> [(code: String, name: String)] {
    let days = Set([7, 14, 30, 60, 90, 120, 180] + [chosen].compactMap { $0 }).filter { $0 != kind?.noticeDays }.sorted()
    return [("", kind?.noticeDays.map { tr("{0} gün önce (önerilen)", $0) } ?? tr("Hatırlatma yok"))] + days.map { (String($0), tr("{0} gün önce", $0)) }
}

public struct Measure: Decodable, Equatable, Sendable {
    public let id, type, day: String
    public let value: Double
    public let value2: Double?
    public let name, unit: String?
    public let low, high: Double?
    public let source: String?
    public let editable: Bool?

    public func amount(_ unit: String) -> String {
        let text = formatNumber(value) + (value2.map { "/\(formatNumber($0))" } ?? "")
        return unit == "%" ? tr("%{0}", text) : "\(text) \(unit)"
    }

    public var limits: String? {
        switch (low, high) {
        case (let low?, let high?): tr("Rapordaki aralık {0}–{1}", formatNumber(low), formatNumber(high))
        case (let low?, nil): tr("Rapordaki aralık en az {0}", formatNumber(low))
        case (nil, let high?): tr("Rapordaki aralık en çok {0}", formatNumber(high))
        default: nil
        }
    }
}

/// Aynı ölçünün değerleri; `values` en yeniden eskiye sıralıdır.
public struct HealthSeries: Decodable, Equatable, Sendable {
    public let type, name, unit, group: String
    public let average7: Double?
    public let range: String?
    public let values: [Measure]

    public var key: String { "\(type)|\(name)|\(unit)" }
    public var outside: Bool { range == "below" || range == "above" }
    public var latest: String { values.first?.amount(unit) ?? "" }

    public var about: String {
        guard let last = values.first else { return "" }
        let day = formatDate(last.day)
        if let average7 { return tr("{0}\n7 günlük ortalama {1} {2}", day, formatNumber(average7), unit) }
        guard values.count > 1 else { return day }
        return tr("{0}\nönceki {1} ({2})", day, values[1].amount(unit), formatDate(values[1].day))
    }
}

public let measureGroups = [
    CareName(code: "growth", title: tr("Büyüme")), CareName(code: "vital", title: tr("Tansiyon ve nabız")),
    CareName(code: "lab", title: tr("Tahliller")), CareName(code: "daily", title: tr("Günlük yaşam")),
]
public var rangeTexts: [String: String] { ["below": tr("Rapordaki aralığın altında"), "inside": tr("Rapordaki aralıkta"), "above": tr("Rapordaki aralığın üstünde")] }

public struct DocumentInput: Encodable, Equatable, Sendable {
    public var type: String
    public var title, issued, validUntil, institution, notes: String?
    public var noticeDays: Int?
}

public struct MeasureInput: Encodable, Equatable, Sendable {
    public var type, day: String
    public var value: Double
    public var value2: Double?
    public var name, unit: String?
    public var low, high: Double?
}

/// Telefonun sağlık uygulamasından okunan bir günün değeri.
public struct DailyValue: Encodable, Equatable, Sendable {
    public var type, day: String
    public var value: Double
    public var value2: Double?

    public init(type: String, day: String, value: Double, value2: Double? = nil) {
        (self.type, self.day, self.value, self.value2) = (type, day, value, value2)
    }
}

public struct HealthImport: Encodable, Equatable, Sendable {
    public let source: String
    public let measures: [DailyValue]
}

/// Eklenmeyi bekleyen dosya.
public struct NewFile: Equatable, Sendable {
    public static let pdf = "application/pdf"
    public static let jpeg = "image/jpeg"

    public let id: String
    public let name, type: String
    public let data: Data

    init(id: String = UUID().uuidString.lowercased(), name: String, type: String, data: Data) {
        (self.id, self.name, self.type, self.data) = (id, name, type, data)
    }

    /// PDF olduğu gibi kalır; fotoğraf `shrink` ile konum bilgisi silinmiş JPEG olur.
    init(name: String, data: Data?, shrink: (Data) -> Data?) throws {
        if let data, data.starts(with: Data("%PDF-".utf8)) {
            self.init(name: name, type: Self.pdf, data: data)
        } else if let data = data.flatMap(shrink) {
            self.init(name: name, type: Self.jpeg, data: data)
        } else {
            throw InvalidEntry(message: tr("{0} açılamadı. PDF veya fotoğraf seçin.", name))
        }
    }

    public static func == (a: NewFile, b: NewFile) -> Bool { a.id == b.id }
}

private func filled(_ text: String) -> String? {
    let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    return text.isEmpty ? nil : text
}

public struct DocumentDraft: Equatable, Sendable {
    public static let maxFiles = 10
    static let maxBytes = 15_000_000
    /// Gönderilmeyi bekleyen dosyalar bellekte durur.
    static let maxWaitingBytes = 40_000_000

    public let id: String
    public let editing: Bool
    public var type: String
    public var title = ""
    public var issued, validUntil: String?
    /// Bitişten kaç gün önce hatırlatılacağı; boşsa türün önerisi geçerlidir.
    public var noticeDays: Int?
    public var institution = ""
    public var notes = ""
    public internal(set) var stored: [StoredFile] = []
    public private(set) var added: [NewFile] = []

    init(_ view: HealthView) {
        id = UUID().uuidString.lowercased()
        editing = false
        type = view.documentTypes.first?.code ?? "other"
    }

    init(_ document: HealthDocument, _ view: HealthView) {
        id = document.id
        editing = true
        type = document.type
        // Ad yazılmamışsa sunucu türün adını gösterir.
        title = document.title == view.documentType(document.type)?.name ? "" : document.title
        issued = document.issued
        validUntil = document.validUntil
        noticeDays = document.noticeDays
        institution = document.institution ?? ""
        notes = document.notes ?? ""
        stored = document.files
    }

    func input() throws -> DocumentInput {
        if let issued, let validUntil, validUntil < issued { throw InvalidEntry(message: tr("Bitiş tarihi belge tarihinden önce olamaz.")) }
        return DocumentInput(type: type, title: filled(title), issued: issued, validUntil: validUntil, institution: filled(institution), notes: filled(notes),
                             noticeDays: noticeDays)
    }

    mutating func add(_ files: [NewFile]) throws {
        if stored.count + added.count + files.count > Self.maxFiles { throw InvalidEntry(message: tr("Bir belgeye en çok {0} dosya eklenebilir.", Self.maxFiles)) }
        if let big = files.first(where: { $0.data.count > Self.maxBytes }) { throw InvalidEntry(message: tr("{0} 15 MB'tan büyük.", big.name)) }
        if (added + files).reduce(0, { $0 + $1.data.count }) > Self.maxWaitingBytes {
            throw InvalidEntry(message: tr("Dosyalar bir seferde gönderilemeyecek kadar büyük. Önce ekledikleriniz ile kaydedin, sonra kalanını ekleyin."))
        }
        added += files
    }

    public mutating func remove(_ file: NewFile) { added.removeAll { $0 == file } }

    /// Dosya sunucuya ulaştı.
    mutating func uploaded(_ file: NewFile) {
        remove(file)
        stored.append(StoredFile(id: file.id, type: file.type))
    }
}

public struct MeasureDraft: Equatable, Sendable {
    public let id: String
    public let editing: Bool
    public var type: String
    public var day: String
    public var value = ""
    public var value2 = ""
    public var name = ""
    public var unit = ""
    public var low = ""
    public var high = ""

    init(_ view: HealthView, type: String) {
        id = UUID().uuidString.lowercased()
        editing = false
        self.type = type
        day = view.today
    }

    init(_ measure: Measure) {
        func text(_ n: Double?) -> String { n.map(formatNumber) ?? "" }
        id = measure.id
        editing = true
        type = measure.type
        day = measure.day
        value = text(measure.value)
        value2 = text(measure.value2)
        name = measure.name ?? ""
        unit = measure.unit ?? ""
        low = text(measure.low)
        high = text(measure.high)
    }

    public var pressure: Bool { type == "bloodPressure" }
    public var other: Bool { type == "otherLab" }

    func input(_ kind: HealthView.MeasureType) throws -> MeasureInput {
        func read(_ text: String) throws -> Double {
            guard let number = parseNumber(text, decimals: kind.max > 1000 ? 2 : max(2, kind.decimals)) else { throw InvalidEntry(message: tr("Sayıları rakamla yazın, örneğin 27,5.")) }
            return number
        }
        var input = MeasureInput(type: type, day: day, value: try read(value))
        if pressure { input.value2 = try read(value2) }
        if other {
            guard let name = filled(name) else { throw InvalidEntry(message: tr("Tahlilin adını yazın.")) }
            guard let unit = filled(unit) else { throw InvalidEntry(message: tr("Tahlilin birimini yazın.")) }
            input.name = name
            input.unit = unit
        }
        if kind.group == "lab" {
            input.low = try filled(low).map(read)
            input.high = try filled(high).map(read)
        }
        return input
    }
}

/// Ham değerleri sunucunun kabul ettiği basamağa yuvarlar; sınır dışındaki değer aktarımın tamamını durdurmasın diye atlanır.
func importable(_ values: [DailyValue], _ view: HealthView) -> [DailyValue] {
    values.compactMap { item in
        guard let kind = view.measureType(item.type), item.value.isFinite, item.value2?.isFinite != false, item.day <= view.today else { return nil }
        let scale = pow(10, Double(kind.decimals))
        var next = item
        next.value = (item.value * scale).rounded() / scale
        next.value2 = item.value2.map { ($0 * scale).rounded() / scale }
        guard next.value >= kind.min, next.value <= kind.max else { return nil }
        if item.type == "bloodPressure" {
            guard let low = next.value2, low >= 20, low <= 200, low < next.value else { return nil }
        }
        return next
    }
}

/// Uyku saatleri. Gece uykusu uyanılan güne yazılsın diye gün 18.00'de başlar; telefon ve saatin çakışan kayıtları bir kez sayılır.
public func sleepHours(_ asleep: [DateInterval], calendar: Calendar) -> [DailyValue] {
    var nights: [Date: TimeInterval] = [:]
    var counted = Date.distantPast
    for sleep in asleep.sorted(by: { $0.start < $1.start }) {
        let start = max(sleep.start, counted)
        guard sleep.end > start else { continue }
        nights[calendar.startOfDay(for: sleep.start.addingTimeInterval(6 * 3600)), default: 0] += sleep.end.timeIntervalSince(start)
        counted = sleep.end
    }
    return nights.sorted { $0.key < $1.key }.map { DailyValue(type: "sleepHours", day: isoDay($0.key, calendar), value: $0.value / 3600) }
}

/// Telefonun takvimindeki gün, "2026-12-23" biçiminde.
public func isoDay(_ date: Date, _ calendar: Calendar) -> String {
    let c = calendar.dateComponents([.year, .month, .day], from: date)
    return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!)
}
