package org.bakimgunlugu.core

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.floor

// Sesli komutların anlamı. Web (voice.ts) ve iPhone (Voice.swift) aynı kuralları uygular; üçü de contract/voice-cases.json ile sınanır.
// Emin olunmayan miktar veya saat tahmin edilmez, boş bırakılır. Hiçbir komut kendiliğinden kayıt oluşturmaz.

enum class Unsure { AMOUNT, TIME, WEIGHT }
enum class Asked { GLUCOSE, INSULIN, CARBS, NOW }
enum class Spot { LIVE, DIARY, REPORT, CARE, TASKS, NEWS, SHARING, SETTINGS, TODAY, PREVIOUS, NEXT }
enum class Refusal { TWO, NOT_DONE, PUMP }

sealed interface Command {
    /** [time] SS:DD; [minutesAgo] ile birlikte gelmez. [longActing] insülinin türü söylenmediyse null'dır. */
    data class Entry(
        val type: EntryType, val amount: Double? = null, val name: String? = null,
        val minutesAgo: Long? = null, val time: String? = null, val unsure: List<Unsure> = emptyList(),
        val longActing: Boolean? = null,
    ) : Command

    /** [what] ortak örneklerdeki ad: exercise, hypo, ketone, medicine, change, sleep, weight, pressure, hba1c, note. */
    data class Add(val what: String) : Command
    data class Ask(val what: Asked) : Command
    data class Go(val to: Spot) : Command
    data class Refused(val why: Refusal) : Command
    data object Help : Command
    data object Unknown : Command
}

private val turkish = Locale.forLanguageTag("tr")
private val ONES = listOf("sıfır", "bir", "iki", "üç", "dört", "beş", "altı", "yedi", "sekiz", "dokuz")
private val TENS = listOf("", "on", "yirmi", "otuz", "kırk", "elli", "altmış", "yetmiş", "seksen", "doksan")
private val DIGITS = Regex("""^\d+(\.\d+)?$""")
private val WHOLE = Regex("""^\d+$""")

private val SUFFIX = Regex("['’][a-zçğıöşü]+")
/** ",5" yarımdır, 5 değil; "1,500" binlik mi ondalık mı belli olmadığından iki sayı sayılır. */
private val SIGNS = listOf(
    Regex("""(^|\s)-(?=[\d.,])""") to "$1 eksi ", Regex("""(^|\s)[.,](?=\d)""") to "$1 0.",
    Regex("""(\d)[.,](?=\d{3}(?!\d))""") to "$1 ", Regex("""(\d),(?=\d)""") to "$1.",
)
private val MG = Regex("""mg\s*/\s*dl""")
private val GLUED = Regex("""(\d)(?=[a-zçğıöşü])""")
private val BREAK = Regex("""[^\p{L}\d.:]+|[.:](?!\d)|(?<!\d)[.:]""")

/** Kesme işaretinden sonrası ektir; bitişik yazılan birim ayrılır. "12:30" ve "2,5" tek sözcüktür. */
private fun words(text: String) = tidy(signs(text.lowercase(turkish)).replace(SUFFIX, " ").replace(MG, " mg "))
private fun signs(text: String) = SIGNS.fold(text) { said, (pattern, to) -> said.replace(pattern, to) }
private fun tidy(text: String) = text.replace(GLUED, "$1 ").replace(BREAK, " ").split(' ').filter { it.isNotEmpty() }

/** Başka dildeki sözü Türkçe kuralların tanıdığı sözcüklere çevirir; kurallar contract dosyasındadır ve üç uygulamada ortaktır. */
private class Phrasebook(file: Rules) {
    @Serializable
    class Rules(val clean: List<List<String>>, val rules: List<List<String>>, val names: Map<String, String>)

    val names = file.names
    private val clean = file.clean.map { (pattern, to) -> Regex(pattern) to to }
    // Kural yalnız bütün sözcüğe uyar.
    private val rules = file.rules.map { (pattern, to) -> Regex("(?<= )(?:$pattern)(?= )") to to }

