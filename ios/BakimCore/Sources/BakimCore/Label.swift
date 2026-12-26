import Foundation

// Kurallar web/src/label.ts ile aynıdır; contract/label-cases.json üç uygulamada da denenir.

/// Etikette okunan bir sözcük. Uçlar sözcüğün orta çizgisidir (piksel), `h` yüksekliğidir; eğik çekilen etikette iki ucun y değeri farklıdır.
public struct LabelWord: Sendable {
    public let text: String
    public let x0, y0, x1, y1, h: Double

    public init(_ text: String, x0: Double, y0: Double, x1: Double, y1: Double, h: Double) {
        (self.text, self.x0, self.y0, self.x1, self.y1, self.h) = (text, x0, y0, x1, y1, h)
    }
}

/// Etiketteki değerin neye göre yazıldığı: 100 g (ml) veya bir porsiyon.
public enum LabelBasis: Hashable, Sendable { case per100, portion }

/// `sure` değilse sayının yanındaki "g" okunamadı; g harfi 9 sanılmış olabilir.
public struct LabelNumber: Equatable, Sendable {
    public let value: Double
    public let sure: Bool
}

/// `loose`: sayı okundu ama hangi sütuna ait olduğu anlaşılamadı; kişi seçer.
public struct LabelValues: Equatable, Sendable {
    public var per100, portion, loose: LabelNumber?

    public var any: LabelNumber? { per100 ?? portion ?? loose }

    public subscript(basis: LabelBasis?) -> LabelNumber? {
        switch basis {
        case .per100: per100
        case .portion: portion
        case nil: loose
        }
    }

    /// Virgülü ve birimi birlikte kaybolmuş sayı ("18,7 g" yerine "1879") düzeltilemez.
    fileprivate var usable: LabelValues {
        func kept(_ number: LabelNumber?) -> LabelNumber? { number.flatMap { $0.sure || $0.value <= 100 ? $0 : nil } }
        return LabelValues(per100: kept(per100), portion: kept(portion), loose: kept(loose))
    }
}

public struct LabelReading: Equatable, Sendable {
    /// Karbonhidrat satırı, okunduğu gibi.
    public let line: String
    /// Başlıktan karbonhidrat satırına kadar olan bölüm; kişi sayıyı bununla karşılaştırır.
    public let top, bottom: Double
    /// Okunan yazıların solu ve sağı; yanda okunamayan bir sütun kalabileceği için bütün satırlara bakılır.
    public let left, right: Double
    public let carbs: LabelValues
    /// Yalnız sağlama için.
    let sugar, fat, protein, energy: LabelValues
    public let portion: Double?
    public let measure: FoodUnit
    /// ABD biçimi: toplam karbonhidrat lifi de içerir.
    let withFibre: Bool
    /// Etikette hazırlanmış ürünün değeri de olabilir.
    let prepared: Bool
}

// MARK: Yazı

/// Konumlar yalnız ASCII yazıda karakter sırasıdır; etiket önce `fold` ile çevrilir.
private struct Pattern: @unchecked Sendable {
    struct Match {
        let groups: [String]
        let ranges: [NSRange]
        var text: String { groups[0] }
        var start: Int { ranges[0].location }
        var end: Int { NSMaxRange(ranges[0]) }
    }

    private let regex: NSRegularExpression

    init(_ pattern: String) { regex = try! NSRegularExpression(pattern: pattern) }

    func all(_ text: String) -> [Match] {
        let whole = text as NSString
        return regex.matches(in: text, range: NSRange(location: 0, length: whole.length)).map { match in
            let ranges = (0..<match.numberOfRanges).map(match.range(at:))
            return Match(groups: ranges.map { $0.location == NSNotFound ? "" : whole.substring(with: $0) }, ranges: ranges)
        }
    }

    func found(in text: String) -> Bool { regex.firstMatch(in: text, range: NSRange(location: 0, length: (text as NSString).length)) != nil }
}

private func part(_ text: String, _ from: Int, _ to: Int) -> String {
    (text as NSString).substring(with: NSRange(location: from, length: max(0, to - from)))
}

