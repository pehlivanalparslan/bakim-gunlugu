package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong

private val turkey: ZoneOffset = ZoneOffset.ofHours(3)
private val months get() = listOf(tr("Ocak"), tr("Şubat"), tr("Mart"), tr("Nisan"), tr("Mayıs"), tr("Haziran"), tr("Temmuz"), tr("Ağustos"), tr("Eylül"), tr("Ekim"), tr("Kasım"), tr("Aralık"))
private val weekdays get() = listOf(tr("Pazartesi"), tr("Salı"), tr("Çarşamba"), tr("Perşembe"), tr("Cuma"), tr("Cumartesi"), tr("Pazar"))
private val clock = DateTimeFormatter.ofPattern("HH:mm")

private fun local(iso: String) = OffsetDateTime.parse(iso).withOffsetSameInstant(turkey)

fun instantOf(iso: String): Instant = OffsetDateTime.parse(iso).toInstant()
/** Sunucuya gönderilen biçim: saniyeye kadar, Türkiye saati. */
fun formatIso(time: Instant): String = time.truncatedTo(ChronoUnit.SECONDS).atOffset(turkey).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
fun turkeyDay(time: Instant): String = time.atOffset(turkey).toLocalDate().toString()
fun formatTime(iso: String): String = local(iso).format(clock)
/** Formdaki gün ve saatin [minutes] kaydırılmışı; gece yarısını geçince gün de değişir. Gelecekse null. */
fun shiftTime(date: String, time: String, minutes: Long, now: Instant): Pair<String, String>? =
    instantOf("${date}T$time:00+03:00").plusSeconds(minutes * 60).takeIf { it <= now }?.let { turkeyDay(it) to formatTime(formatIso(it)) }
fun formatDateTime(iso: String) = local(iso).let { "${it.dayOfMonth} ${months[it.monthValue - 1]} ${formatTime(iso)}" }
/** Canlı ölçümün saati, telefonun saat diliminde. */
fun formatClock(time: Instant, zone: ZoneId = ZoneId.systemDefault()): String = time.atZone(zone).format(clock)
/** Telefonun saatine göre gün ve saat: "26 Aralık 14:05". */
fun formatDayClock(time: Instant) = "${formatDayMonth(time.atZone(ZoneId.systemDefault()).toLocalDate().toString())} ${formatClock(time)}"
/** Grafikte görünen aralık: "Bugün 10:20–14:20", "Dün 22:10 – bugün 02:10". İki günden eskisi tarihle yazılır. */
fun formatSpan(from: Instant, to: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
    val today = now.atZone(zone).toLocalDate()
    fun clock(time: Instant) = time.atZone(zone).format(clock)
    fun day(time: Instant) = time.atZone(zone).toLocalDate()
    fun named(day: LocalDate, text: String, first: Boolean) = when (day) {
        today -> if (first) tr("Bugün {0}", text) else tr("bugün {0}", text)
        today.minusDays(1) -> if (first) tr("Dün {0}", text) else tr("dün {0}", text)
        else -> "${formatDayMonth(day.toString())} $text"
    }
    if (day(from) == day(to)) return named(day(from), "${clock(from)}–${clock(to)}", true)
    return "${named(day(from), clock(from), true)} – ${named(day(to), clock(to), false)}"
}
/** Bugünkü an yalnız saatiyle yazılır; dünkü bolus bugünkü sanılmasın diye başka günün adı da yazılır. */
fun formatRecent(time: Instant, now: Instant = Instant.now()): String {
    fun day(at: Instant) = at.atZone(ZoneId.systemDefault()).toLocalDate()
    return if (day(time) == day(now)) formatClock(time) else formatDayClock(time)
}
fun formatDay(day: String) = LocalDate.parse(day).let {
    "${it.dayOfMonth} ${months[it.monthValue - 1]} ${it.year}, ${weekdays[it.dayOfWeek.value - 1]}"
}
/** Yılsız kısa tarih; ekran başlığında kullanılır. */
fun formatShortDay(day: String) = LocalDate.parse(day).let { "${it.dayOfMonth} ${months[it.monthValue - 1]} ${weekdays[it.dayOfWeek.value - 1]}" }
/** "23 Aralık" */
fun formatDayMonth(day: String) = LocalDate.parse(day).let { "${it.dayOfMonth} ${months[it.monthValue - 1]}" }
/** Form alanındaki tarih: 23.12.2026. */
fun formatFieldDate(day: String): String = LocalDate.parse(day).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
fun addDays(day: String, delta: Long): String = LocalDate.parse(day).plusDays(delta).toString()
fun ageMinutes(iso: String, now: String) = Duration.between(local(iso), local(now)).toMinutes()
/** Grafikte gün içindeki konum, 0..1. */
fun dayFraction(iso: String) = local(iso).toLocalTime().toSecondOfDay() / 86_400f

