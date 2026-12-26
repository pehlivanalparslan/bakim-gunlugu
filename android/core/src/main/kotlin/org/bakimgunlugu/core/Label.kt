package org.bakimgunlugu.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Kurallar web/src/label.ts ile aynıdır; contract/label-cases.json üç uygulamada da denenir.

/** Etikette okunan bir sözcük. Uçlar sözcüğün orta çizgisidir (piksel), [h] yüksekliğidir; eğik çekilen etikette iki ucun y değeri farklıdır. */
data class LabelWord(val text: String, val x0: Double, val y0: Double, val x1: Double, val y1: Double, val h: Double)

/** Etiketteki değerin neye göre yazıldığı: 100 g (ml) veya bir porsiyon. */
enum class Basis { PER100, PORTION }

/** [sure] değilse sayının yanındaki "g" okunamadı; g harfi 9 sanılmış olabilir. */
data class LabelNumber(val value: Double, val sure: Boolean)

/** [loose]: sayı okundu ama hangi sütuna ait olduğu anlaşılamadı; kişi seçer. */
data class LabelValues(val per100: LabelNumber? = null, val portion: LabelNumber? = null, val loose: LabelNumber? = null) {
    val any get() = per100 ?: portion ?: loose
    operator fun get(basis: Basis?) = when (basis) { Basis.PER100 -> per100; Basis.PORTION -> portion; null -> loose }

    /** Virgülü ve birimi birlikte kaybolmuş sayı ("18,7 g" yerine "1879") düzeltilemez. */
    internal fun usable(): LabelValues {
        fun LabelNumber?.kept() = this?.takeIf { it.sure || it.value <= 100 }
        return LabelValues(per100.kept(), portion.kept(), loose.kept())
    }
}

/**
 * @property line karbonhidrat satırı, okunduğu gibi
 * @property top başlıktan karbonhidrat satırına kadar olan bölüm, [bottom] ile birlikte; kişi sayıyı bununla karşılaştırır
 * @property left okunan yazıların solu, [right] ile birlikte; yanda okunamayan bir sütun kalabileceği için bütün satırlara bakılır
 * @property others yalnız sağlama için
 * @property withFibre ABD biçimi: toplam karbonhidrat lifi de içerir
 * @property prepared etikette hazırlanmış ürünün değeri de olabilir
 */
data class LabelReading(
    val line: String, val top: Double, val bottom: Double, val left: Double, val right: Double, val carbs: LabelValues, val others: Others,
    val portion: Double?, val measure: FoodUnit, val withFibre: Boolean, val prepared: Boolean,
) {
    data class Others(val sugar: LabelValues, val fat: LabelValues, val protein: LabelValues, val energy: LabelValues)
}

private enum class Kind { CARBS, SUGAR, FAT, PROTEIN, ENERGY, FIBRE, OTHER }
private class Mention(val kind: Kind, val start: Int, val end: Int)
private class LabelRow(val text: String, val raw: String, val x: List<Double>, val y: Double, val h: Double, val top: Double, val bottom: Double, val mentions: List<Mention>, val free: String)
private class Column(val basis: Basis, val x: Double)
private class Found(val x: Double, val index: Int, val match: MatchResult)
private class Placed(val number: LabelNumber, val x: Double)

private val folds = mapOf(
    'İ' to 'i', 'I' to 'i', 'ı' to 'i', 'ş' to 's', 'ç' to 'c', 'ğ' to 'g', 'ö' to 'o', 'ü' to 'u', 'â' to 'a', 'î' to 'i', 'û' to 'u', '–' to '-', '’' to '\'', '‘' to '\'',
    // Bazı okuyucular Latin harfi yerine aynı görünen Kiril harfini verir.
    'а' to 'a', 'о' to 'o', 'с' to 'c', 'е' to 'e', 'р' to 'p', 'х' to 'x', 'к' to 'k', 'т' to 't', 'н' to 'h', 'в' to 'b', 'г' to 'r', 'у' to 'y',
)
private val lookAlikes = Regex("[0-9oil]+[.,][0-9oil]+")
private val digit = Regex("[0-9]")

