import Foundation

private let months = ["Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"]
private let weekdays = ["Pazar", "Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi"]
private let turkeyOffset: TimeInterval = 3 * 3600

private var utc: Calendar {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(secondsFromGMT: 0)!
    return calendar
}

public func date(_ iso: String) -> Date { ISO8601DateFormatter().date(from: iso) ?? .distantPast }

private func local(_ date: Date) -> DateComponents {
    utc.dateComponents([.year, .month, .day, .hour, .minute, .second, .weekday], from: date.addingTimeInterval(turkeyOffset))
}

private func dayDate(_ day: String) -> Date { date("\(day)T00:00:00Z") }

public func formatTime(_ iso: String) -> String { turkeyTime(date(iso)) }

/// Anın Türkiye'deki günü (YYYY-AA-GG) ve saati (SS:DD).
public func turkeyDay(_ date: Date) -> String {
    String(ISO8601DateFormatter().string(from: date.addingTimeInterval(turkeyOffset)).prefix(10))
}

public func turkeyTime(_ date: Date) -> String {
    let c = local(date)
    return String(format: "%02d:%02d", c.hour!, c.minute!)
}

/// Canlı ölçümün saati, telefonun saat diliminde ve her zaman iki haneli ("13:05").
public func formatClock(_ date: Date, timeZone: TimeZone = .current) -> String {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = timeZone
    let c = calendar.dateComponents([.hour, .minute], from: date)
    return String(format: "%02d:%02d", c.hour!, c.minute!)
}

public func formatDateTime(_ iso: String) -> String {
    let c = local(date(iso))
    return "\(c.day!) \(months[c.month! - 1]) \(formatTime(iso))"
}

public func formatDay(_ day: String) -> String {
    let c = utc.dateComponents([.year, .month, .day, .weekday], from: dayDate(day))
    return "\(c.day!) \(months[c.month! - 1]) \(c.year!), \(weekdays[c.weekday! - 1])"
}

/// Gün başlığı: yakın günler adıyla, diğerleri haftanın günüyle.
public func dayTitle(_ day: String, today: String) -> String {
    if day == today { return "Bugün" }
    if day == addDays(today, -1) { return "Dün" }
    return weekdays[utc.component(.weekday, from: dayDate(day)) - 1]
}

public func addDays(_ day: String, _ delta: Int) -> String {
    let next = dayDate(day).addingTimeInterval(Double(delta) * 86_400)
    return String(ISO8601DateFormatter().string(from: next).prefix(10))
}

public func ageMinutes(_ iso: String, now: String) -> Int { Int(date(now).timeIntervalSince(date(iso)) / 60) }

/// Grafikte gün içindeki konum, 0..1.
public func dayFraction(_ iso: String) -> Double {
    let c = local(date(iso))
    return Double(c.hour! * 3600 + c.minute! * 60 + c.second!) / 86_400
}

public func formatAge(_ minutes: Int) -> String {
    minutes < 60 ? "\(minutes) dakika önce" : "\(minutes / 60) saat \(minutes % 60) dakika önce"
}

/// "22 dakikadır", "1 saat 5 dakikadır".
public func formatDuration(_ minutes: Int) -> String { formatAge(minutes).replacingOccurrences(of: " önce", with: "dır") }

public func formatNumber(_ n: Double) -> String {
    let rounded = (n * 1000).rounded() / 1000
    let text = rounded == rounded.rounded() ? String(Int(rounded)) : String(rounded)
    return text.replacingOccurrences(of: ".", with: ",")
}

public func formatUnits(_ n: Double?) -> String { n.map { "\(formatNumber($0)) ünite" } ?? "bilinmiyor" }

private let statuses = [
    "recommended": "Önerildi, uygulanmadı", "started": "Başlatıldı, teyit bekliyor", "completed": "Tamamlandı",
    "partial": "Kısmen uygulandı", "cancelled": "İptal edildi",
]
private let deliveries = ["bolus": "Pompa bolusu", "microbolus": "Otomatik mikrobolus", "basal": "Bazal", longActing: "Uzun etkili insülin"]
private let verifications = [
    "verified": "Doğrulandı", "unverified": "Doğrulanmadı", "conflict": "Çelişkili: kaynaklar farklı bilgi veriyor",
]