private let folds: [Character: Character] = [
    "İ": "i", "I": "i", "ı": "i", "ş": "s", "ç": "c", "ğ": "g", "ö": "o", "ü": "u", "â": "a", "î": "i", "û": "u", "–": "-", "’": "'", "‘": "'",
    // Bazı okuyucular Latin harfi yerine aynı görünen Kiril harfini verir.
    "а": "a", "о": "o", "с": "c", "е": "e", "р": "p", "х": "x", "к": "k", "т": "t", "н": "h", "в": "b", "г": "r", "у": "y",
]
private let lookAlikes = Pattern("[0-9oil]+[.,][0-9oil]+")

private func isDigit(_ character: Character) -> Bool { ("0"..."9").contains(character) }

/// Her karakter tam bir ASCII karaktere döner; böylece konumlar korunur.
private func fold(_ text: String) -> String {
    var plain = text.precomposedStringWithCanonicalMapping.map { char -> Character in
        let small = char.lowercased()
        let lower = folds[char] ?? (small.count == 1 ? small.first! : "?")
        let result = folds[lower] ?? lower
        return (" "..."~").contains(result) && result.isASCII ? result : "?"
    }
    for match in lookAlikes.all(String(plain)) where match.text.contains(where: isDigit) {
        for i in match.start..<match.end { plain[i] = ["o": "0", "i": "1", "l": "1"][plain[i]] ?? plain[i] }
    }
    return String(plain)
}

// MARK: Besin adları

private enum Kind { case carbs, sugar, fat, protein, energy, fibre, other }
private struct Mention { let kind: Kind, start: Int, end: Int }

private func distance(_ a: some StringProtocol, _ b: String) -> Int {
    let target = Array(b)
    var row = Array(0...target.count)
    for (i, char) in a.enumerated() {
        var next = [i + 1]
        for (j, other) in target.enumerated() { next.append(min(row[j + 1] + 1, next[j] + 1, row[j] + (char == other ? 0 : 1))) }
        row = next
    }
    return row[target.count]
}

/// Sözcük, birkaç harfi yanlış okunsa da `target` ile başlıyor mu?
private func near(_ word: String, _ target: String, _ errors: Int) -> Bool {
    (-1...1).contains { distance(word.prefix(target.count + $0), target) <= errors }
}

private func kind(of word: String) -> Kind? {
    if near(word, "karbonhidrat", 2) || near(word, "carbohydrate", 2) || ["carb", "carbs"].contains(word) { return .carbs }
    if near(word, "sekerler", 1) || ["seker", "sugar", "sugars"].contains(word) { return .sugar }
    if near(word, "protein", 1) { return .protein }
    if ["yag", "yaglar", "fat", "fats"].contains(word) { return .fat }
    if ["enerji", "energy", "calories", "kcal", "kj"].contains(word) { return .energy }
    if ["lif", "lifi", "posa", "fibre", "fiber"].contains(word) { return .fibre }
    let others = ["doymus", "saturate", "saturates", "saturated", "trans", "tuz", "salt", "sodyum", "sodium", "polioller", "polyols", "nisasta", "starch"]
    return others.contains(word) ? .other : nil
}

private let wordPattern = Pattern("[a-z0-9]+")
private let twoLetters = Pattern("[a-z].*[a-z]")
private let energyUnit = Pattern("kcal|kj|calories")

private func mentions(in text: String) -> [Mention] {
    let found = wordPattern.all(text).compactMap { match -> Mention? in
        guard twoLetters.found(in: match.text) else { return nil }
        let word = match.text.replacingOccurrences(of: "0", with: "o").replacingOccurrences(of: "1", with: "i")
        return kind(of: word).map { Mention(kind: $0, start: match.start, end: match.end) }
    }
    // "Enerji ve besin öğeleri" bir değer satırı değil, tablonun başlığıdır.
    let energy = energyUnit.found(in: text)
    return found.enumerated().filter { i, mention in
        // "Doymuş yağ" yağın kendisi değildir.
        let saturated = mention.kind == .fat && i > 0 && found[i - 1].kind == .other && mention.start - found[i - 1].end <= 2
        return (mention.kind != .energy || energy) && !saturated
    }.map(\.element)
}

