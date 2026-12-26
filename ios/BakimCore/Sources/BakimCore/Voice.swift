import Foundation

// Sesli komutların anlamı. Web (voice.ts) ve Android (Voice.kt) aynı kuralları uygular; üçü de contract/voice-cases.json ile sınanır.
// Emin olunmayan miktar veya saat tahmin edilmez, boş bırakılır. Hiçbir komut kendiliğinden kayıt oluşturmaz.

public enum Unsure: String, Sendable { case amount, time, weight }

public struct SpokenEntry: Equatable, Sendable {
    public var type: EntryType
    public var amount: Decimal?
    public var name: String?
    public var minutesAgo: Int?
    /// SS:DD; `minutesAgo` ile birlikte gelmez.
    public var time: String?
    public var unsure: [Unsure] = []
    /// İnsülinin türü söylenmediyse nil.
    public var isLongActing: Bool?
}

public enum VoiceCommand: Equatable, Sendable {
    public enum Question: String, Sendable { case glucose, insulin, carbs, now }
    public enum Place: String, Sendable { case live, diary, report, care, tasks, news, sharing, settings, today, previous, next }
    public enum Refusal: String, Sendable { case two, notDone, pump }

    case entry(SpokenEntry)
    case add(AddKind)
    case ask(Question)
    case go(Place)
    case refused(Refusal)
    case help
    case unknown
}

private struct Pattern: @unchecked Sendable {
    private let regex: NSRegularExpression
    init(_ text: String) { regex = try! NSRegularExpression(pattern: text) }

    func matches(_ word: String?) -> Bool {
        guard let word else { return false }
        return regex.firstMatch(in: word, range: NSRange(word.startIndex..., in: word)) != nil
    }

    func replace(_ text: String, _ template: String) -> String {
        regex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: template)
    }

    func groups(_ word: String?) -> [String]? {
        guard let word, let match = regex.firstMatch(in: word, range: NSRange(word.startIndex..., in: word)) else { return nil }
        return (0..<match.numberOfRanges).map { Range(match.range(at: $0), in: word).map { String(word[$0]) } ?? "" }
    }
}

private extension [String] {
    /// Sınır dışında nil.
    func at(_ index: Int) -> String? { indices.contains(index) ? self[index] : nil }
    func has(_ pattern: Pattern) -> Bool { contains(where: pattern.matches) }
}