    /** Tanınmayan sözcük "~" ile işaretlenir; Türkçe bir sözcüğe benzese de karışmaz. */
    fun words(text: String): List<String> {
        val plain = tidy(clean.fold(signs(text.lowercase(Locale.ROOT))) { said, (pattern, to) -> said.replace(pattern, to) })
        val said = rules.fold(plain.joinToString(" ", " ", " ")) { rest, (pattern, to) -> rest.replace(pattern, to).replace(SPACES, " ") }
        return said.split(' ').filter { it.isNotEmpty() }.map { if (it[0] == '@') it.drop(1) else if (it[0] == '~' || it[0].isDigit()) it else "~$it" }
    }

    companion object {
        private val SPACES = Regex(" +")
        private val english by lazy {
            Phrasebook(Json.decodeFromString(Phrasebook::class.java.getResourceAsStream("/voice-en.json")!!.use { it.readBytes().decodeToString() }))
        }
        val current get() = if (Language.code == "en") english else null
    }
}

private class Num(val value: Double, val next: Int, val from: Int = 0)

/** list[i] konumunda başlayan sayı: "iki yüz on beş", "iki virgül beş", "4 buçuk". */
private fun numberAt(list: List<String>, i: Int): Num? {
    val word = list.getOrNull(i) ?: return null
    if (word == "yarım") return Num(0.5, i + 1)
    val whole = if (DIGITS.matches(word)) Num(word.toDouble(), i + 1) else wholeAt(list, i) ?: return null
    if ('.' in word) return whole
    val next = whole.next
    if (list.getOrNull(next) == "buçuk") return Num(whole.value + 0.5, next + 1)
    if (list.getOrNull(next) == "virgül" || list.getOrNull(next) == "nokta") {
        var zeros = ""
        var at = next + 1
        while (list.getOrNull(at) == "sıfır") { zeros += "0"; at++ }
        val digits = list.getOrNull(at)?.takeIf(WHOLE::matches)
        val part = if (digits != null) digits to at + 1 else wholeAt(list, at)?.let { it.value.toLong().toString() to it.next }
        if (part != null) return Num("${whole.value.toLong()}.$zeros${part.first}".toDouble(), part.second)
    }
    return whole
}

/** Sözcükle söylenen 0–999. */
private fun wholeAt(list: List<String>, i: Int): Num? {
    var at = i
    var value = 0
    if (list.getOrNull(at) == "sıfır") return Num(0.0, at + 1)
    val one = ONES.indexOf(list.getOrNull(at))
    if (list.getOrNull(at) == "yüz") { value = 100; at++ } else if (one > 1 && list.getOrNull(at + 1) == "yüz") { value = one * 100; at += 2 }
    val ten = TENS.indexOf(list.getOrNull(at))
    if (ten > 0) { value += ten * 10; at++ }
    val last = ONES.indexOf(list.getOrNull(at))
    if (last > 0) { value += last; at++ }
    return if (at == i) null else Num(value.toDouble(), at)
}

private fun numbers(list: List<String>): List<Num> {
    val found = mutableListOf<Num>()
    var i = 0
    while (i < list.size) {
        val n = numberAt(list, i)
        if (n != null) found += Num(n.value, n.next, i)
        i = n?.next ?: (i + 1)
    }
    return found
}

private val MEAL_TIMES = listOf("sabah", "öğle", "öğlen", "akşam", "gece")
private val VAGUE = listOf("dün", "yarın", "evvelsi", "sabah", "sabahleyin", "öğlen", "öğle", "öğleden", "akşam", "akşamüstü", "gece", "ikindi", "önce", "sonra", "demin", "geçen")
private val CLOCK = Regex("""^(\d{1,2})([:.])(\d{2})$""")
private val LOCATIVE = Regex("""(?<=.{2})[dt][ea]$""")
private val AMOUNT_UNIT = Regex("^(ünite|gram|gr|g|mg|karbonhidrat)")
private val MEAL_OF_DAY = Regex("^(yeme|kahvalt)")

private class Timed(val rest: List<String>, val minutesAgo: Long? = null, val time: String? = null, val unsure: Boolean)