// MARK: Satırlar

private struct Line {
    let text, raw: String
    let x: [Double]
    let y, h, top, bottom: Double
    let mentions: [Mention]
    let free: String

    func find(_ pattern: Pattern) -> [Found] {
        pattern.all(free).map { Found(x: (x[$0.start] + x[$0.end - 1]) / 2, index: $0.start, match: $0) }
    }

    /// 100'den farklı miktarlar; porsiyonun ağırlığı olabilir.
    var amounts: [Found] { (find(amount) + find(bracketed)).filter { $0.number != 100 } }
}

private struct Found {
    let x: Double
    let index: Int
    let match: Pattern.Match
    var number: Double { decimal(match.groups[1]) }
}

private struct Column { let basis: LabelBasis, x: Double }
private struct Placed { let number: LabelNumber, x: Double }

private func decimal(_ text: String) -> Double { Double(text.replacingOccurrences(of: ",", with: ".")) ?? .nan }
private func middle(_ list: [Double]) -> Double { list.sorted()[list.count / 2] }

private let weightRow = Pattern("(^|[^a-z])(net|agirlik|agirligi|weight)([^a-z]|$)")
private let hundred = Pattern("(?<![\\d.,])100 ?(gram[a-z]*|gr|m[li1]|[a-z9])(?:da|de)?(?![a-z0-9])")
private let portionWord = Pattern("(?<![a-z])(porsiyon|portion|serving|servis|adet|dilim|biskuvi|gofret|bardak|paket|kase|kutu|sise|bar(?![a-z]))")
private let amount = Pattern("(?<![\\d.,/])(\\d{1,3}(?:[.,]\\d)?) ?(gram|gr|g|m[li1])(?![a-z])")
/// Parantez içindeki "(55 g)" bazen "(559)" okunur.
private let bracketed = Pattern("(?<=\\( ?)(\\d{1,3}(?:[.,]\\d)?) ?(9)(?= ?[^a-z0-9 ]|$)")

private func lines(_ words: [LabelWord]) -> [Line] {
    let slopes = words.filter { $0.x1 - $0.x0 > 2 * $0.h }.map { ($0.y1 - $0.y0) / ($0.x1 - $0.x0) }
    let slope = slopes.isEmpty ? 0 : middle(slopes)
    func level(_ w: LabelWord) -> Double { (w.y0 + w.y1) / 2 - slope * (w.x0 + w.x1) / 2 }
    var groups: [[LabelWord]] = []
    let shown = words.compactMap { w -> LabelWord? in
        let text = w.text.trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? nil : LabelWord(text, x0: w.x0, y0: w.y0, x1: w.x1, y1: w.y1, h: w.h)
    }
    for word in shown.sorted(by: { level($0) < level($1) }) {
        if let last = groups.last, level(word) - last.map(level).reduce(0, +) / Double(last.count) <= 0.5 * min(word.h, middle(last.map(\.h))) {
            groups[groups.count - 1].append(word)
        } else {
            groups.append([word])
        }
    }
    return groups.map { group in
        // Aynı yazı bir kez satır, bir kez sözcük olarak verilmiş olabilir.
        func repeated(_ i: Int, _ w: LabelWord) -> Bool {
            group.enumerated().contains { j, o in
                guard i != j, o.text.contains(w.text), o.text.count > w.text.count || j < i else { return false }
                return o.x0 <= w.x0 + w.h / 2 && o.x1 >= w.x1 - w.h / 2
            }
        }
        let kept: [LabelWord] = group.enumerated().filter { !repeated($0.offset, $0.element) }.map(\.element).sorted { $0.x0 < $1.x0 }
        var x: [Double] = [], text = ""
        for w in kept {
            if !text.isEmpty {
                text += " "
                x.append(w.x0)
            }
            let chars = fold(w.text), count = chars.count
            let step = (w.x1 - w.x0) / Double(count)
            for i in 0..<count { x.append(w.x0 + (Double(i) + 0.5) * step) }
            text += chars
        }
        let named = mentions(in: text)
        let tops: [Double] = kept.map { min($0.y0, $0.y1) - $0.h / 2 }
        let bottoms: [Double] = kept.map { max($0.y0, $0.y1) + $0.h / 2 }
        return Line(
            text: text, raw: kept.map(\.text).joined(separator: " "), x: x, y: middle(kept.map(level)), h: middle(kept.map(\.h)),
            top: tops.min()!, bottom: bottoms.max()!, mentions: named,
            // Net ağırlık porsiyon değildir. Besin adından sonrası da başlık değildir.
            free: weightRow.found(in: text) ? "" : part(text, 0, named.first?.start ?? text.count))
    }
}