/** Her karakter tam bir ASCII karaktere döner; böylece konumlar korunur. */
private fun fold(text: String): String {
    val plain = String(Normalizer.normalize(text, Normalizer.Form.NFC).map { char ->
        val lower = folds[char] ?: char.lowercase(Locale.ROOT).singleOrNull() ?: '?'
        (folds[lower] ?: lower).takeIf { it in ' '..'~' } ?: '?'
    }.toCharArray())
    return lookAlikes.replace(plain) { m -> if (digit.containsMatchIn(m.value)) m.value.replace('o', '0').replace('i', '1').replace('l', '1') else m.value }
}

private fun distance(a: String, b: String): Int {
    var row = IntArray(b.length + 1) { it }
    a.forEachIndexed { i, char ->
        val next = IntArray(b.length + 1)
        next[0] = i + 1
        for (j in 1..b.length) next[j] = min(min(row[j] + 1, next[j - 1] + 1), row[j - 1] + if (char == b[j - 1]) 0 else 1)
        row = next
    }
    return row[b.length]
}

/** Sözcük, birkaç harfi yanlış okunsa da [target] ile başlıyor mu? */
private fun near(word: String, target: String, errors: Int) = (-1..1).any { distance(word.take(target.length + it), target) <= errors }

private fun kindOf(word: String): Kind? = when {
    near(word, "karbonhidrat", 2) || near(word, "carbohydrate", 2) || word in setOf("carb", "carbs") -> Kind.CARBS
    near(word, "sekerler", 1) || word in setOf("seker", "sugar", "sugars") -> Kind.SUGAR
    near(word, "protein", 1) -> Kind.PROTEIN
    word in setOf("yag", "yaglar", "fat", "fats") -> Kind.FAT
    word in setOf("enerji", "energy", "calories", "kcal", "kj") -> Kind.ENERGY
    word in setOf("lif", "lifi", "posa", "fibre", "fiber") -> Kind.FIBRE
    word in setOf("doymus", "saturate", "saturates", "saturated", "trans", "tuz", "salt", "sodyum", "sodium", "polioller", "polyols", "nisasta", "starch") -> Kind.OTHER
    else -> null
}

private val wordPattern = Regex("[a-z0-9]+")
private val twoLetters = Regex("[a-z].*[a-z]")
private val energyUnit = Regex("kcal|kj|calories")

private fun mentionsIn(text: String): List<Mention> {
    val found = wordPattern.findAll(text).filter { twoLetters.containsMatchIn(it.value) }.mapNotNull { m ->
        kindOf(m.value.replace('0', 'o').replace('1', 'i'))?.let { Mention(it, m.range.first, m.range.last + 1) }
    }.toList()
    // "Enerji ve besin öğeleri" bir değer satırı değil, tablonun başlığıdır.
    val energy = energyUnit.containsMatchIn(text)
    return found.filterIndexed { i, m ->
        // "Doymuş yağ" yağın kendisi değildir.
        val before = found.getOrNull(i - 1)
        (m.kind != Kind.ENERGY || energy) && !(m.kind == Kind.FAT && before?.kind == Kind.OTHER && m.start - before.end <= 2)
    }
}

private fun middle(list: List<Double>) = list.sorted()[list.size / 2]
private val weightRow = Regex("(^|[^a-z])(net|agirlik|agirligi|weight)([^a-z]|$)")

