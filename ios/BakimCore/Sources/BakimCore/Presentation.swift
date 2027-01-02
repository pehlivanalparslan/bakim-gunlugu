import Foundation

private var months: [String] { [tr("Ocak"), tr("Şubat"), tr("Mart"), tr("Nisan"), tr("Mayıs"), tr("Haziran"), tr("Temmuz"), tr("Ağustos"), tr("Eylül"), tr("Ekim"), tr("Kasım"), tr("Aralık")] }
private var weekdays: [String] { [tr("Pazar"), tr("Pazartesi"), tr("Salı"), tr("Çarşamba"), tr("Perşembe"), tr("Cuma"), tr("Cumartesi")] }
private let turkeyOffset: TimeInterval = 3 * 3600

private var utc: Calendar {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(secondsFromGMT: 0)!
    return calendar
}

/// Sunucu anı saniyenin kesriyle de yazar; ISO8601DateFormatter kesri okumaz.
public func date(_ iso: String) -> Date {
    ISO8601DateFormatter().date(from: iso.replacingOccurrences(of: #"\.\d+"#, with: "", options: .regularExpression)) ?? .distantPast
}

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

/// Telefonun saatine göre gün ve saat: "26 Aralık 14:05".
public func formatDayClock(_ time: Date) -> String {
    let day = time.formatted(Date.ISO8601FormatStyle(timeZone: .current).year().month().day())
    return "\(formatDayMonth(day)) \(formatClock(time))"
}

/// Grafikte görünen aralık: "Bugün 10:20–14:20", "Dün 22:10 – bugün 02:10". İki günden eskisi tarihle yazılır.
public func formatSpan(from: Date, to: Date, now: Date, timeZone: TimeZone = .current) -> String {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = timeZone
    func named(_ time: Date, _ text: String, first: Bool) -> String {
        if calendar.isDate(time, inSameDayAs: now) { return first ? tr("Bugün {0}", text) : tr("bugün {0}", text) }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(time, inSameDayAs: yesterday) {
            return first ? tr("Dün {0}", text) : tr("dün {0}", text)
        }
        return "\(formatDayMonth(time.formatted(Date.ISO8601FormatStyle(timeZone: timeZone).year().month().day()))) \(text)"
    }
    let start = formatClock(from, timeZone: timeZone), end = formatClock(to, timeZone: timeZone)
    if calendar.isDate(from, inSameDayAs: to) { return named(from, "\(start)–\(end)", first: true) }
    return "\(named(from, start, first: true)) – \(named(to, end, first: false))"
}

/// Bugünkü an yalnız saatiyle yazılır; dünkü bolus bugünkü sanılmasın diye başka günün adı da yazılır.
public func formatRecent(_ time: Date, now: Date = .now) -> String {
    Calendar.current.isDate(time, inSameDayAs: now) ? formatClock(time) : formatDayClock(time)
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
    if day == today { return tr("Bugün") }
    if day == addDays(today, -1) { return tr("Dün") }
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
    minutes < 60 ? tr("{0} dakika önce", minutes) : tr("{0} saat {1} dakika önce", minutes / 60, minutes % 60)
}

/// "22 dakikadır", "1 saat 5 dakikadır".
public func formatDuration(_ minutes: Int) -> String { 
    minutes < 60 ? tr("{0} dakikadır", minutes) : tr("{0} saat {1} dakikadır", minutes / 60, minutes % 60)
 }

public func formatNumber(_ n: Double) -> String {
    let rounded = (n * 1000).rounded() / 1000
    let text = rounded == rounded.rounded() ? String(Int(rounded)) : String(rounded)
    return text.replacingOccurrences(of: ".", with: Language.decimal)
}

public func formatUnits(_ n: Double?) -> String { n.map { tr("{0} ünite", formatNumber($0)) } ?? tr("bilinmiyor") }

private var statuses: [String: String] {
    [
        "recommended": tr("Önerildi, uygulanmadı"), "started": tr("Başlatıldı, teyit bekliyor"), "completed": tr("Tamamlandı"),
        "partial": tr("Kısmen uygulandı"), "cancelled": tr("İptal edildi"),
    ]

}
private var deliveries: [String: String] { ["bolus": tr("Pompa bolusu"), "microbolus": tr("Otomatik mikrobolus"), "basal": tr("Bazal"), longActing: tr("Uzun etkili insülin")] }
private var verifications: [String: String] {
    [
        "verified": tr("Doğrulandı"), "unverified": tr("Doğrulanmadı"), "conflict": tr("Çelişkili: kaynaklar farklı bilgi veriyor"),
    ]
}

public func gapText(_ gap: Gap) -> String {
    switch gap.code {
    case "PENDING": tr("{0} uygulama teyit bekliyor", gap.count ?? 0)
    case "UNKNOWN_AMOUNT": tr("{0} kayıtta verilen miktar bilinmiyor", gap.count ?? 0)
    case "CONFLICT": tr("{0} kayıtta kaynaklar çelişiyor", gap.count ?? 0)
    case "POSSIBLE_DUPLICATE": tr("{0} kayıt başka bir kaydın kopyası olabilir", gap.count ?? 0)
    case "CANCELLED_AMOUNT": tr("{0} iptal kaydında bildirilen miktar toplama katılmadı", gap.count ?? 0)
    case "BASAL_UNFINISHED": tr("{0} bazal dilimi henüz bitmedi, miktarı sayılmadı", gap.count ?? 0)
    case "BASAL_UNSPLIT": tr("{0} kısmi bazal dilimi günlere bölünemedi, sayılmadı", gap.count ?? 0)
    case "BASAL_HOLE": tr("Bazal verisinde boşluk var")
    default: tr("Bilinmeyen eksik: {0}", gap.code)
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
    if e.status == "recommended" { return tr("Bolus önerisi") }
    if e.delivery == "bolus" && e.source.kind == "manual" { return tr("Elle girilen bolus") }
    return deliveries[e.delivery ?? ""] ?? ""
}

private func describe(_ e: CareEvent) -> Row {
    let time = e.carriedOver == true ? formatDateTime(e.effectiveAt) : formatTime(e.effectiveAt)
    switch e.type {
    case "meal":
        return Row(time: time, title: tr("Öğün: {0}", e.name ?? ""),
                   value: e.consumedCarbsG.map { tr("{0} g karbonhidrat", formatNumber($0)) } ?? tr("Karbonhidrat bilinmiyor"),
                   status: nil, source: e.source.name)
    case "sensor", "fingerstick":
        return Row(time: time, title: e.type == "sensor" ? tr("Sensör ölçümü") : tr("Parmak ucu ölçümü"),
                   value: "\(e.value.map(String.init) ?? tr("bilinmiyor")) mg/dL", status: nil, source: e.source.name)
    default:
        let status = e.verification == "conflict" ? tr("Çelişkili kayıt")
            : e.possibleDuplicateOf != nil ? tr("Olası kopya")
            : (statuses[e.status ?? ""] ?? "") + (e.separateFrom != nil ? tr(" · Ayrı doz olarak onaylandı") : "")
        var value: String
        if let counted = e.countedUnits {
            value = e.splitEstimate == true ? tr("{0} bu güne düşen tahmini pay", formatUnits(counted)) : tr("{0} verildi", formatUnits(counted))
        }
        else if e.verification == "conflict" { value = tr("Verilen miktar belirsiz") }
        else if e.possibleDuplicateOf != nil { value = tr("{0} bildirildi", formatUnits(e.deliveredUnits)) }
        else if e.status == "recommended" { value = tr("{0} öneri", formatUnits(e.requestedUnits)) }
        else if e.status == "started" { value = tr("{0} istendi", formatUnits(e.requestedUnits)) }
        else if e.status == "cancelled", (e.deliveredUnits ?? 0) > 0 { value = tr("{0} bildirildi", formatUnits(e.deliveredUnits)) }
        else if e.status == "cancelled" { value = tr("{0} istenmişti", formatUnits(e.requestedUnits)) }
        else { value = tr("Verilen miktar bilinmiyor") }
        if e.delivery == "basal", let rate = e.rateUnitsPerHour { value += tr(" · hız {0} ünite/saat", formatNumber(rate)) }
        return Row(time: time, title: insulinTitle(e),
                   value: value, status: e.countedUnits == nil ? tr("{0}. Toplama katılmadı", status) : status, source: e.source.name)
    }
}

/// Kaydetme sonrası gösterilen cümle; kaydın sunucuda durduğu gibi.
public func savedText(_ e: CareEvent) -> String {
    let row = describe(e)
    return tr("Kaydedildi: {0}, {1}, {2}.{3}", formatDateTime(e.effectiveAt), row.title, row.value, (e.possibleDuplicateOf != nil
            ? tr(" Başka bir dozun kopyası olabileceği için toplama katılmadı. Ayrı bir dozsa listeden kaydı açıp onaylayın.") : ""))
}

public func detailFields(_ e: CareEvent) -> [(label: String, value: String)] {
    let timeLabel = e.type == "insulin" ? tr("Uygulama zamanı") : e.type == "meal" ? tr("Tüketim zamanı") : tr("Ölçüm zamanı")
    var fields: [(String, String)] = [
        (timeLabel, formatDateTime(e.effectiveAt)),
        (tr("Sisteme ulaştı"), formatDateTime(e.receivedAt)),
        (tr("Kaynak"), e.source.name),
        (tr("Kaynak olay kimliği"), e.sourceEventId),
        (tr("Doğrulama"), verifications[e.verification] ?? e.verification),
    ]
    switch e.type {
    case "meal":
        fields.append((tr("Tüketilen karbonhidrat"), e.consumedCarbsG.map { "\(formatNumber($0)) g" } ?? tr("bilinmiyor")))
    case "insulin":
        fields += [
            (tr("Durum"), statuses[e.status ?? ""] ?? ""),
            (tr("İstenen veya önerilen"), formatUnits(e.requestedUnits)),
            (tr("Verildiği bildirilen"), formatUnits(e.deliveredUnits)),
            (tr("Teslim toplamına katılan"), e.countedUnits.map {
                formatUnits($0) + (e.splitEstimate == true ? tr(" (süreye göre tahmin)") : "")
            } ?? tr("katılmadı")),
            (tr("Birim"), tr("ünite (U)")),
        ]
        if e.delivery == "basal" {
            fields.append((tr("Bazal hız"), e.rateUnitsPerHour.map { tr("{0} ünite/saat", formatNumber($0)) } ?? tr("bilinmiyor")))
            fields.append((tr("Dilim bitişi"), e.endsAt.map(formatDateTime) ?? tr("bilinmiyor")))
        }
        if let other = e.possibleDuplicateOf { fields.append((tr("Olası kopyası olduğu kayıt"), other)) }
        if let other = e.separateFrom { fields.append((tr("Ayrı doz olarak onaylandığı kayıt"), other)) }
        for other in e.mergedFrom ?? [] {
            let status = (statuses[other.status] ?? "").lowercased(with: Language.locale)
            fields.append((tr("Eşleşen kopya"), tr("{0} ({1}), {2}, verilen: {3}, ulaştı: {4}", other.source.name, other.sourceEventId, status, formatUnits(other.deliveredUnits), formatDateTime(other.receivedAt))))
        }
    default:
        fields.append((tr("Değer"), e.value.map(String.init) ?? tr("bilinmiyor")))
        fields.append((tr("Birim"), e.unit ?? "mg/dL"))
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
    } ?? tr("{0} (bu günün listesinde değil)", otherId)
    let units = formatUnits(e.deliveredUnits)
    return separate
        ? SeparateChoice(otherId: otherId, separate: true,
                         text: tr("Şu kaydın kopyası olabilir: {0}. Yalnız iki doz da gerçekten verildiyse onaylayın. Onaylarsanız {1} toplama eklenir.", name, units),
                         button: tr("Ayrı doz olarak onayla"))
        : SeparateChoice(otherId: otherId, separate: false,
                         text: tr("Şu kayıttan ayrı doz olarak onaylandı: {0}. Onayı geri alırsanız {1} toplamdan çıkar.", name, units),
                         button: tr("Onayı geri al"))
}

public enum Filter: String, CaseIterable, Sendable {
    case all, glucose, meal, insulin

    public var label: String {
        switch self {
        case .all: tr("Tümü")
        case .glucose: tr("Şeker")
        case .meal: tr("Öğün")
        case .insulin: tr("İnsülin")
        }
    }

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
        return Row(time: "\(formatTime(first.effectiveAt).prefix(2)):00", title: tr("Sensör · {0} ölçüm", values.count),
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
        guard let low = values.min(), let high = values.max() else { return tr("bilinmiyor") }
        return "\(low)–\(high)"
    }

    public var basalNote: String {
        let unknown = basal.filter { $0.events[0].countedUnits == nil }.count
        return tr("{0} dilim", basal.count) + (unknown > 0 ? tr(", {0} dilim toplama katılmadı", unknown) : "")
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
        return ShortRow(title: e.name ?? tr("Öğün"), value: mealAmount(e),
                        notes: [tr("{0} · Öğün", time)] + (e.consumedCarbsG == nil ? [tr("Karbonhidrat bilinmiyor")] : []), counted: true)
    case "sensor", "fingerstick":
        return ShortRow(title: e.type == "sensor" ? tr("Sensör") : tr("Parmak ucu"), value: e.value.map(String.init) ?? "?",
                        notes: ["\(time) · mg/dL"], counted: true)
    default:
        let state = e.verification == "conflict" ? tr("Çelişkili kayıt")
            : e.possibleDuplicateOf != nil ? tr("Olası kopya")
            : e.status == "completed" ? tr("Verildi") : e.status == "started" ? tr("Teyit bekliyor") : statuses[e.status ?? ""] ?? ""
        // Uygulanmış sayılan kayıtta istenen miktar, verilen miktar gibi gösterilmez.
        let asked = ["recommended", "started", "cancelled"].contains(e.status) ? e.requestedUnits : nil
        let units = e.countedUnits ?? (e.verification == "conflict" ? nil : e.deliveredUnits ?? asked)
        var notes = ["\(time) · \(state)"]
        if e.separateFrom != nil { notes.append(tr("Ayrı doz olarak onaylandı")) }
        if e.splitEstimate == true { notes.append(tr("Bu güne düşen tahmini pay")) }
        if let requested = e.requestedUnits, requested != units { notes.append(tr("{0} istendi", formatUnits(requested))) }
        if e.delivery == "basal", let rate = e.rateUnitsPerHour { notes.append(tr("Hız {0} ünite/saat", formatNumber(rate))) }
        if e.countedUnits == nil { notes.append(tr("Toplama katılmadı")) }
        return ShortRow(title: insulinTitle(e), value: units.map { formatUnits($0) } ?? tr("? ünite"),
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
        distance = (minutes == 0 ? tr("Aynı dakikada") : tr("{0} dakika arayla", minutes)) + ", " + formatDateTime(first.effectiveAt).dropLast(6)
    }
}