public func gapText(_ gap: Gap) -> String {
    switch gap.code {
    case "PENDING": "\(gap.count ?? 0) uygulama teyit bekliyor"
    case "UNKNOWN_AMOUNT": "\(gap.count ?? 0) kayıtta verilen miktar bilinmiyor"
    case "CONFLICT": "\(gap.count ?? 0) kayıtta kaynaklar çelişiyor"
    case "POSSIBLE_DUPLICATE": "\(gap.count ?? 0) kayıt başka bir kaydın kopyası olabilir"
    case "CANCELLED_AMOUNT": "\(gap.count ?? 0) iptal kaydında bildirilen miktar toplama katılmadı"
    case "BASAL_UNFINISHED": "\(gap.count ?? 0) bazal dilimi henüz bitmedi, miktarı sayılmadı"
    case "BASAL_UNSPLIT": "\(gap.count ?? 0) kısmi bazal dilimi günlere bölünemedi, sayılmadı"
    case "BASAL_HOLE": "Bazal verisinde boşluk var"
    default: "Bilinmeyen eksik: \(gap.code)"
    }
}

public struct Row: Sendable {
    public let time: String
    public let title: String
    public let value: String
    public let status: String?
    public let source: String
    public var spoken: String { [time, title, value, status, source].compactMap { $0 }.joined(separator: ", ") }
}

private func insulinTitle(_ e: CareEvent) -> String {
    if e.status == "recommended" { return "Bolus önerisi" }
    if e.delivery == "bolus" && e.source.kind == "manual" { return "Elle girilen bolus" }
    return deliveries[e.delivery ?? ""] ?? ""
}

private func describe(_ e: CareEvent) -> Row {
    let time = e.carriedOver == true ? formatDateTime(e.effectiveAt) : formatTime(e.effectiveAt)
    switch e.type {
    case "meal":
        return Row(time: time, title: "Öğün: \(e.name ?? "")",
                   value: e.consumedCarbsG.map { "\(formatNumber($0)) g karbonhidrat" } ?? "Karbonhidrat bilinmiyor",
                   status: nil, source: e.source.name)
    case "sensor", "fingerstick":
        return Row(time: time, title: e.type == "sensor" ? "Sensör ölçümü" : "Parmak ucu ölçümü",
                   value: "\(e.value.map(String.init) ?? "bilinmiyor") mg/dL", status: nil, source: e.source.name)
    default:
        let status = e.verification == "conflict" ? "Çelişkili kayıt"
            : e.possibleDuplicateOf != nil ? "Olası kopya"
            : (statuses[e.status ?? ""] ?? "") + (e.separateFrom != nil ? " · Ayrı doz olarak onaylandı" : "")
        var value: String
        if let counted = e.countedUnits {
            value = "\(formatUnits(counted)) \(e.splitEstimate == true ? "bu güne düşen tahmini pay" : "verildi")"
        }
        else if e.verification == "conflict" { value = "Verilen miktar belirsiz" }
        else if e.possibleDuplicateOf != nil { value = "\(formatUnits(e.deliveredUnits)) bildirildi" }
        else if e.status == "recommended" { value = "\(formatUnits(e.requestedUnits)) öneri" }
        else if e.status == "started" { value = "\(formatUnits(e.requestedUnits)) istendi" }
        else if e.status == "cancelled", (e.deliveredUnits ?? 0) > 0 { value = "\(formatUnits(e.deliveredUnits)) bildirildi" }
        else if e.status == "cancelled" { value = "\(formatUnits(e.requestedUnits)) istenmişti" }
        else { value = "Verilen miktar bilinmiyor" }
        if e.delivery == "basal", let rate = e.rateUnitsPerHour { value += " · hız \(formatNumber(rate)) ünite/saat" }
        return Row(time: time, title: insulinTitle(e),
                   value: value, status: e.countedUnits == nil ? "\(status). Toplama katılmadı" : status, source: e.source.name)
    }
}