private fun toRows(words: List<LabelWord>): List<LabelRow> {
    val slopes = words.filter { it.x1 - it.x0 > 2 * it.h }.map { (it.y1 - it.y0) / (it.x1 - it.x0) }
    val slope = if (slopes.isEmpty()) 0.0 else middle(slopes)
    fun level(w: LabelWord) = (w.y0 + w.y1) / 2 - slope * (w.x0 + w.x1) / 2
    val groups = mutableListOf<MutableList<LabelWord>>()
    for (word in words.filter { it.text.isNotBlank() }.map { it.copy(text = it.text.trim()) }.sortedBy(::level)) {
        val last = groups.lastOrNull()
        if (last != null && level(word) - last.map(::level).average() <= 0.5 * min(word.h, middle(last.map { it.h }))) last += word
        else groups += mutableListOf(word)
    }
    return groups.map { group ->
        // Aynı yazı bir kez satır, bir kez sözcük olarak verilmiş olabilir.
        val kept = group.filterIndexed { i, w ->
            group.withIndex().none { (j, o) ->
                i != j && w.text in o.text && (o.text.length > w.text.length || j < i) && o.x0 <= w.x0 + w.h / 2 && o.x1 >= w.x1 - w.h / 2
            }
        }.sortedBy { it.x0 }
        val x = mutableListOf<Double>()
        val text = buildString {
            for (w in kept) {
                if (isNotEmpty()) { append(' '); x += w.x0 }
                val chars = fold(w.text)
                for (i in chars.indices) x += w.x0 + (i + 0.5) * (w.x1 - w.x0) / chars.length
                append(chars)
            }
        }
        val mentions = mentionsIn(text)
        LabelRow(
            text, kept.joinToString(" ") { it.text }, x, middle(kept.map(::level)), middle(kept.map { it.h }),
            kept.minOf { min(it.y0, it.y1) - it.h / 2 }, kept.maxOf { max(it.y0, it.y1) + it.h / 2 }, mentions,
            // Net ağırlık porsiyon değildir. Besin adından sonrası da başlık değildir.
            if (weightRow.containsMatchIn(text)) "" else text.take(mentions.firstOrNull()?.start ?: text.length),
        )
    }
}

private fun LabelRow.find(pattern: Regex) = pattern.findAll(free).map { Found((x[it.range.first] + x[it.range.last]) / 2, it.range.first, it) }.toList()
private val hundred = Regex("(?<![\\d.,])100 ?(gram[a-z]*|gr|m[li1]|[a-z9])(?:da|de)?(?![a-z0-9])")
private val portionWord = Regex("(?<![a-z])(porsiyon|portion|serving|servis|adet|dilim|biskuvi|gofret|bardak|paket|kase|kutu|sise|bar(?![a-z]))")
private val amount = Regex("(?<![\\d.,/])(\\d{1,3}(?:[.,]\\d)?) ?(gram|gr|g|m[li1])(?![a-z])")
/** Parantez içindeki "(55 g)" bazen "(559)" okunur. */
private val bracketed = Regex("(?<=\\( ?)(\\d{1,3}(?:[.,]\\d)?) ?(9)(?= ?[^a-z0-9 ]|$)")
private val Found.number get() = match.groupValues[1].replace(',', '.').toDouble()
private val LabelRow.amounts get() = (find(amount) + find(bracketed)).filter { it.number != 100.0 }

private val numberPattern = Regex("(% ?)?(?<![a-z\\d.,])(\\d{1,4}(?: ?[.,] ?\\d{1,2})?)(?!\\d|[.,]\\d) ?(%(?! ?\\d)|(?<= )9(?!\\d|[.,]| ?[g%])|9?[a-z]+)?")
private val gramWord = Regex("(^|[^a-z])(gram|gr|g)([^a-z]|$)")
private val leadingNine = Regex("^9(?=[a-z])")
private val twoDecimals = Regex("\\.\\d\\d$")
private val gramUnits = setOf("g", "gr", "gram", "grams", "q")
private val otherUnits = setOf("mg", "mcg", "kj", "kcal", "ml")