/** Zamanı ayırır; kalan sözcükler miktar ve ad içindir. "Sekizde" sabah da akşam da olabilir, seçilmez. */
private fun takeTime(input: List<String>): Timed {
    val rest = input.toMutableList()
    var minutesAgo: Long? = null
    var time: String? = null
    var unsure = false
    var found = 0
    fun drop(from: Int, to: Int) = rest.subList(from, to).clear()
    var i = 0
    while (i < rest.size) {
        // "1 saat 10 dakika önce"
        var at = i
        var minutes = 0.0
        var part = if (rest[at] == "çeyrek") Num(0.25, at + 1) else numberAt(rest, at)
        while (part != null) {
            when (rest.getOrNull(part.next)) {
                "saat" -> minutes += part.value * 60
                "dakika", "dk" -> minutes += part.value
                else -> break
            }
            at = part.next + 1
            part = numberAt(rest, at)
        }
        if (at > i && (rest.getOrNull(at) == "önce" || rest.getOrNull(at) == "evvel")) {
            minutesAgo = floor(minutes + 0.5).toLong()
            found++
            drop(i, at + 1)
            continue
        }
        // Çeviri, öğleden önce mi sonra mı olduğu söylenen saati "kesin" diye yazar.
        val sure = rest[i] == "kesin"
        val spoken = sure || rest[i] == "saat"
        val first = if (spoken) i + 1 else i
        val clock = CLOCK.find(rest.getOrNull(first).orEmpty())?.groupValues
        if (clock != null && (spoken || clock[2] == ":")) {
            found++
            val hour = clock[1].toInt()
            if ((sure || hour > 12 || clock[1].startsWith("0")) && hour < 24 && clock[3].toInt() < 60) time = "${clock[1]}:${clock[3]}" else unsure = true
            drop(i, first + 1)
            continue
        }
        if (spoken) {
            val plain = rest.map { it.replace(LOCATIVE, "") }
            val hour = numberAt(plain, first)
            if (hour != null) {
                // "saat on dört 3 ünite" sözünde 3 dakika değil dozdur; dakika ancak ekiyle veya iki basamakla kesindir.
                val minute = numberAt(plain, hour.next)
                val amount = minute != null && AMOUNT_UNIT.containsMatchIn(rest.getOrNull(minute.next).orEmpty())
                val exact = minute?.takeIf { !amount && it.value >= 10 && it.value < 60 }
                found++
                if (hour.value > 12 && hour.value < 24 && hour.value * 2 % 1 == 0.0 && (minute == null || amount || exact != null)) {
                    time = "%02d:%02d".format(Locale.ROOT, hour.value.toInt(), (exact?.value ?: (hour.value % 1 * 60)).toInt())
                } else unsure = true
                drop(i, exact?.next ?: hour.next)
                continue
            }
        }
        i++
    }
    val left = rest.filterIndexed { at, word ->
        val meal = word in MEAL_TIMES && MEAL_OF_DAY.containsMatchIn(rest.getOrNull(at + 1).orEmpty())
        if (word !in VAGUE || meal) return@filterIndexed true
        if (!(word == "önce" && rest.getOrNull(at - 1) == "az")) unsure = true
        false
    }
    return if (unsure || found > 1) Timed(left, unsure = true) else Timed(left, minutesAgo, time, false)
}