/// Kaydetme sonrası gösterilen cümle; kaydın sunucuda durduğu gibi.
public func savedText(_ e: CareEvent) -> String {
    let row = describe(e)
    return "Kaydedildi: \(formatDateTime(e.effectiveAt)), \(row.title), \(row.value)."
        + (e.possibleDuplicateOf != nil
            ? " Başka bir dozun kopyası olabileceği için toplama katılmadı. Ayrı bir dozsa listeden kaydı açıp onaylayın." : "")
}

public func detailFields(_ e: CareEvent) -> [(label: String, value: String)] {
    let timeLabel = e.type == "insulin" ? "Uygulama zamanı" : e.type == "meal" ? "Tüketim zamanı" : "Ölçüm zamanı"
    var fields: [(String, String)] = [
        (timeLabel, formatDateTime(e.effectiveAt)),
        ("Sisteme ulaştı", formatDateTime(e.receivedAt)),
        ("Kaynak", e.source.name),
        ("Kaynak olay kimliği", e.sourceEventId),
        ("Doğrulama", verifications[e.verification] ?? e.verification),
    ]
    switch e.type {
    case "meal":
        fields.append(("Tüketilen karbonhidrat", e.consumedCarbsG.map { "\(formatNumber($0)) g" } ?? "bilinmiyor"))
    case "insulin":
        fields += [
            ("Durum", statuses[e.status ?? ""] ?? ""),
            ("İstenen veya önerilen", formatUnits(e.requestedUnits)),
            ("Verildiği bildirilen", formatUnits(e.deliveredUnits)),
            ("Teslim toplamına katılan", e.countedUnits.map {
                formatUnits($0) + (e.splitEstimate == true ? " (süreye göre tahmin)" : "")
            } ?? "katılmadı"),
            ("Birim", "ünite (U)"),
        ]
        if e.delivery == "basal" {
            fields.append(("Bazal hız", e.rateUnitsPerHour.map { "\(formatNumber($0)) ünite/saat" } ?? "bilinmiyor"))
            fields.append(("Dilim bitişi", e.endsAt.map(formatDateTime) ?? "bilinmiyor"))
        }
        if let other = e.possibleDuplicateOf { fields.append(("Olası kopyası olduğu kayıt", other)) }
        if let other = e.separateFrom { fields.append(("Ayrı doz olarak onaylandığı kayıt", other)) }
        for other in e.mergedFrom ?? [] {
            let status = (statuses[other.status] ?? "").lowercased(with: Locale(identifier: "tr"))
            fields.append(("Eşleşen kopya", "\(other.source.name) (\(other.sourceEventId)), \(status), "
                + "verilen: \(formatUnits(other.deliveredUnits)), ulaştı: \(formatDateTime(other.receivedAt))"))
        }
    default:
        fields.append(("Değer", e.value.map(String.init) ?? "bilinmiyor"))
        fields.append(("Birim", e.unit ?? "mg/dL"))
    }
    return fields.map { (label: $0.0, value: $0.1) }
}

/// Kayıt için sunulacak "ayrı doz" seçimi: onaylama ya da onayı geri alma.
public struct SeparateChoice: Sendable {
    public let otherId: String
    public let separate: Bool
    public let text: String
    public let button: String
}