/** Bir besinin satırındaki sayılar, soldan sağa. */
private fun LabelRow.numbers(kind: Kind): List<Placed> {
    val first = mentions.indexOfFirst { it.kind == kind }
    if (first < 0) return emptyList()
    val energy = kind == Kind.ENERGY
    val stop = mentions.drop(first + 1).firstOrNull { it.kind != kind }?.start ?: text.length
    // "440 kcal" ayrı satırda, adı yazılmadan durabilir.
    val from = if (energy) mentions.getOrNull(first - 1)?.end ?: 0 else mentions[first].end
    val before = text.substring(if (energy) mentions[first].start else mentions[first].end, stop).split(digit)[0]
    val given = if (energy) ("kcal" in before || "calories" in before) && "kj" !in before else gramWord.containsMatchIn(before)
    class Raw(val digits: String, val known: Boolean, val x: Double)
    val all = numberPattern.findAll(text.substring(from, stop)).mapNotNull { m ->
        // "58 g" bazen "58 9" veya "58 9g" okunur.
        val suffix = m.groupValues[3]
        val unit = leadingNine.replace(suffix, "")
        if (m.groupValues[1].isNotEmpty() || unit == "%") return@mapNotNull null
        val known = if (energy) unit == "kcal" else unit in gramUnits
        if (!known && (unit in otherUnits || energy && !given)) return@mapNotNull null
        // "7A8g" bir sayının parçasıdır, 7 değildir.
        if (!known && unit.any { it in 'a'..'z' } && " $suffix" !in m.value) return@mapNotNull null
        val range = m.groups[2]!!.range
        Raw(m.groupValues[2].replace(" ", "").replace(',', '.'), known, (x[from + range.first] + x[from + range.last]) / 2)
    }.toList()
    val units = all.any { it.known }
    return all.filter { (!units || it.known || it.digits.endsWith('9')) && !(all.size > 1 && it.digits == "100") }.map {
        val sure = it.known || given
        // "62,5 g" çoğu kez "62,59" okunur.
        val nine = !sure && it.digits.endsWith('9') && (it.digits.toDouble() > 100 || twoDecimals.containsMatchIn(it.digits))
        Placed(LabelNumber((if (nine) it.digits.dropLast(1) else it.digits).toDouble(), sure), it.x)
    }
}

/** Sayıları sütunlarına dağıtır. Emin olunmayan sayı bir sütuna yazılmaz. */
private fun assign(list: List<Placed>, columns: List<Column>): LabelValues {
    if (list.isEmpty()) return LabelValues()
    val loose = if (list.size == 1) LabelValues(loose = list[0].number).usable() else LabelValues()
    if (columns.isEmpty()) return loose
    val pairs = mutableListOf<Pair<Basis, LabelNumber>>()
    if (list.size == 1 && columns.all { it.basis == columns[0].basis }) pairs += columns[0].basis to list[0].number
    else if (list.size == columns.size) list.forEachIndexed { i, n -> pairs += columns[i].basis to n.number }
    else if (list.size == 1 || columns.size == 1) {
        val by = list.flatMap { n -> columns.map { c -> Triple(n, c, abs(n.x - c.x)) } }.sortedBy { it.third }
        if (by[0].third < 0.5 * by[1].third) pairs += by[0].second.basis to by[0].first.number else return loose
    } else for (c in columns) {
        // Fazla sayı, "%7" gibi başka bir sütunun yanlış okunmuş değeridir.
        val (one, two) = list.sortedBy { abs(it.x - c.x) }
        if (abs(one.x - c.x) < 0.5 * abs(two.x - c.x)) pairs += c.basis to one.number
    }
    fun value(basis: Basis) = pairs.filter { it.first == basis }.map { it.second }.let { own -> own.firstOrNull()?.takeIf { f -> own.all { it.value == f.value } } }
    return LabelValues(value(Basis.PER100), value(Basis.PORTION)).usable()
}

/** Yan yana duran eşleşmeler tek başlıktır. */
private fun merge(found: List<Found>, gap: Double): List<Double> {
    val groups = mutableListOf<MutableList<Double>>()
    for (x in found.map { it.x }.sorted()) {
        val last = groups.lastOrNull()
        if (last != null && x - last.last() < gap) last += x else groups += mutableListOf(x)
    }
    return groups.map { (it.first() + it.last()) / 2 }
}