private fun List<String>.has(pattern: Regex) = any(pattern::containsMatchIn)
private val INSULIN = Regex("^(insülin|ünite|bolus|doz|novorapid|humalog|fiasp|apidra|lyumjev)")
private val GLUCOSE = Regex("^(şeker|şekerim|şekeri|şekerimi|şekerin|şekerimiz|glikoz.*|glukoz.*)$")
private val CARBS = Regex("^karb")
private val MEAL = Regex("^(öğün|yeme[kğ]|kahvalt|atıştır)")
private val ATE = Regex("^(yedim|yedik|içtim|içti|içtik)$")
private val BASAL = Regex("^(lantus|levemir|tresiba|toujeo|basaglar|abasaglar|bazal|basal)")
private val RAPID = Regex("^(novorapid|humalog|fiasp|apidra|lyumjev|bolus|hızlı$)")
/** Pompanın bazal hızı kalemle yapılan doz değildir. */
private val BASAL_RATE = Regex("^(hız|hızı|hızım|hızını|hızımı|oran.*|geçici)$")
private val MEDICINE = Regex("^(ila[cç]|hap|tablet|mg$)")
private val DO = Regex("^(ekle|kaydet|gir|yaz|yaptım|yaptı|vurdum|aldım|ölçtüm|ölçtü|ölçüm|yedim|içtim)")
private val CORRECTED = Regex("^(değil|veya|yada|ya|yok|pardon|eksi|çeyrek|bin|belki|galiba|yaklaşık|sanırım|herhalde|olabilir.*|sız(dı|mış).*|boşa|dök.*|mmol)$")
private val NOT_DONE = Regex(
    "((ma|me)(dı|di|du|dü)(m|k)?|(aca|ece)(ğım|ğim|ğız|ğiz)|(ı|i|u|ü)c[ae]m)$|^(yap|vur|al|ye|yi|iç|ver)(y?alım|y?elim|s[ıiuü]n|sa.*|se.*)$|" +
        "^(yapacak|vuracak|alacak|verecek)$|^(yapma|kaydetme|ekleme|girme|yazma|vazgeç|iptal|sil|lazım|gerek.*|unut.*)$",
)
/** Planlanan, atlanan, önerilen, vazgeçilen veya kalemde kalan doz da verilmiş doz değildir. */
private val PLANNED = Regex("^((yap|vur|al|ver)(ıl|ul|ın|il)?(aca|ece)k|(yap|vur|al|ver|yiy|iç)(aca|ece)(kt[ıi]|ks[ıi]n)|(yap|vur|al|iç|ver)[ae]?m[ae](?!k|dan|den)|yeme(m$|m[ıi]ş|z)|(yap|vur|al|ye|iç|ver)m[ıiuü]yor|(yap|vur|al|ver)(ar|ur|ır|ir)([ıiuü][mz]|d[ıi].*|s[ıiuü]n.*|lar)?$|(yap|vur|al|iç|ver|yiy)[ae]bil|(yap|vur|al|ver)(ıl|ul|ın|il)s[ıiuü]n|(yap|vur|al|ver)[ıiuü]yordu|üzere|niyet|dedi(m|ler)?$|söyledi|plan|düşün[dmü]|ist(e|iyor)|hedefl|öner|atla|kaçır|unut|ertele|vazgeç|hazırla|eğer$|yarın|neredeyse|kalsın|kal(dı|mış|an)|san(dım|mış|ıyor))")
private val REFILL = Regex("^(rezervuar|kartuş)")
private val CHANGED = Regex("^(değiş|doldur|tak)")
private val CHANGEABLE = Regex("^(set|sensör|kateter|pil)")
private val ADVICE = Regex("^(yapmalı|yapayım|yapsam|vurayım|vursam|vurmalı|alayım|almalı|yemeli|yiyeyim|yesem|hesapla)")
private val QUESTION = Regex("^(kaç|ne|nedir|neydi|nasıl|m[ıiuü]|m[ıiuü]y.*|kaçtı|kaçta)$")
private val NOTE = Regex("^not$")
private val HELP = Regex("^(yardım|komutlar)")
private val SAYABLE = Regex("^söyleye")
private val WHAT = Regex("^ne$")
private val DOABLE = Regex("^yap(aca|ı)")
private val LONG = Regex("^uzun$")
private val SHORT = Regex("^kısa$")
private val ACTING = Regex("^etkili$")
private val NOT_EATEN = Regex("^ye(me|miye)")
private val PUMP = Regex("^pompa")
private val SYMPTOM = Regex("^(hipo|belirti)")
private val UNITS = Regex("^ünite")
private val DROPPING = Regex("^düş")

private val ADD = listOf(
    SYMPTOM to "hypo", Regex("^keton") to "ketone", Regex("^ila[cç]") to "medicine", Regex("^(set|seti|setimi|sensör|kateter|rezervuar|pil)") to "change",
    Regex("^(egzersiz|spor|yürüyüş|koşu|antrenman)") to "exercise", Regex("^(uyku|uyudu)") to "sleep", Regex("^(kilo|kilom)$") to "weight",
    Regex("^tansiyon") to "pressure", Regex("^(hba|hemoglobin|a1c)") to "hba1c",
)
private val GO = listOf(
    Regex("^rapor") to Spot.REPORT, Regex("^(bakım|acil|kart)") to Spot.CARE, Regex("^görev") to Spot.TASKS, Regex("^haber") to Spot.NEWS, Regex("^paylaş") to Spot.SHARING,
    Regex("^(ayar|erişilebilir)") to Spot.SETTINGS, Regex("^canlı") to Spot.LIVE, Regex("^günlü[kğ]") to Spot.DIARY,
    Regex("^(dün|dünü|dünkü|önceki)$") to Spot.PREVIOUS, Regex("^sonraki$") to Spot.NEXT, Regex("^bugün") to Spot.TODAY,
)
private val GO_WORDS = Regex("^(aç|göster|git|geç|bak|ekran|sayfa|bölüm|gün|durum|okul|kart|dön|yarın)")