// MARK: Sayılar

private let numberPattern = Pattern("(% ?)?(?<![a-z\\d.,])(\\d{1,4}(?: ?[.,] ?\\d{1,2})?)(?!\\d|[.,]\\d) ?(%(?! ?\\d)|(?<= )9(?!\\d|[.,]| ?[g%])|9?[a-z]+)?")
private let gramWord = Pattern("(^|[^a-z])(gram|gr|g)([^a-z]|$)")
private let twoDecimals = Pattern("\\.\\d\\d$")
private let gramUnits = ["g", "gr", "gram", "grams", "q"]
private let otherUnits = ["mg", "mcg", "kj", "kcal", "ml"]

/// Bir besinin satırındaki sayılar, soldan sağa.
private func numbers(_ line: Line, _ kind: Kind) -> [Placed] {
    let all = line.mentions
    guard let first = all.firstIndex(where: { $0.kind == kind }) else { return [] }
    let energy = kind == .energy
    let stop = all[(first + 1)...].first { $0.kind != kind }?.start ?? line.text.count
    // "440 kcal" ayrı satırda, adı yazılmadan durabilir.
    let from = energy ? (first > 0 ? all[first - 1].end : 0) : all[first].end
    let before = String(part(line.text, energy ? all[first].start : all[first].end, stop).prefix { !isDigit($0) })
    let given = energy ? (before.contains("kcal") || before.contains("calories")) && !before.contains("kj") : gramWord.found(in: before)

    struct Raw { let digits: String, known: Bool, x: Double }
    let raws = numberPattern.all(part(line.text, from, stop)).compactMap { match -> Raw? in
        // "58 g" bazen "58 9" veya "58 9g" okunur.
        let suffix = match.groups[3]
        let unit = suffix.hasPrefix("9") && suffix.count > 1 ? String(suffix.dropFirst()) : suffix
        if !match.groups[1].isEmpty || unit == "%" { return nil }
        let known = energy ? unit == "kcal" : gramUnits.contains(unit)
        if !known && (otherUnits.contains(unit) || energy && !given) { return nil }
        // "7A8g" bir sayının parçasıdır, 7 değildir.
        if !known && unit.contains(where: \.isLetter) && !match.text.contains(" " + suffix) { return nil }
        let range = match.ranges[2]
        return Raw(digits: match.groups[2].replacingOccurrences(of: " ", with: "").replacingOccurrences(of: ",", with: "."), known: known,
                   x: (line.x[from + range.location] + line.x[from + NSMaxRange(range) - 1]) / 2)
    }
    let units = raws.contains(where: \.known)
    return raws.filter { (!units || $0.known || $0.digits.hasSuffix("9")) && !(raws.count > 1 && $0.digits == "100") }.map { raw in
        let sure = raw.known || given
        // "62,5 g" çoğu kez "62,59" okunur.
        let nine = !sure && raw.digits.hasSuffix("9") && (decimal(raw.digits) > 100 || twoDecimals.found(in: raw.digits))
        return Placed(number: LabelNumber(value: decimal(nine ? String(raw.digits.dropLast()) : raw.digits), sure: sure), x: raw.x)
    }
}