private fun portionWeight(rows: List<LabelRow>, at: Int, header: LabelRow?): Found? {
    val named = rows.indices.map { it to rows[it].find(portionWord) }.filter { it.second.isNotEmpty() }.sortedBy { abs(it.first - at) }
    for ((i, words) in named) {
        val own = rows[i].amounts
        if (own.isNotEmpty()) return own.firstOrNull { it.index > words[0].index } ?: own.last()
    }
    for ((i, words) in named) {
        val beside = listOfNotNull(rows.getOrNull(i - 1), rows.getOrNull(i + 1)).filter { abs(it.y - rows[i].y) <= 2 * it.h }.flatMap { it.amounts }
        if (beside.isNotEmpty()) return beside.minBy { abs(it.x - words[0].x) }
    }
    return header?.amounts?.firstOrNull()
}

private val prepared = Regex("hazirlan|prepared|pisirilmis|cooked")

/** Okunan sözcüklerden besin etiketinin karbonhidrat satırını bulur. Hiç yoksa null. */
fun readLabel(words: List<LabelWord>): LabelReading? {
    val rows = toRows(words)
    val candidates = rows.indices.filter { i -> rows[i].mentions.any { it.kind == Kind.CARBS } }.map { it to rows[it].numbers(Kind.CARBS) }
    val (at, list) = candidates.firstOrNull { c -> c.second.any { it.number.sure } } ?: candidates.firstOrNull { it.second.isNotEmpty() } ?: candidates.firstOrNull() ?: return null
    val line = rows[at]

    val heads = rows.indices.map { it to rows[it].find(hundred) }.filter { it.second.isNotEmpty() }
    val head = heads.lastOrNull { it.first <= at } ?: heads.firstOrNull()
    val headRow = head?.let { rows[it.first] }
    val columns = if (head != null) merge(head.second, 4 * headRow!!.h).map { Column(Basis.PER100, it) }.toMutableList() else mutableListOf()
    val beside = if (headRow != null) rows.filter { abs(it.y - headRow.y) <= it.h } else listOfNotNull(rows.take(at + 1).lastOrNull { it.find(portionWord).isNotEmpty() })
    val portions = beside.flatMap { it.find(portionWord) + it.amounts }
    if (portions.isNotEmpty()) columns += Column(Basis.PORTION, merge(portions, 4 * line.h)[0])
    columns.sortBy { it.x }

    val weight = portionWeight(rows, at, headRow)
    fun values(kind: Kind) = rows.firstNotNullOfOrNull { row -> assign(row.numbers(kind), columns).takeIf { it.any != null } } ?: LabelValues()
    val shown = listOfNotNull(line, headRow.takeIf { head != null && head.first <= at })
    return LabelReading(
        line.raw, shown.minOf { it.top } - line.h, shown.maxOf { it.bottom } + line.h,
        rows.minOf { it.x.first() } - 2 * line.h, rows.maxOf { it.x.last() } + 2 * line.h, assign(list, columns),
        LabelReading.Others(values(Kind.SUGAR), values(Kind.FAT), values(Kind.PROTEIN), values(Kind.ENERGY)),
        weight?.number, if ((head?.second?.first()?.match?.groupValues?.get(1) ?: weight?.match?.groupValues?.get(2)).orEmpty().startsWith('m')) FoodUnit.ML else FoodUnit.G,
        "total carb" in line.text, rows.any { prepared.containsMatchIn(it.text) },
    )
}

/** Kişinin onayladığı etiket. [basis] null: neye göre yazıldığı seçilmedi. */
data class LabelDraft(val name: String = "", val carbs: String = "", val basis: Basis? = null, val portion: String = "", val measure: FoodUnit = FoodUnit.G) {
    /** Yeni okunan etiketin sayıları; yazılmış ad kalır. */
    fun filled(reading: LabelReading): LabelDraft {
        val basis = if (reading.carbs.per100 != null) Basis.PER100 else if (reading.carbs.portion != null) Basis.PORTION else null
        return LabelDraft(name, reading.carbs[basis]?.let { formatNumber(it.value) }.orEmpty(), basis, reading.portion?.let(::formatNumber).orEmpty(), reading.measure)
    }

    /** Sütun değişince o sütunda okunan sayı gelir; okunmadıysa yazılan kalır. */
    fun with(next: Basis, reading: LabelReading?) = copy(basis = next, carbs = reading?.carbs?.get(next)?.let { formatNumber(it.value) } ?: carbs)