private fun EntryType.allows(n: Double) = when (this) {
    EntryType.INSULIN -> n > 0 && n <= 100
    EntryType.FINGERSTICK -> n % 1 == 0.0 && n >= 20 && n <= 600
    EntryType.MEAL -> n in 0.0..500.0
}

fun understand(text: String): Command {
    val phrasebook = Phrasebook.current
    val all = (phrasebook?.words(text) ?: words(text)).toMutableList()
    // "Yedi" hem 7 hem yemektir; yalnız "çocuk makarna yedi" gibi sonda ve sayısız sözde yemek sayılır.
    if (all.size > 1 && all.last() == "yedi" && !all.has(INSULIN) && !all.has(GLUCOSE) && !all.has(CARBS) && wholeAt(all, all.size - 2) == null) all[all.size - 1] = "yedim"
    if (all.isEmpty()) return Command.Unknown
    if (all[0] == "not" || all.has(NOTE) && all.has(DO)) return Command.Add("note")
    if (all.has(HELP) || all.has(SAYABLE) && all.has(QUESTION)) return Command.Help
    if (all.has(ADVICE) || all.has(WHAT) && all.has(DOABLE)) return Command.Ask(Asked.NOW)

    val longActing = all.has(BASAL) || all.has(LONG) && all.has(ACTING) && (all.has(INSULIN) || !all.has(MEDICINE))
    val rapid = all.has(RAPID) || all.has(SHORT) && all.has(ACTING)
    val insulin = all.has(INSULIN) || longActing
    val carbs = all.has(CARBS)
    val ate = all.has(ATE)
    val sugar = all.has(GLUCOSE) && !ate || onlyReading(all)
    val meal = carbs || ate || all.has(MEAL)
    if (all.has(QUESTION)) {
        if (sugar) return Command.Ask(Asked.GLUCOSE)
        if (insulin) return Command.Ask(Asked.INSULIN)
        if (carbs) return Command.Ask(Asked.CARBS)
    }
    val timed = takeTime(all)
    val rest = timed.rest
    val found = numbers(rest)
    if ((insulin || sugar || meal || found.isNotEmpty() || all.has(NOT_EATEN)) && (all.has(NOT_DONE) || all.has(PLANNED))) return Command.Refused(Refusal.NOT_DONE)
    if (insulin && (all.has(PUMP) || all.has(BASAL) && all.has(BASAL_RATE)) && found.isNotEmpty()) return Command.Refused(Refusal.PUMP)
    if (all.has(REFILL) || all.has(CHANGED) && all.has(CHANGEABLE)) return Command.Add("change")

    val symptom = all.has(SYMPTOM)
    fun entry(type: EntryType, amount: Double?, notes: List<Unsure>, name: String? = null) =
        Command.Entry(type, amount, name, timed.minutesAgo, timed.time, if (timed.unsure) notes + Unsure.TIME else notes,
            longActing.takeIf { type == EntryType.INSULIN && (longActing || rapid) })
    /** Doz ve şekerde tek bir sayı söylenmiş olmalı. */
    fun single(type: EntryType): Command {
        val corrected = rest.has(CORRECTED)
        if (found.isEmpty()) return entry(type, null, if (corrected) listOf(Unsure.AMOUNT) else emptyList())
        val sure = found.singleOrNull()?.value?.takeIf { !corrected && type.allows(it) }
        return entry(type, sure, if (sure != null) emptyList() else listOf(Unsure.AMOUNT))
    }
    if (found.isNotEmpty() || all.has(DO) && !symptom) {
        // İki tür birden söylenirse hangisinin yapıldığı belli değildir.
        if (insulin && (carbs || ate || sugar && found.size > 1 || longActing && rapid)) return Command.Refused(Refusal.TWO)
        if (sugar && (carbs || ate)) return Command.Refused(Refusal.TWO)
        // "İnsülinden sonra şekerim 90" sözündeki sayı doz değildir.
        if (insulin && (!sugar || all.has(UNITS))) return single(EntryType.INSULIN)
        if (sugar) return single(EntryType.FINGERSTICK)
        if (meal) return mealEntry(rest, phrasebook?.names, ::entry)
    }
    if (symptom) return Command.Add("hypo")
    if (sugar && all.has(DROPPING)) return Command.Ask(Asked.NOW)
    if (sugar) return Command.Ask(Asked.GLUCOSE)
    ADD.firstOrNull { all.has(it.first) }?.let { return Command.Add(it.second) }
    // "Hava bugün çok güzel" bir gezinme komutu değildir: başka sözcük varsa anlaşılmadı denir.
    if (all.all { word -> GO_WORDS.containsMatchIn(word) || GO.any { it.first.containsMatchIn(word) } }) {
        GO.firstOrNull { all.has(it.first) }?.let { return Command.Go(it.second) }
    }
    return Command.Unknown
}