fun formatAge(minutes: Long) =
    if (minutes < 60) tr("{0} dakika önce", minutes) else tr("{0} saat {1} dakika önce", minutes / 60, minutes % 60)

fun formatNumber(n: Double): String {
    val rounded = (n * 1000).roundToLong() / 1000.0
    val text = if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
    return text.replace(".", Language.decimal)
}

fun formatUnits(n: Double?) = if (n == null) tr("bilinmiyor") else tr("{0} ünite", formatNumber(n))

private val statuses get() = mapOf(
    "recommended" to tr("Önerildi, uygulanmadı"), "started" to tr("Başlatıldı, teyit bekliyor"), "completed" to tr("Tamamlandı"),
    "partial" to tr("Kısmen uygulandı"), "cancelled" to tr("İptal edildi"),
)
private val deliveries get() = mapOf("bolus" to tr("Pompa bolusu"), "microbolus" to tr("Otomatik mikrobolus"), "basal" to tr("Bazal"), LONG_ACTING to tr("Uzun etkili insülin"))
private val verifications get() = mapOf(
    "verified" to tr("Doğrulandı"), "unverified" to tr("Doğrulanmadı"), "conflict" to tr("Çelişkili: kaynaklar farklı bilgi veriyor"),
)

fun gapText(gap: Gap) = when (gap.code) {
    "PENDING" -> tr("{0} uygulama teyit bekliyor", gap.count)
    "UNKNOWN_AMOUNT" -> tr("{0} kayıtta verilen miktar bilinmiyor", gap.count)
    "CONFLICT" -> tr("{0} kayıtta kaynaklar çelişiyor", gap.count)
    "POSSIBLE_DUPLICATE" -> tr("{0} kayıt başka bir kaydın kopyası olabilir", gap.count)
    "CANCELLED_AMOUNT" -> tr("{0} iptal kaydında bildirilen miktar toplama katılmadı", gap.count)
    "BASAL_UNFINISHED" -> tr("{0} bazal dilimi henüz bitmedi, miktarı sayılmadı", gap.count)
    "BASAL_UNSPLIT" -> tr("{0} kısmi bazal dilimi günlere bölünemedi, sayılmadı", gap.count)
    "BASAL_HOLE" -> tr("Bazal verisinde boşluk var")
    else -> tr("Bilinmeyen eksik: {0}", gap.code)
}

private val countWords get() = listOf(tr("bir"), tr("iki"), tr("üç"), tr("dört"), tr("beş"), tr("altı"), tr("yedi"), tr("sekiz"), tr("dokuz"))

fun gapTitle(gaps: List<Gap>) = tr("Toplam kısmi, {0} eksik var", countWords.getOrElse(gaps.size - 1) { "${gaps.size}" })

/** Toplama katılmayan olası kopyaların bildirilen miktarı. */
fun duplicateText(events: List<CareEvent>) =
    tr("{0} toplama katılmadı. İnceleyin.", formatUnits(events.mapNotNull { it.deliveredUnits }.takeIf { it.isNotEmpty() }?.sum()))

/** Listede görünen kısa satır. [counted] yanlışsa miktar soluk yazılır; [more] bunu metinle de söyler. */
data class Line(val title: String, val amount: String, val note: String, val more: String? = null, val counted: Boolean = true)

/** Ekran okuyucunun okuduğu tam cümle ve listede görünen kısa satır. */
data class Row(val time: String, val title: String, val value: String, val status: String?, val source: String, val line: Line) {
    val spoken get() = listOfNotNull(time, title, value, status, source).joinToString(", ")
}