public func separateChoice(_ e: CareEvent, in events: [CareEvent]) -> SeparateChoice? {
    let separate = e.possibleDuplicateOf != nil
    if separate && e.separateConfirmable != true { return nil }
    guard let otherId = e.possibleDuplicateOf ?? e.separateFrom else { return nil }
    let name = events.first { $0.id == otherId }.map {
        "\(formatDateTime($0.effectiveAt)), \(insulinTitle($0)), \(formatUnits($0.deliveredUnits)), \($0.source.name)"
    } ?? "\(otherId) (bu günün listesinde değil)"
    let units = formatUnits(e.deliveredUnits)
    return separate
        ? SeparateChoice(otherId: otherId, separate: true,
                         text: "Şu kaydın kopyası olabilir: \(name). Yalnız iki doz da gerçekten verildiyse onaylayın. "
                             + "Onaylarsanız \(units) toplama eklenir.",
                         button: "Ayrı doz olarak onayla")
        : SeparateChoice(otherId: otherId, separate: false,
                         text: "Şu kayıttan ayrı doz olarak onaylandı: \(name). Onayı geri alırsanız \(units) toplamdan çıkar.",
                         button: "Onayı geri al")
}

public enum Filter: String, CaseIterable, Sendable {
    case all = "Tümü", glucose = "Şeker", meal = "Öğün", insulin = "İnsülin"

    /// Paylaşılmayan türün süzgeci gösterilmez.
    public func shown(in view: DayView) -> Bool {
        switch self {
        case .all: true
        case .glucose: view.shares("glucose")
        case .meal: view.shares("meals")
        case .insulin: view.shares("insulin")
        }
    }
}

/// Zaman çizelgesi satırı: tek kayıt ya da bir saatin sensör ölçümleri.
public struct Item: Identifiable, Sendable {
    public let id: String
    public let events: [CareEvent]

    public init(id: String, events: [CareEvent]) {
        self.id = id
        self.events = events
    }

    public var row: Row {
        let first = events[0]
        guard first.type == "sensor" else { return describe(first) }
        let values = events.compactMap(\.value)
        return Row(time: "\(formatTime(first.effectiveAt).prefix(2)):00", title: "Sensör · \(values.count) ölçüm",
                   value: "\(values.min() ?? 0)–\(values.max() ?? 0) mg/dL", status: nil, source: first.source.name)
    }
}

/// Sensör ölçümleri saatlik gruplanır; liste en yeniden eskiye sıralanır.
public func toItems(_ events: [CareEvent], _ filter: Filter) -> [Item] {
    let shown = events.filter {
        switch filter {
        case .all: true
        case .glucose: $0.isGlucose
        case .meal: $0.type == "meal"
        case .insulin: $0.type == "insulin"
        }
    }
    let groups = Dictionary(grouping: shown.filter { $0.type == "sensor" }) { String(formatTime($0.effectiveAt).prefix(2)) }
        .map { Item(id: "sensor-\($0.key)", events: $0.value) }
    let others = shown.filter { $0.type != "sensor" }.map { Item(id: $0.id, events: [$0]) }
    return (others + groups).sorted {
        let a = date($0.events[0].effectiveAt), b = date($1.events[0].effectiveAt)
        return a == b ? $0.id < $1.id : a > b
    }
}

/// Listenin sonunda açılıp kapanan gruplara toplanan kayıtlar: saatlik sensör ölçümleri ve bazal dilimleri.
public struct FoldedItems: Sendable {
    public let items: [Item]
    public let sensor: [Item]
    public let basal: [Item]

    public init(_ all: [Item]) {
        sensor = all.filter { $0.events[0].type == "sensor" }
        basal = all.filter { $0.events[0].delivery == "basal" }
        items = all.filter { $0.events[0].type != "sensor" && $0.events[0].delivery != "basal" }
    }

    /// Örnek: "167 ölçüm" ve "72–212".
    public var sensorCount: Int { sensor.reduce(0) { $0 + $1.events.count } }
    public var sensorRange: String {
        let values = sensor.flatMap(\.events).compactMap(\.value)
        guard let low = values.min(), let high = values.max() else { return "bilinmiyor" }
        return "\(low)–\(high)"
    }

    public var basalNote: String {
        let unknown = basal.filter { $0.events[0].countedUnits == nil }.count
        return "\(basal.count) dilim" + (unknown > 0 ? ", \(unknown) dilim toplama katılmadı" : "")
    }
}