/** "112 mg/dL": başka sözcük varsa miligram bir ilacın da olabilir. */
private fun onlyReading(list: List<String>) = "mg" in list &&
    list.all { it == "mg" || DO.containsMatchIn(it) || DIGITS.matches(it) || it in ONES || it in TENS || it == "yüz" }

private val GRAM = Regex("^(gram|gr|g)$")

/** Gram yiyeceğin ağırlığı da olabilir; yalnız "karbonhidrat" sözcüğüyle söylenen sayı karbonhidrattır. */
private fun mealEntry(rest: List<String>, names: Map<String, String>?, entry: (EntryType, Double?, List<Unsure>, String?) -> Command.Entry): Command.Entry {
    if (rest.has(CORRECTED)) return entry(EntryType.MEAL, null, listOf(Unsure.AMOUNT), null)
    fun at(i: Int, pattern: Regex) = rest.getOrNull(i)?.let(pattern::containsMatchIn) == true
    val found = numbers(rest)
    val carbs = found.mapNotNull { n ->
        val unit = if (at(n.next, GRAM)) n.next + 1 else n.next
        if (at(unit, CARBS)) Num(n.value, unit + 1, n.from) else if (at(n.from - 1, CARBS)) Num(n.value, unit, n.from - 1) else null
    }
    val sure = carbs.singleOrNull()?.value?.takeIf(EntryType.MEAL::allows)
    val kept = rest.filterIndexed { i, word -> carbs.none { i >= it.from && i < it.next } && !CARBS.containsMatchIn(word) && !ATE.containsMatchIn(word) && !DO.containsMatchIn(word) && word != "bugün" }
    val notes = if (sure != null) emptyList() else if (carbs.isNotEmpty()) listOf(Unsure.AMOUNT) else if (found.any { at(it.next, GRAM) }) listOf(Unsure.WEIGHT) else emptyList()
    return entry(EntryType.MEAL, sure, notes, mealName(kept, names))
}

private val BREAKFAST = Regex("^kahvalt")
private val LUNCH = Regex("^öğle")
private val SMALL = Regex("^(ve|ile|için|olarak|kayıt|yeni|bir|~(and|with|of|an?|for|at|in|on|from|by|some))$")
private val ONE = Regex("^(bir|~an?|~some)$")

private fun mealName(kept: List<String>, names: Map<String, String>?): String? {
    val list = kept.toMutableList()
    var meal = ""
    val at = list.indexOfFirst(MEAL::containsMatchIn)
    if (at >= 0) {
        val before = list.getOrNull(at - 1)
        meal = when {
            BREAKFAST.containsMatchIn(list[at]) -> "Kahvaltı"
            before != null && LUNCH.containsMatchIn(before) -> "Öğle yemeği"
            before == "akşam" -> "Akşam yemeği"
            before == "ara" -> "Ara öğün"
            else -> ""
        }
        list.removeAt(at)
        if (before != null && (before in MEAL_TIMES || before == "ara")) list.removeAt(at - 1)
    }
    while (list.isNotEmpty() && SMALL.matches(list.last())) list.removeAt(list.lastIndex)
    while (list.size > 1 && SMALL.matches(list[0]) && !ONE.matches(list[0])) list.removeAt(0)
    if (meal.isNotEmpty()) meal = names?.get(meal) ?: meal
    val food = list.joinToString(" ") { names?.get(it) ?: it.removePrefix("~") }
    val name = if (meal.isNotEmpty() && food.isNotEmpty()) "$meal: $food" else meal.ifEmpty { food.replaceFirstChar { it.titlecase(if (names == null) turkish else Locale.ENGLISH) } }
    return name.take(100).ifEmpty { null }
}