/** Sensör 40–400 dışında sayı vermez; kaynaklar bu durumda 39 ve 401 gönderir. */
fun glucoseText(e: CareEvent): String {
    val value = e.value ?: return tr("bilinmiyor")
    return if (e.type == "sensor" && value < 40) tr("40 mg/dL altı") else if (e.type == "sensor" && value > 400) tr("400 mg/dL üstü") else "$value mg/dL"
}

private fun insulinTitle(e: CareEvent) = when {
    e.status == "recommended" -> tr("Bolus önerisi")
    e.delivery == "bolus" && e.source.kind == "manual" -> tr("Elle girilen bolus")
    else -> deliveries[e.delivery].orEmpty()
}

/** Kaydetme sonrası gösterilen cümle; kaydın sunucuda durduğu gibi. */
fun savedText(e: CareEvent) = describe(e).let { tr("Kaydedildi: {0}, {1}, {2}.", formatDateTime(e.effectiveAt), it.title, it.value) } +
    if (e.possibleDuplicateOf != null) tr(" Başka bir dozun kopyası olabileceği için toplama katılmadı. Ayrı bir dozsa listeden kaydı açıp onaylayın.") else ""

private fun describe(e: CareEvent): Row {
    val time = if (e.carriedOver == true) formatDateTime(e.effectiveAt) else formatTime(e.effectiveAt)
    return when (e.type) {
        "meal" -> Row(time, tr("Öğün: {0}", e.name),
            e.consumedCarbsG?.let { tr("{0} g karbonhidrat", formatNumber(it)) } ?: tr("Karbonhidrat bilinmiyor"), null, e.source.name,
            Line(e.name.orEmpty(), e.consumedCarbsG?.let { "${formatNumber(it)} g" } ?: "? g", tr("Öğün"),
                if (e.consumedCarbsG == null) tr("Karbonhidrat bilinmiyor") else null))
        "sensor", "fingerstick" -> Row(time, if (e.type == "sensor") tr("Sensör ölçümü") else tr("Parmak ucu ölçümü"),
            glucoseText(e), null, e.source.name,
            Line(if (e.type == "sensor") tr("Sensör") else tr("Parmak ucu"), glucoseText(e).removeSuffix(" mg/dL"), if (glucoseText(e).endsWith("dL")) "mg/dL" else tr("Ölçüm sınırı dışında")))
        else -> {
            val status = when {
                e.verification == "conflict" -> tr("Çelişkili kayıt")
                e.possibleDuplicateOf != null -> tr("Olası kopya")
                else -> (statuses[e.status] ?: e.status.orEmpty()) + if (e.separateFrom != null) tr(" · Ayrı doz olarak onaylandı") else ""
            }
            var value = when {
                e.countedUnits != null ->
                    if (e.splitEstimate == true) tr("{0} bu güne düşen tahmini pay", formatUnits(e.countedUnits)) else tr("{0} verildi", formatUnits(e.countedUnits))
                e.verification == "conflict" -> tr("Verilen miktar belirsiz")
                e.possibleDuplicateOf != null -> tr("{0} bildirildi", formatUnits(e.deliveredUnits))
                e.status == "recommended" -> tr("{0} öneri", formatUnits(e.requestedUnits))
                e.status == "started" -> tr("{0} istendi", formatUnits(e.requestedUnits))
                e.status == "cancelled" && (e.deliveredUnits ?: 0.0) > 0 -> tr("{0} bildirildi", formatUnits(e.deliveredUnits))
                e.status == "cancelled" -> tr("{0} istenmişti", formatUnits(e.requestedUnits))
                else -> tr("Verilen miktar bilinmiyor")
            }
            if (e.delivery == "basal" && e.rateUnitsPerHour != null) value += tr(" · hız {0} ünite/saat", formatNumber(e.rateUnitsPerHour))
            Row(time, insulinTitle(e), value,
                if (e.countedUnits == null) tr("{0}. Toplama katılmadı", status) else status, e.source.name, insulinLine(e))
        }
    }
}