private let turkish = Locale(identifier: "tr_TR")
private let ones = ["sıfır", "bir", "iki", "üç", "dört", "beş", "altı", "yedi", "sekiz", "dokuz"]
private let tens = ["", "on", "yirmi", "otuz", "kırk", "elli", "altmış", "yetmiş", "seksen", "doksan"]
private let digits = Pattern(#"^\d+(\.\d+)?$"#)
private let whole = Pattern(#"^\d+$"#)
/// ",5" yarımdır, 5 değil; "1,500" binlik mi ondalık mı belli olmadığından iki sayı sayılır.
private let signs = [
    (Pattern(#"(^|\s)-(?=[\d.,])"#), "$1 eksi "), (Pattern(#"(^|\s)[.,](?=\d)"#), "$1 0."),
    (Pattern(#"(\d)[.,](?=\d{3}(?!\d))"#), "$1 "), (Pattern(#"(\d),(?=\d)"#), "$1."),
]
private let suffixes = [(Pattern("['’][a-zçğıöşü]+"), " "), (Pattern(#"mg\s*/\s*dl"#), " mg ")]
private let tidying = [(Pattern(#"(\d)(?=[a-zçğıöşü])"#), "$1 "), (Pattern(#"[^\p{L}\d.:]+|[.:](?!\d)|(?<!\d)[.:]"#), " ")]

private func apply(_ rules: [(Pattern, String)], to text: String) -> String { rules.reduce(text) { $1.0.replace($0, $1.1) } }
private func tidy(_ text: String) -> [String] { apply(tidying, to: text).split(separator: " ").map(String.init) }

/// Kesme işaretinden sonrası ektir; bitişik yazılan birim ayrılır. "12:30" ve "2,5" tek sözcüktür.
private func words(_ text: String) -> [String] { tidy(apply(signs + suffixes, to: text.lowercased(with: turkish))) }

/// Başka dildeki sözü Türkçe kuralların tanıdığı sözcüklere çevirir; kurallar contract dosyasındadır ve üç uygulamada ortaktır.
public final class Phrasebook: Sendable {
    private struct File: Decodable {
        let clean, rules: [[String]]
        let names: [String: String]
    }

    fileprivate let names: [String: String]
    private let clean, rules: [(Pattern, String)]

    /// Dosya okunamazsa nil.
    init?(at url: URL?) {
        guard let url, let data = try? Data(contentsOf: url), let file = try? JSONDecoder().decode(File.self, from: data) else { return nil }
        names = file.names
        clean = file.clean.map { (Pattern($0[0]), $0[1]) }
        // Kural yalnız bütün sözcüğe uyar.
        rules = file.rules.map { (Pattern("(?<= )(?:\($0[0]))(?= )"), $0[1]) }
    }

    /// Dosya uygulamanın kendi paketindedir.
    private static let english = Phrasebook(at: Bundle.main.url(forResource: "voice-en", withExtension: "json"))
    public static var current: Phrasebook? { Language.code == "en" ? english : nil }

    /// Tanınmayan sözcük "~" ile işaretlenir; Türkçe bir sözcüğe benzese de karışmaz.
    fileprivate func words(_ text: String) -> [String] {
        let plain = tidy(apply(clean, to: apply(signs, to: text.lowercased(with: Locale(identifier: "en_US_POSIX")))))
        let said = rules.reduce(" \(plain.joined(separator: " ")) ") { rest, rule in
            rule.0.replace(rest, rule.1).split(separator: " ").reduce(into: " ") { $0 += $1 + " " }
        }
        return said.split(separator: " ").map { word in
            if word.first == "@" { return String(word.dropFirst()) }
            return word.first == "~" || word.first!.isNumber ? String(word) : "~\(word)"
        }
    }
}

private struct Number {
    var value: Decimal
    var next: Int
    var from = 0
}

private func decimal(_ text: String) -> Decimal { Decimal(string: text, locale: Locale(identifier: "en_US_POSIX")) ?? 0 }
private extension Decimal {
    var int: Int { Int(truncating: self as NSDecimalNumber) }
    var isWhole: Bool { Decimal(int) == self }
}

/// `list[i]` konumunda başlayan sayı: "iki yüz on beş", "iki virgül beş", "4 buçuk".
private func numberAt(_ list: [String], _ i: Int) -> Number? {
    guard let word = list.at(i) else { return nil }
    if word == "yarım" { return Number(value: decimal("0.5"), next: i + 1) }
    guard let first = digits.matches(word) ? Number(value: decimal(word), next: i + 1) : wholeAt(list, i) else { return nil }
    if word.contains(".") { return first }
    let next = first.next
    if list.at(next) == "buçuk" { return Number(value: first.value + decimal("0.5"), next: next + 1) }
    if list.at(next) == "virgül" || list.at(next) == "nokta" {
        var zeros = "", at = next + 1
        while list.at(at) == "sıfır" { zeros += "0"; at += 1 }
        if let part = list.at(at), whole.matches(part) { return Number(value: decimal("\(first.value).\(zeros)\(part)"), next: at + 1) }
        if let part = wholeAt(list, at) { return Number(value: decimal("\(first.value).\(zeros)\(part.value)"), next: part.next) }
    }
    return first
}

/// Sözcükle söylenen 0–999.
private func wholeAt(_ list: [String], _ i: Int) -> Number? {
    func index(_ names: [String], _ at: Int) -> Int { list.at(at).flatMap(names.firstIndex) ?? -1 }
    if list.at(i) == "sıfır" { return Number(value: 0, next: i + 1) }
    var at = i, value = 0
    let one = index(ones, at)
    if list.at(at) == "yüz" { value = 100; at += 1 } else if one > 1, list.at(at + 1) == "yüz" { value = one * 100; at += 2 }
    let ten = index(tens, at)
    if ten > 0 { value += ten * 10; at += 1 }
    let last = index(ones, at)
    if last > 0 { value += last; at += 1 }
    return at == i ? nil : Number(value: Decimal(value), next: at)
}

private func numbers(_ list: [String]) -> [Number] {
    var found: [Number] = [], i = 0
    while i < list.count {
        if let n = numberAt(list, i) {
            found.append(Number(value: n.value, next: n.next, from: i))
            i = n.next
        } else { i += 1 }
    }
    return found
}

private let mealTimes: Set = ["sabah", "öğle", "öğlen", "akşam", "gece"]
private let vague: Set = ["dün", "yarın", "evvelsi", "sabah", "sabahleyin", "öğlen", "öğle", "öğleden", "akşam", "akşamüstü", "gece", "ikindi",
                          "önce", "sonra", "demin", "geçen"]
private let clock = Pattern(#"^(\d{1,2})([:.])(\d{2})$"#)
private let locative = Pattern("(?<=.{2})[dt][ea]$")
private let amountUnit = Pattern("^(ünite|gram|gr|g|mg|karbonhidrat)")
private let mealOfDay = Pattern("^(yeme|kahvalt)")

private struct Timed {
    var rest: [String]
    var minutesAgo: Int?
    var time: String?
    var unsure = false
}

/// Zamanı ayırır; kalan sözcükler miktar ve ad içindir. "Sekizde" sabah da akşam da olabilir, seçilmez.
private func takeTime(_ input: [String]) -> Timed {
    var rest = input, minutesAgo: Int?, time: String?, unsure = false, found = 0, i = 0
    while i < rest.count {
        // "1 saat 10 dakika önce"
        var at = i, minutes: Decimal = 0
        var part = rest[at] == "çeyrek" ? Number(value: decimal("0.25"), next: at + 1) : numberAt(rest, at)
        while let one = part {
            let unit = rest.at(one.next)
            if unit == "saat" { minutes += one.value * 60 } else if unit == "dakika" || unit == "dk" { minutes += one.value } else { break }
            at = one.next + 1
            part = numberAt(rest, at)
        }
        if at > i, rest.at(at) == "önce" || rest.at(at) == "evvel" {
            minutesAgo = (minutes + decimal("0.5")).int
            found += 1
            rest.removeSubrange(i...at)
            continue
        }
        // Çeviri, öğleden önce mi sonra mı olduğu söylenen saati "kesin" diye yazar.
        let sure = rest[i] == "kesin"
        let spoken = sure || rest[i] == "saat"
        let first = spoken ? i + 1 : i
        if let parts = clock.groups(rest.at(first)), spoken || parts[2] == ":" {
            found += 1
            let hour = Int(parts[1])!
            if sure || hour > 12 || parts[1].hasPrefix("0"), hour < 24, Int(parts[3])! < 60 { time = "\(parts[1]):\(parts[3])" } else { unsure = true }
            rest.removeSubrange(i...first)
            continue
        }
        let plain = rest.map { locative.replace($0, "") }
        if spoken, let hour = numberAt(plain, first) {
            // "saat on dört 3 ünite" sözünde 3 dakika değil dozdur; dakika ancak ekiyle veya iki basamakla kesindir.
            let minute = numberAt(plain, hour.next)
            let amount = minute.map { amountUnit.matches(rest.at($0.next)) } ?? false
            let exact = minute.flatMap { !amount && $0.value >= 10 && $0.value < 60 ? $0 : nil }
            found += 1
            if hour.value > 12, hour.value < 24, (hour.value * 2).isWhole, minute == nil || amount || exact != nil {
                let past = exact?.value.int ?? (hour.value.isWhole ? 0 : 30)
                time = "\(hour.value.int):\(past < 10 ? "0" : "")\(past)"
            } else { unsure = true }
            rest.removeSubrange(i..<(exact?.next ?? hour.next))
            continue
        }
        i += 1
    }
    let left = rest.enumerated().filter { at, word in
        let meal = mealTimes.contains(word) && mealOfDay.matches(rest.at(at + 1))
        if !vague.contains(word) || meal { return true }
        if !(word == "önce" && rest.at(at - 1) == "az") { unsure = true }
        return false
    }.map(\.element)
    return unsure || found > 1 ? Timed(rest: left, unsure: true) : Timed(rest: left, minutesAgo: minutesAgo, time: time)
}

private let insulinWord = Pattern("^(insülin|ünite|bolus|doz|novorapid|humalog|fiasp|apidra|lyumjev)")
private let glucoseWord = Pattern("^(şeker|şekerim|şekeri|şekerimi|şekerin|şekerimiz|glikoz.*|glukoz.*)$")
private let carbsWord = Pattern("^karb")
private let mealWord = Pattern("^(öğün|yeme[kğ]|kahvalt|atıştır)")
private let ateWord = Pattern("^(yedim|yedik|içtim|içti|içtik)$")
private let basalWord = Pattern("^(lantus|levemir|tresiba|toujeo|basaglar|abasaglar|bazal|basal)")
private let rapidWord = Pattern("^(novorapid|humalog|fiasp|apidra|lyumjev|bolus|hızlı$)")
/// Pompanın bazal hızı kalemle yapılan doz değildir.
private let basalRate = Pattern("^(hız|hızı|hızım|hızını|hızımı|oran.*|geçici)$")
private let medicineWord = Pattern("^(ila[cç]|hap|tablet|mg$)")
private let doWord = Pattern("^(ekle|kaydet|gir|yaz|yaptım|yaptı|vurdum|aldım|ölçtüm|ölçtü|ölçüm|yedim|içtim)")
private let corrected = Pattern("^(değil|veya|yada|ya|yok|pardon|eksi|çeyrek|bin|belki|galiba|yaklaşık|sanırım|herhalde|olabilir.*|sız(dı|mış).*|boşa|dök.*|mmol)$")
private let notDone = Pattern("((ma|me)(dı|di|du|dü)(m|k)?|(aca|ece)(ğım|ğim|ğız|ğiz)|(ı|i|u|ü)c[ae]m)$|^(yap|vur|al|ye|yi|iç|ver)(y?alım|y?elim|s[ıiuü]n|sa.*|se.*)$"
    + "|^(yapacak|vuracak|alacak|verecek)$|^(yapma|kaydetme|ekleme|girme|yazma|vazgeç|iptal|sil|lazım|gerek.*|unut.*)$")
/// Planlanan, atlanan, önerilen, vazgeçilen veya kalemde kalan doz da verilmiş doz değildir.
private let planned = Pattern("^((yap|vur|al|ver)(ıl|ul|ın|il)?(aca|ece)k|(yap|vur|al|ver|yiy|iç)(aca|ece)(kt[ıi]|ks[ıi]n)|(yap|vur|al|iç|ver)[ae]?m[ae](?!k|dan|den)|yeme(m$|m[ıi]ş|z)|(yap|vur|al|ye|iç|ver)m[ıiuü]yor|(yap|vur|al|ver)(ar|ur|ır|ir)([ıiuü][mz]|d[ıi].*|s[ıiuü]n.*|lar)?$|(yap|vur|al|iç|ver|yiy)[ae]bil|(yap|vur|al|ver)(ıl|ul|ın|il)s[ıiuü]n|(yap|vur|al|ver)[ıiuü]yordu|üzere|niyet|dedi(m|ler)?$|söyledi|plan|düşün[dmü]|ist(e|iyor)|hedefl|öner|atla|kaçır|unut|ertele|vazgeç|hazırla|eğer$|yarın|neredeyse|kalsın|kal(dı|mış|an)|san(dım|mış|ıyor))")
private let refill = Pattern("^(rezervuar|kartuş)")
private let changed = Pattern("^(değiş|doldur|tak)")
private let changeable = Pattern("^(set|sensör|kateter|pil)")
private let advice = Pattern("^(yapmalı|yapayım|yapsam|vurayım|vursam|vurmalı|alayım|almalı|yemeli|yiyeyim|yesem|hesapla)")
private let question = Pattern("^(kaç|ne|nedir|neydi|nasıl|m[ıiuü]|m[ıiuü]y.*|kaçtı|kaçta)$")
private let noteWord = Pattern("^not$")
private let helpWord = Pattern("^(yardım|komutlar)")
private let sayable = Pattern("^söyleye")
private let what = Pattern("^ne$")
private let doable = Pattern("^yap(aca|ı)")
private let long = Pattern("^uzun$")
private let short = Pattern("^kısa$")
private let acting = Pattern("^etkili$")
private let notEaten = Pattern("^ye(me|miye)")
private let pump = Pattern("^pompa")
private let symptomWord = Pattern("^(hipo|belirti)")
private let unitsWord = Pattern("^ünite")
private let dropping = Pattern("^düş")

private let addWords: [(Pattern, AddKind)] = [
    (symptomWord, .hypo), (Pattern("^keton"), .ketone), (Pattern("^ila[cç]"), .medicine), (Pattern("^(set|seti|setimi|sensör|kateter|rezervuar|pil)"), .change),
    (Pattern("^(egzersiz|spor|yürüyüş|koşu|antrenman)"), .exercise), (Pattern("^(uyku|uyudu)"), .sleep), (Pattern("^(kilo|kilom)$"), .weight),
    (Pattern("^tansiyon"), .pressure), (Pattern("^(hba|hemoglobin|a1c)"), .hba1c),
]
private let goWords: [(Pattern, VoiceCommand.Place)] = [
    (Pattern("^rapor"), .report), (Pattern("^(bakım|acil|kart)"), .care), (Pattern("^görev"), .tasks), (Pattern("^haber"), .news), (Pattern("^paylaş"), .sharing),
    (Pattern("^(ayar|erişilebilir)"), .settings), (Pattern("^canlı"), .live), (Pattern("^günlü[kğ]"), .diary),
    (Pattern("^(dün|dünü|dünkü|önceki)$"), .previous), (Pattern("^sonraki$"), .next), (Pattern("^bugün"), .today),
]
private let goHelpers = Pattern("^(aç|göster|git|geç|bak|ekran|sayfa|bölüm|gün|durum|okul|kart|dön|yarın)")

private extension EntryType {
    func allows(_ n: Decimal) -> Bool {
        switch self {
        case .insulin: n > 0 && n <= 100
        case .fingerstick: n.isWhole && n >= 20 && n <= 600
        case .meal: n >= 0 && n <= 500
        }
    }
}

public func understand(_ text: String, _ phrasebook: Phrasebook? = .current) -> VoiceCommand {
    var all = phrasebook?.words(text) ?? words(text)
    // "Yedi" hem 7 hem yemektir; yalnız "çocuk makarna yedi" gibi sonda ve sayısız sözde yemek sayılır.
    if all.count > 1, all.last == "yedi", !all.has(insulinWord), !all.has(glucoseWord), !all.has(carbsWord), wholeAt(all, all.count - 2) == nil {
        all[all.count - 1] = "yedim"
    }
    if all.isEmpty { return .unknown }
    if all[0] == "not" || all.has(noteWord) && all.has(doWord) { return .add(.note) }
    if all.has(helpWord) || all.has(sayable) && all.has(question) { return .help }
    if all.has(advice) || all.has(what) && all.has(doable) { return .ask(.now) }

    let isLongActing = all.has(basalWord) || all.has(long) && all.has(acting) && (all.has(insulinWord) || !all.has(medicineWord))
    let rapid = all.has(rapidWord) || all.has(short) && all.has(acting)
    let insulin = all.has(insulinWord) || isLongActing, carbs = all.has(carbsWord), ate = all.has(ateWord)
    let sugar = all.has(glucoseWord) && !ate || onlyReading(all), meal = carbs || ate || all.has(mealWord)
    if all.has(question) {
        if sugar { return .ask(.glucose) }
        if insulin { return .ask(.insulin) }
        if carbs { return .ask(.carbs) }
    }
    let timed = takeTime(all), rest = timed.rest, found = numbers(rest)
    if insulin || sugar || meal || !found.isEmpty || all.has(notEaten), all.has(notDone) || all.has(planned) { return .refused(.notDone) }
    if insulin, all.has(pump) || all.has(basalWord) && all.has(basalRate), !found.isEmpty { return .refused(.pump) }
    if all.has(refill) || all.has(changed) && all.has(changeable) { return .add(.change) }

    let symptom = all.has(symptomWord)
    func entry(_ type: EntryType, _ amount: Decimal?, _ notes: [Unsure], _ name: String? = nil) -> VoiceCommand {
        .entry(SpokenEntry(type: type, amount: amount, name: name, minutesAgo: timed.minutesAgo, time: timed.time, unsure: notes + (timed.unsure ? [.time] : []),
                           isLongActing: type == .insulin && (isLongActing || rapid) ? isLongActing : nil))
    }
    /// Doz ve şekerde tek bir sayı söylenmiş olmalı.
    func single(_ type: EntryType) -> VoiceCommand {
        let doubtful = rest.has(corrected)
        guard let first = found.first else { return entry(type, nil, doubtful ? [.amount] : []) }
        let sure = found.count == 1 && !doubtful && type.allows(first.value)
        return entry(type, sure ? first.value : nil, sure ? [] : [.amount])
    }
    if !found.isEmpty || all.has(doWord) && !symptom {
        // İki tür birden söylenirse hangisinin yapıldığı belli değildir.
        if insulin, carbs || ate || sugar && found.count > 1 || isLongActing && rapid { return .refused(.two) }
        if sugar, carbs || ate { return .refused(.two) }
        // "İnsülinden sonra şekerim 90" sözündeki sayı doz değildir.
        if insulin, !sugar || all.has(unitsWord) { return single(.insulin) }
        if sugar { return single(.fingerstick) }
        if meal {
            let (amount, notes, name) = mealParts(rest, phrasebook?.names)
            return entry(.meal, amount, notes, name)
        }
    }
    if symptom { return .add(.hypo) }
    if sugar { return .ask(all.has(dropping) ? .now : .glucose) }
    if let kind = addWords.first(where: { all.has($0.0) }) { return .add(kind.1) }
    // "Hava bugün çok güzel" bir gezinme komutu değildir: başka sözcük varsa anlaşılmadı denir.
    if all.allSatisfy({ word in goHelpers.matches(word) || goWords.contains { $0.0.matches(word) } }), let place = goWords.first(where: { all.has($0.0) }) {
        return .go(place.1)
    }
    return .unknown
}

/// "112 mg/dL": başka sözcük varsa miligram bir ilacın da olabilir.
private func onlyReading(_ list: [String]) -> Bool {
    list.contains("mg") && list.allSatisfy { $0 == "mg" || $0 == "yüz" || doWord.matches($0) || digits.matches($0) || ones.contains($0) || tens.contains($0) }
}

private let gram = Pattern("^(gram|gr|g)$")

/// Gram yiyeceğin ağırlığı da olabilir; yalnız "karbonhidrat" sözcüğüyle söylenen sayı karbonhidrattır.
private func mealParts(_ rest: [String], _ names: [String: String]?) -> (Decimal?, [Unsure], String?) {
    if rest.has(corrected) { return (nil, [.amount], nil) }
    let found = numbers(rest)
    let carbs: [Number] = found.compactMap { n in
        let unit = gram.matches(rest.at(n.next)) ? n.next + 1 : n.next
        if carbsWord.matches(rest.at(unit)) { return Number(value: n.value, next: unit + 1, from: n.from) }
        if carbsWord.matches(rest.at(n.from - 1)) { return Number(value: n.value, next: unit, from: n.from - 1) }
        return nil
    }
    let kept = rest.enumerated().filter { i, word in
        !carbs.contains { i >= $0.from && i < $0.next } && !carbsWord.matches(word) && !ateWord.matches(word) && !doWord.matches(word) && word != "bugün"
    }.map(\.element)
    let name = mealName(kept, names)
    if carbs.count == 1, EntryType.meal.allows(carbs[0].value) { return (carbs[0].value, [], name) }
    if !carbs.isEmpty { return (nil, [.amount], name) }
    return (nil, found.contains { gram.matches(rest.at($0.next)) } ? [.weight] : [], name)
}

private let breakfast = Pattern("^kahvalt")
private let lunch = Pattern("^öğle")
private let small = Pattern("^(ve|ile|için|olarak|kayıt|yeni|bir|~(and|with|of|an?|for|at|in|on|from|by|some))$")
private let one = Pattern("^(bir|~an?|~some)$")

private func mealName(_ kept: [String], _ names: [String: String]?) -> String? {
    var list = kept, meal = ""
    if let at = list.firstIndex(where: mealWord.matches) {
        let before = list.at(at - 1)
        if breakfast.matches(list[at]) { meal = "Kahvaltı" } else if lunch.matches(before) { meal = "Öğle yemeği" } else if before == "akşam" { meal = "Akşam yemeği" } else if before == "ara" { meal = "Ara öğün" }
        list.remove(at: at)
        if let before, mealTimes.contains(before) || before == "ara" { list.remove(at: at - 1) }
    }
    while small.matches(list.last) { list.removeLast() }
    while list.count > 1, small.matches(list[0]), !one.matches(list[0]) { list.removeFirst() }
    meal = names?[meal] ?? meal
    let food = list.map { names?[$0] ?? ($0.hasPrefix("~") ? String($0.dropFirst()) : $0) }.joined(separator: " ")
    let name = !meal.isEmpty && !food.isEmpty ? "\(meal): \(food)" : meal.isEmpty ? String(food.prefix(1)).uppercased(with: names == nil ? turkish : Locale(identifier: "en_US")) + food.dropFirst() : meal
    return name.isEmpty ? nil : String(name.prefix(100))
}