/// Sayıları sütunlarına dağıtır. Emin olunmayan sayı bir sütuna yazılmaz.
private func assign(_ list: [Placed], _ columns: [Column]) -> LabelValues {
    guard let only = list.first else { return LabelValues() }
    let loose = list.count == 1 ? LabelValues(loose: only.number).usable : LabelValues()
    guard let first = columns.first else { return loose }
    var pairs: [(basis: LabelBasis, number: LabelNumber)] = []
    if list.count == 1 && columns.allSatisfy({ $0.basis == first.basis }) {
        pairs = [(first.basis, only.number)]
    } else if list.count == columns.count {
        pairs = zip(columns, list).map { ($0.basis, $1.number) }
    } else if list.count == 1 || columns.count == 1 {
        var by: [(number: LabelNumber, basis: LabelBasis, away: Double)] = []
        for n in list { for column in columns { by.append((n.number, column.basis, abs(n.x - column.x))) } }
        by.sort { $0.away < $1.away }
        guard by[0].away < 0.5 * by[1].away else { return loose }
        pairs = [(by[0].basis, by[0].number)]
    } else {
        for column in columns {
            // Fazla sayı, "%7" gibi başka bir sütunun yanlış okunmuş değeridir.
            let by = list.sorted { abs($0.x - column.x) < abs($1.x - column.x) }
            if abs(by[0].x - column.x) < 0.5 * abs(by[1].x - column.x) { pairs.append((column.basis, by[0].number)) }
        }
    }
    func value(_ basis: LabelBasis) -> LabelNumber? {
        let own = pairs.filter { $0.basis == basis }.map(\.number)
        return own.allSatisfy { $0.value == own[0].value } ? own.first : nil
    }
    return LabelValues(per100: value(.per100), portion: value(.portion)).usable
}

/// Yan yana duran eşleşmeler tek başlıktır.
private func merge(_ found: [Found], _ gap: Double) -> [Double] {
    var groups: [[Double]] = []
    for x in found.map(\.x).sorted() {
        if let last = groups.last?.last, x - last < gap { groups[groups.count - 1].append(x) } else { groups.append([x]) }
    }
    return groups.map { ($0.first! + $0.last!) / 2 }
}

private func portionWeight(_ rows: [Line], _ at: Int, _ header: Line?) -> Found? {
    var named: [(row: Int, words: [Found])] = rows.indices.map { ($0, rows[$0].find(portionWord)) }.filter { !$0.1.isEmpty }
    named.sort { abs($0.row - at) < abs($1.row - at) }
    for (i, words) in named {
        let own = rows[i].amounts
        if !own.isEmpty { return own.first { $0.index > words[0].index } ?? own.last }
    }
    for (i, words) in named {
        let around: [Line] = [i - 1, i + 1].filter { rows.indices.contains($0) }.map { rows[$0] }
        let beside: [Found] = around.filter { abs($0.y - rows[i].y) <= 2 * $0.h }.flatMap(\.amounts)
        if let nearest = beside.min(by: { abs($0.x - words[0].x) < abs($1.x - words[0].x) }) { return nearest }
    }
    return header?.amounts.first
}

private let preparedWord = Pattern("hazirlan|prepared|pisirilmis|cooked")