private fun insulinLine(e: CareEvent): Line {
    val conflict = e.verification == "conflict"
    val amount = if (conflict) null else e.countedUnits ?: e.deliveredUnits ?: e.requestedUnits
    return Line(
        insulinTitle(e), amount?.let(::formatUnits) ?: tr("? ünite"),
        when {
            conflict -> tr("Çelişkili kayıt")
            e.possibleDuplicateOf != null -> tr("Olası kopya")
            e.status == "started" -> tr("Teyit bekliyor")
            e.status == "completed" && e.countedUnits != null -> tr("Verildi")
            else -> statuses[e.status] ?: e.status.orEmpty()
        },
        listOfNotNull(
            tr("Toplama katılmadı").takeIf { e.countedUnits == null },
            tr("Verilen miktar bilinmiyor").takeIf { !conflict && e.deliveredUnits == null && (e.status == "completed" || e.status == "partial") },
            tr("{0} istendi", formatUnits(e.requestedUnits)).takeIf { e.status == "partial" && e.requestedUnits != null },
            tr("Bu güne düşen tahmini pay").takeIf { e.splitEstimate == true },
            tr("Hız {0} ünite/saat", formatNumber(e.rateUnitsPerHour ?: 0.0)).takeIf { e.delivery == "basal" && e.rateUnitsPerHour != null },
            tr("Ayrı doz olarak onaylandı").takeIf { e.separateFrom != null },
        ).joinToString(" · ").ifEmpty { null },
        counted = e.countedUnits != null,
    )
}

fun detailFields(e: CareEvent): List<Pair<String, String>> = buildList {
    add(when (e.type) { "insulin" -> tr("Uygulama zamanı"); "meal" -> tr("Tüketim zamanı"); else -> tr("Ölçüm zamanı") } to formatDateTime(e.effectiveAt))
    add(tr("Sisteme ulaştı") to formatDateTime(e.receivedAt))
    add(tr("Kaynak") to e.source.name)
    add(tr("Kaynak olay kimliği") to e.sourceEventId)
    add(tr("Doğrulama") to (verifications[e.verification] ?: e.verification))
    when (e.type) {
        "meal" -> add(tr("Tüketilen karbonhidrat") to (e.consumedCarbsG?.let { "${formatNumber(it)} g" } ?: tr("bilinmiyor")))
        "insulin" -> {
            add(tr("Durum") to (statuses[e.status] ?: e.status.orEmpty()))
            add(tr("İstenen veya önerilen") to formatUnits(e.requestedUnits))
            add(tr("Verildiği bildirilen") to formatUnits(e.deliveredUnits))
            add(tr("Teslim toplamına katılan") to (e.countedUnits?.let {
                formatUnits(it) + if (e.splitEstimate == true) tr(" (süreye göre tahmin)") else ""
            } ?: tr("katılmadı")))
            add(tr("Birim") to tr("ünite (U)"))
            if (e.delivery == "basal") {
                add(tr("Bazal hız") to (e.rateUnitsPerHour?.let { tr("{0} ünite/saat", formatNumber(it)) } ?: tr("bilinmiyor")))
                add(tr("Dilim bitişi") to (e.endsAt?.let(::formatDateTime) ?: tr("bilinmiyor")))
            }
            e.possibleDuplicateOf?.let { add(tr("Olası kopyası olduğu kayıt") to it) }
            e.separateFrom?.let { add(tr("Ayrı doz olarak onaylandığı kayıt") to it) }
            e.mergedFrom.forEach {
                add(tr("Eşleşen kopya") to tr("{0} ({1}), {2}, verilen: {3}, ulaştı: {4}", it.source.name, it.sourceEventId, statuses[it.status]?.lowercase(Locale.forLanguageTag(Language.code)), formatUnits(it.deliveredUnits), formatDateTime(it.receivedAt)))
            }
        }
        else -> {
            add(tr("Değer") to "${e.value}")
            add(tr("Birim") to (e.unit ?: "mg/dL"))
        }
    }
}

/** Kayıt için sunulacak "ayrı doz" seçimi: onaylama ya da onayı geri alma. [other] bu günün listesinde yoksa null'dır. */
data class SeparateChoice(val otherId: String, val other: CareEvent?, val separate: Boolean, val text: String, val button: String)