/// Listede tek bakışta okunan kısa biçim. Sesli okuma `Row.spoken` ile tam metni verir.
public struct ShortRow: Sendable {
    public let title: String
    public let value: String
    /// Değerin altındaki satırlar.
    public let notes: [String]
    /// Toplama katılmayan doz soluk yazılır; ayrıca metinle de belirtilir.
    public let counted: Bool
}

/// Lejantta ve listede kullanılan "?" bilinmeyen miktardır; sıfır yazılmaz.
public func mealAmount(_ e: CareEvent) -> String { e.consumedCarbsG.map { "\(formatNumber($0)) g" } ?? "? g" }

public func shortRow(_ e: CareEvent) -> ShortRow {
    let time = e.carriedOver == true ? formatDateTime(e.effectiveAt) : formatTime(e.effectiveAt)
    switch e.type {
    case "meal":
        return ShortRow(title: e.name ?? "Öğün", value: mealAmount(e),
                        notes: ["\(time) · Öğün"] + (e.consumedCarbsG == nil ? ["Karbonhidrat bilinmiyor"] : []), counted: true)
    case "sensor", "fingerstick":
        return ShortRow(title: e.type == "sensor" ? "Sensör" : "Parmak ucu", value: e.value.map(String.init) ?? "?",
                        notes: ["\(time) · mg/dL"], counted: true)
    default:
        let state = e.verification == "conflict" ? "Çelişkili kayıt"
            : e.possibleDuplicateOf != nil ? "Olası kopya"
            : e.status == "completed" ? "Verildi" : e.status == "started" ? "Teyit bekliyor" : statuses[e.status ?? ""] ?? ""
        // Uygulanmış sayılan kayıtta istenen miktar, verilen miktar gibi gösterilmez.
        let asked = ["recommended", "started", "cancelled"].contains(e.status) ? e.requestedUnits : nil
        let units = e.countedUnits ?? (e.verification == "conflict" ? nil : e.deliveredUnits ?? asked)
        var notes = ["\(time) · \(state)"]
        if e.separateFrom != nil { notes.append("Ayrı doz olarak onaylandı") }
        if e.splitEstimate == true { notes.append("Bu güne düşen tahmini pay") }
        if let requested = e.requestedUnits, requested != units { notes.append("\(formatUnits(requested)) istendi") }
        if e.delivery == "basal", let rate = e.rateUnitsPerHour { notes.append("Hız \(formatNumber(rate)) ünite/saat") }
        if e.countedUnits == nil { notes.append("Toplama katılmadı") }
        return ShortRow(title: insulinTitle(e), value: units.map { formatUnits($0) } ?? "? ünite",
                        notes: notes, counted: e.countedUnits != nil)
    }
}

/// Grafiğin altındaki doz şeridinde gösterilecek kayıt mı? Öneri ve iptal gösterilmez.
public func inDoseLane(_ e: CareEvent) -> Bool {
    e.type == "insulin" && e.delivery != "basal" && e.delivery != longActing && e.status != "recommended" && e.status != "cancelled"
}

/// Olası kopya ekranı: iki kayıt, aralarındaki süre ve onayın toplama etkisi.
public struct DosePair: Sendable {
    public let first: CareEvent
    public let second: CareEvent
    public let distance: String

    /// Eşi bu günün listesinde olmayan kayıtta nil döner.
    public init?(_ e: CareEvent, in events: [CareEvent]) {
        guard let otherId = e.possibleDuplicateOf ?? e.separateFrom,
              let other = events.first(where: { $0.id == otherId }) else { return nil }
        let pair = [e, other].sorted { date($0.effectiveAt) < date($1.effectiveAt) }
        (first, second) = (pair[0], pair[1])
        let minutes = ageMinutes(first.effectiveAt, now: second.effectiveAt)
        distance = (minutes == 0 ? "Aynı dakikada" : "\(minutes) dakika arayla") + ", " + formatDateTime(first.effectiveAt).dropLast(6)
    }
}