/// Okunan sözcüklerden besin etiketinin karbonhidrat satırını bulur. Hiç yoksa nil.
public func readLabel(_ words: [LabelWord]) -> LabelReading? {
    let rows = lines(words)
    let candidates = rows.indices.filter { rows[$0].mentions.contains { $0.kind == .carbs } }.map { (at: $0, list: numbers(rows[$0], .carbs)) }
    guard let best = candidates.first(where: { $0.list.contains(where: \.number.sure) }) ?? candidates.first(where: { !$0.list.isEmpty }) ?? candidates.first else { return nil }
    let at = best.at, line = rows[at]

    let heads = rows.enumerated().map { (at: $0, found: $1.find(hundred)) }.filter { !$0.found.isEmpty }
    let head = heads.last { $0.at <= at } ?? heads.first
    let headRow = head.map { rows[$0.at] }
    var columns: [Column] = []
    if let head, let headRow { columns = merge(head.found, 4 * headRow.h).map { Column(basis: .per100, x: $0) } }
    var beside: [Line] = []
    if let headRow {
        beside = rows.filter { abs($0.y - headRow.y) <= $0.h }
    } else if let named = rows[...at].last(where: { !$0.find(portionWord).isEmpty }) {
        beside = [named]
    }
    let portions: [Found] = beside.flatMap { $0.find(portionWord) + $0.amounts }
    if !portions.isEmpty { columns.append(Column(basis: .portion, x: merge(portions, 4 * line.h)[0])) }
    columns.sort { $0.x < $1.x }

    let weight = portionWeight(rows, at, headRow)
    func values(_ kind: Kind) -> LabelValues { rows.lazy.map { assign(numbers($0, kind), columns) }.first { $0.any != nil } ?? LabelValues() }
    var shown = [line]
    if let head, head.at <= at { shown.append(rows[head.at]) }
    let unit = head?.found[0].match.groups[1] ?? weight?.match.groups[2] ?? ""
    return LabelReading(
        line: line.raw, top: shown.map(\.top).min()! - line.h, bottom: shown.map(\.bottom).max()! + line.h,
        left: rows.map { $0.x[0] }.min()! - 2 * line.h, right: rows.map { $0.x.last! }.max()! + 2 * line.h, carbs: assign(best.list, columns),
        sugar: values(.sugar), fat: values(.fat), protein: values(.protein), energy: values(.energy),
        portion: weight?.number, measure: unit.hasPrefix("m") ? .ml : .g,
        withFibre: line.text.contains("total carb"), prepared: rows.contains { preparedWord.found(in: $0.text) })
}

// MARK: Onay

/// Kişinin onayladığı etiket. `basis` nil: neye göre yazıldığı seçilmedi.
public struct LabelDraft: Equatable, Sendable {
    public var name = ""
    public var carbs = ""
    public var basis: LabelBasis?
    public var portion = ""
    public var measure = FoodUnit.g

    public init() {}

    /// Yeni okunan etiketin sayıları; yazılmış ad kalır.
    mutating func fill(_ reading: LabelReading) {
        basis = reading.carbs.per100 != nil ? .per100 : reading.carbs.portion != nil ? .portion : nil
        carbs = reading.carbs[basis].map { formatNumber($0.value) } ?? ""
        portion = reading.portion.map { formatNumber($0) } ?? ""
        measure = reading.measure
    }

    /// Sütun değişince o sütunda okunan sayı gelir; okunmadıysa yazılan kalır.
    public mutating func change(to next: LabelBasis, _ reading: LabelReading?) {
        basis = next
        if let read = reading?.carbs[next] { carbs = formatNumber(read.value) }
    }

    /// 100 g'daki karbonhidrat; eksik veya olanaksızsa nil. Yoğun şurupta 100 ml, 100 g'dan ağırdır.
    public var per100: Double? {
        guard let carbs = parseNumber(carbs), let basis else { return nil }
        let size = parseNumber(portion)
        if !blank(portion) && (size ?? 0) <= 0 { return nil }
        let result: Double
        switch basis {
        case .per100: result = carbs
        case .portion:
            guard let size else { return nil }
            result = carbs / size * 100
        }
        return result <= (measure == .ml ? 150 : 100) ? result : nil
    }