fun separateChoice(e: CareEvent, events: List<CareEvent>): SeparateChoice? {
    val separate = e.possibleDuplicateOf != null
    val otherId = (if (separate) e.possibleDuplicateOf.takeIf { e.separateConfirmable == true } else e.separateFrom) ?: return null
    val units = formatUnits(e.deliveredUnits)
    return SeparateChoice(
        otherId, events.firstOrNull { it.id == otherId }, separate,
        if (separate) tr("Yalnız iki doz da gerçekten verildiyse onaylayın. Onaylarsanız {0} toplama eklenir.", units)
        else tr("İki doz ayrı sayılıyor. Onayı geri alırsanız {0} toplamdan çıkar.", units),
        if (separate) tr("Ayrı doz olarak onayla") else tr("Onayı geri al"),
    )
}

/** Karşılaştırılan iki dozdan birinin toplama katılıp katılmadığı. */
fun countedText(e: CareEvent) = when {
    e.countedUnits == null -> tr("Toplama katılmadı")
    e.separateFrom != null -> tr("Ayrı doz olarak onaylandı")
    else -> tr("Toplama katıldı")
}

enum class Filter(private val labelKey: String) {
    ALL(trKey("Tümü")), GLUCOSE(trKey("Şeker")), MEAL(trKey("Öğün")), INSULIN(trKey("İnsülin"));

    val label get() = trOf(labelKey)
}

/** Liste satırı: tek kayıt ya da bir saatin sensör ölçümleri. */
data class Item(val key: String, val events: List<CareEvent>) {
    val row: Row
        get() {
            val first = events.first()
            if (first.type != "sensor") return describe(first)
            val values = events.mapNotNull { it.value }
            val hour = "${formatTime(first.effectiveAt).take(2)}:00"
            val title = tr("Sensör · {0} ölçüm", values.size)
            val range = "${values.min()}–${values.max()}"
            return Row(hour, title, "$range mg/dL", null, first.source.name, Line(title, range, "mg/dL"))
        }
}

private fun newestFirst(items: List<Item>) = items.sortedByDescending { instantOf(it.events.first().effectiveAt) }

/** Günün listesinde tek tek görünen kayıtlar, en yeniden eskiye. Sensör ve bazal [folds] ile tek satırda toplanır. */
fun toItems(events: List<CareEvent>, filter: Filter): List<Item> = newestFirst(events.filter {
    it.type != "sensor" && it.delivery != "basal" && when (filter) {
        Filter.ALL -> true
        Filter.GLUCOSE -> it.isGlucose
        Filter.MEAL -> it.type == "meal"
        Filter.INSULIN -> it.type == "insulin"
    }
}.map { Item(it.id, listOf(it)) })

/** Çok sayıda kaydı tek satırda toplar; açılınca [items] görünür. */
data class Fold(val sensor: Boolean, val title: String, val amount: String, val note: String, val items: List<Item>)

fun folds(view: DayView, filter: Filter): List<Fold> = buildList {
    val sensor = view.events.filter { it.type == "sensor" }
    val values = sensor.mapNotNull { it.value }
    if (values.isNotEmpty() && (filter == Filter.ALL || filter == Filter.GLUCOSE)) add(Fold(
        true, tr("Sensör ölçümleri"), "${values.min()}–${values.max()}", tr("{0} ölçüm, mg/dL", values.size),
        newestFirst(sensor.groupBy { formatTime(it.effectiveAt).take(2) }.map { (hour, list) -> Item("sensor-$hour", list) }),
    ))
    val basal = view.events.filter { it.delivery == "basal" }
    if (basal.isNotEmpty() && (filter == Filter.ALL || filter == Filter.INSULIN)) {
        val uncounted = basal.count { it.countedUnits == null }
        add(Fold(false, tr("Bazal"), view.summary.basal?.let(::formatUnits) ?: tr("? ünite"),
            tr("{0} dilim", basal.size) + if (uncounted > 0) tr(", {0} dilim toplama katılmadı", uncounted) else "",
            newestFirst(basal.map { Item(it.id, listOf(it)) })))
    }
}