    /** 100 g'daki karbonhidrat; eksik veya olanaksızsa null. Yoğun şurupta 100 ml, 100 g'dan ağırdır. */
    val per100: Double? get() {
        val carbs = parseNumber(carbs) ?: return null
        val portion = parseNumber(portion)
        if (this.portion.isNotBlank() && (portion == null || portion <= 0)) return null
        val result = when (basis) {
            Basis.PER100 -> carbs
            Basis.PORTION -> carbs / (portion ?: return null) * 100
            null -> return null
        }
        return result.takeIf { it <= if (measure == FoodUnit.ML) 150 else 100 }
    }

    /** Yazılan sayı etiketin geri kalanıyla tutuyor mu? Uyarı kaydı engellemez; sessizlik de sayının doğru olduğunu göstermez. */
    fun doubts(reading: LabelReading?): List<LabelDoubt> {
        val carbs = parseNumber(carbs) ?: return emptyList()
        if (reading == null) return emptyList()
        return buildList {
            val read = reading.carbs[basis] ?: reading.carbs.loose
            if (read != null && !read.sure && read.value == carbs) add(LabelDoubt.UNIT)
            if (basis != null) {
                val (sugar, fat, protein, energy) = with(reading.others) { listOf(sugar, fat, protein, energy) }.map { it[basis]?.value }
                if (sugar != null && sugar > carbs + 0.5) add(LabelDoubt.SUGAR)
                if (fat != null && protein != null && energy != null && abs(4 * carbs + 4 * protein + 9 * fat - energy) > max(15.0, 0.2 * energy)) add(LabelDoubt.ENERGY)
                val other = reading.carbs[if (basis == Basis.PER100) Basis.PORTION else Basis.PER100]?.value
                val portion = parseNumber(portion)
                if (other != null && portion != null && portion > 0) {
                    val hundred = basis == Basis.PER100
                    val expected = if (hundred) carbs * portion / 100 else carbs / portion * 100
                    if (abs(expected - other) > max(if (hundred) 1.0 else 100 / portion, 0.1 * other)) add(LabelDoubt.COLUMNS)
                }
            }
            if (reading.withFibre) add(LabelDoubt.FIBRE)
            if (reading.prepared) add(LabelDoubt.PREPARED)
        }
    }

    /** Onaylanan besin. Eksik veya olanaksızsa nedenini [InvalidEntry] ile bildirir. */
    fun toFood(): OwnFood {
        val unit = measure.wireName
        if (name.isBlank()) throw InvalidEntry(tr("Besinin adını yazın."))
        if (basis == null) throw InvalidEntry(tr("Sayının 100 {0} için mi, bir porsiyon için mi yazıldığını seçin.", unit))
        val carbs = per100 ?: throw InvalidEntry(
            if (basis == Basis.PORTION && parseNumber(portion) == null) tr("Bir porsiyonun kaç {0} olduğunu yazın.", unit)
            else tr("Bu değerler olanaksız: karbonhidrat, besinin kendisinden ağır olamaz. Etikete bakıp düzeltin."),
        )
        return OwnFood(name.trim(), Math.round(carbs * 100) / 100.0, parseNumber(portion), measure)
    }
}

enum class LabelDoubt(private val key: String) {
    UNIT(trKey("Sayının yanındaki \"g\" okunamadı. Sondaki 9, g harfi olabilir.")),
    SUGAR(trKey("Etiketteki şeker bu sayıdan fazla; karbonhidrat şekerden az olamaz.")),
    ENERGY(trKey("Bu sayı etiketteki enerji, yağ ve proteinle tutmuyor. Virgül okunmamış olabilir.")),
    COLUMNS(trKey("100 g ve porsiyon değerleri birbirini tutmuyor.")),
    FIBRE(trKey("ABD biçimi etiket: toplam karbonhidrat lifi de içerir. Türkiye ve Avrupa etiketlerinde lif ayrıdır.")),
    PREPARED(trKey("Etikette hazırlanmış ürünün değeri de olabilir. Yediğiniz hâlin sütununu seçin."));

    val text get() = trOf(key)
}