    /// Yazılan sayı etiketin geri kalanıyla tutuyor mu? Uyarı kaydı engellemez; sessizlik de sayının doğru olduğunu göstermez.
    public func doubts(_ reading: LabelReading?) -> [LabelDoubt] {
        guard let carbs = parseNumber(carbs), let reading else { return [] }
        var result: [LabelDoubt] = []
        if let read = reading.carbs[basis] ?? reading.carbs.loose, !read.sure, read.value == carbs { result.append(.unit) }
        if let basis {
            if let sugar = reading.sugar[basis]?.value, sugar > carbs + 0.5 { result.append(.sugar) }
            if let fat = reading.fat[basis]?.value, let protein = reading.protein[basis]?.value, let energy = reading.energy[basis]?.value,
               abs(4 * carbs + 4 * protein + 9 * fat - energy) > max(15, 0.2 * energy) { result.append(.energy) }
            let hundred = basis == .per100
            if let other = reading.carbs[hundred ? .portion : .per100]?.value, let size = parseNumber(portion), size > 0 {
                let expected = hundred ? carbs * size / 100 : carbs / size * 100
                if abs(expected - other) > max(hundred ? 1 : 100 / size, 0.1 * other) { result.append(.columns) }
            }
        }
        if reading.withFibre { result.append(.fibre) }
        if reading.prepared { result.append(.prepared) }
        return result
    }

    /// Onaylanan besin. Eksik veya olanaksızsa nedenini bildirir.
    func food() throws -> OwnFood {
        if blank(name) { throw InvalidEntry(message: tr("Besinin adını yazın.")) }
        guard let basis else { throw InvalidEntry(message: tr("Sayının 100 {0} için mi, bir porsiyon için mi yazıldığını seçin.", measure.rawValue)) }
        guard let carbs = per100 else {
            throw InvalidEntry(message: basis == .portion && parseNumber(portion) == nil ? tr("Bir porsiyonun kaç {0} olduğunu yazın.", measure.rawValue)
                : tr("Bu değerler olanaksız: karbonhidrat, besinin kendisinden ağır olamaz. Etikete bakıp düzeltin."))
        }
        return OwnFood(name: name.trimmingCharacters(in: .whitespacesAndNewlines), carbsPer100g: (carbs * 100).rounded() / 100, portion: parseNumber(portion), measure: measure)
    }

    private func blank(_ text: String) -> Bool { text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
}

public enum LabelDoubt: String, Sendable {
    case unit, sugar, energy, columns, fibre, prepared

    public var text: String {
        switch self {
        case .unit: tr("Sayının yanındaki \"g\" okunamadı. Sondaki 9, g harfi olabilir.")
        case .sugar: tr("Etiketteki şeker bu sayıdan fazla; karbonhidrat şekerden az olamaz.")
        case .energy: tr("Bu sayı etiketteki enerji, yağ ve proteinle tutmuyor. Virgül okunmamış olabilir.")
        case .columns: tr("100 g ve porsiyon değerleri birbirini tutmuyor.")
        case .fibre: tr("ABD biçimi etiket: toplam karbonhidrat lifi de içerir. Türkiye ve Avrupa etiketlerinde lif ayrıdır.")
        case .prepared: tr("Etikette hazırlanmış ürünün değeri de olabilir. Yediğiniz hâlin sütununu seçin.")
        }
    }
}

/// Etiketi okunan besin; kişi onaylayana kadar tahmine girmez.
public struct LabelEntry: Equatable, Sendable {
    let id = UUID().uuidString.lowercased()
    public var draft = LabelDraft()
    public internal(set) var reading: LabelReading?
    /// Etiketin okunan bölümü, JPEG; yalnız bellektedir.
    public internal(set) var strip: Data?
    public var keep = true
}

/// Etiketin fotoğrafında okunan sözcükler; `strip` okunan bölümü keser.
public struct LabelPhoto: Sendable {
    public let words: [LabelWord]
    public let strip: @Sendable (LabelReading?) -> Data?

    public init(words: [LabelWord], strip: @escaping @Sendable (LabelReading?) -> Data?) { (self.words, self.strip) = (words, strip) }
}

/// Masadaki pakete yukarıdan bakan telefon fotoğrafın yönünü bilemez; yazının yönü çeyrek dönüş olarak bulunur (saat yönünde).
public func quarterTurns(_ words: [LabelWord]) -> Int {
    let x = words.map { $0.x1 - $0.x0 }.reduce(0, +), y = words.map { $0.y1 - $0.y0 }.reduce(0, +)
    if abs(x) >= abs(y) { return x < 0 ? 2 : 0 }
    return y > 0 ? 1 : 3
}
