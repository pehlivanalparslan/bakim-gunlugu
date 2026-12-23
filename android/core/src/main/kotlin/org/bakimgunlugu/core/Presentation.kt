package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

private val turkey: ZoneOffset = ZoneOffset.ofHours(3)
private val months = listOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
private val weekdays = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")
private val clock = DateTimeFormatter.ofPattern("HH:mm")

private fun local(iso: String) = OffsetDateTime.parse(iso).withOffsetSameInstant(turkey)

fun instantOf(iso: String): Instant = OffsetDateTime.parse(iso).toInstant()
fun turkeyDay(time: Instant): String = time.atOffset(turkey).toLocalDate().toString()
fun formatTime(iso: String): String = local(iso).format(clock)
fun formatDateTime(iso: String) = local(iso).let { "${it.dayOfMonth} ${months[it.monthValue - 1]} ${formatTime(iso)}" }
/** Canlı ölçümün saati, telefonun saat diliminde. */
fun formatClock(time: Instant, zone: ZoneId = ZoneId.systemDefault()): String = time.atZone(zone).format(clock)
fun formatDay(day: String) = LocalDate.parse(day).let {
    "${it.dayOfMonth} ${months[it.monthValue - 1]} ${it.year}, ${weekdays[it.dayOfWeek.value - 1]}"
}
fun addDays(day: String, delta: Long): String = LocalDate.parse(day).plusDays(delta).toString()
fun ageMinutes(iso: String, now: String) = Duration.between(local(iso), local(now)).toMinutes()
/** Grafikte gün içindeki konum, 0..1. */
fun dayFraction(iso: String) = local(iso).toLocalTime().toSecondOfDay() / 86_400f

fun formatAge(minutes: Long) =
    if (minutes < 60) "$minutes dakika önce" else "${minutes / 60} saat ${minutes % 60} dakika önce"

fun formatNumber(n: Double): String {
    val rounded = (n * 1000).roundToLong() / 1000.0
    val text = if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
    return text.replace('.', ',')
}

fun formatUnits(n: Double?) = if (n == null) "bilinmiyor" else "${formatNumber(n)} ünite"

private val statuses = mapOf(
    "recommended" to "Önerildi, uygulanmadı", "started" to "Başlatıldı, teyit bekliyor", "completed" to "Tamamlandı",
    "partial" to "Kısmen uygulandı", "cancelled" to "İptal edildi",
)
private val deliveries = mapOf("bolus" to "Pompa bolusu", "microbolus" to "Otomatik mikrobolus", "basal" to "Bazal")
private val verifications = mapOf(
    "verified" to "Doğrulandı", "unverified" to "Doğrulanmadı", "conflict" to "Çelişkili: kaynaklar farklı bilgi veriyor",
)

fun gapText(gap: Gap) = when (gap.code) {
    "PENDING" -> "${gap.count} uygulama teyit bekliyor"
    "UNKNOWN_AMOUNT" -> "${gap.count} kayıtta verilen miktar bilinmiyor"
    "CONFLICT" -> "${gap.count} kayıtta kaynaklar çelişiyor"
    "POSSIBLE_DUPLICATE" -> "${gap.count} kayıt başka bir kaydın kopyası olabilir"
    "CANCELLED_AMOUNT" -> "${gap.count} iptal kaydında bildirilen miktar toplama katılmadı"
    "BASAL_UNFINISHED" -> "${gap.count} bazal dilimi henüz bitmedi, miktarı sayılmadı"
    "BASAL_UNSPLIT" -> "${gap.count} kısmi bazal dilimi günlere bölünemedi, sayılmadı"
    "BASAL_HOLE" -> "Bazal verisinde boşluk var"
    else -> "Bilinmeyen eksik: ${gap.code}"
}

data class Row(val time: String, val title: String, val value: String, val status: String?, val source: String) {
    val spoken get() = listOfNotNull(time, title, value, status, source).joinToString(", ")
}

private fun insulinTitle(e: CareEvent) = when {
    e.status == "recommended" -> "Bolus önerisi"
    e.delivery == "bolus" && e.source.kind == "manual" -> "Elle girilen bolus"
    else -> deliveries[e.delivery].orEmpty()
}

/** Kaydetme sonrası gösterilen cümle; kaydın sunucuda durduğu gibi. */
fun savedText(e: CareEvent) = describe(e).let { "Kaydedildi: ${formatDateTime(e.effectiveAt)}, ${it.title}, ${it.value}." } +
    if (e.possibleDuplicateOf != null) " Başka bir dozun kopyası olabileceği için toplama katılmadı. Ayrı bir dozsa listeden kaydı açıp onaylayın." else ""

private fun describe(e: CareEvent): Row {
    val time = if (e.carriedOver == true) formatDateTime(e.effectiveAt) else formatTime(e.effectiveAt)
    return when (e.type) {
        "meal" -> Row(time, "Öğün: ${e.name}",
            e.consumedCarbsG?.let { "${formatNumber(it)} g karbonhidrat" } ?: "Karbonhidrat bilinmiyor", null, e.source.name)
        "sensor", "fingerstick" -> Row(time, if (e.type == "sensor") "Sensör ölçümü" else "Parmak ucu ölçümü",
            "${e.value} mg/dL", null, e.source.name)
        else -> {
            val status = when {
                e.verification == "conflict" -> "Çelişkili kayıt"
                e.possibleDuplicateOf != null -> "Olası kopya"
                else -> (statuses[e.status] ?: e.status.orEmpty()) + if (e.separateFrom != null) " · Ayrı doz olarak onaylandı" else ""
            }
            var value = when {
                e.countedUnits != null ->
                    "${formatUnits(e.countedUnits)} ${if (e.splitEstimate == true) "bu güne düşen tahmini pay" else "verildi"}"
                e.verification == "conflict" -> "Verilen miktar belirsiz"
                e.possibleDuplicateOf != null -> "${formatUnits(e.deliveredUnits)} bildirildi"
                e.status == "recommended" -> "${formatUnits(e.requestedUnits)} öneri"
                e.status == "started" -> "${formatUnits(e.requestedUnits)} istendi"
                e.status == "cancelled" && (e.deliveredUnits ?: 0.0) > 0 -> "${formatUnits(e.deliveredUnits)} bildirildi"
                e.status == "cancelled" -> "${formatUnits(e.requestedUnits)} istenmişti"
                else -> "Verilen miktar bilinmiyor"
            }
            if (e.delivery == "basal" && e.rateUnitsPerHour != null) value += " · hız ${formatNumber(e.rateUnitsPerHour)} ünite/saat"
            Row(time, insulinTitle(e), value,
                if (e.countedUnits == null) "$status. Toplama katılmadı" else status, e.source.name)
        }
    }
}

fun detailFields(e: CareEvent): List<Pair<String, String>> = buildList {
    add(when (e.type) { "insulin" -> "Uygulama zamanı"; "meal" -> "Tüketim zamanı"; else -> "Ölçüm zamanı" } to formatDateTime(e.effectiveAt))
    add("Sisteme ulaştı" to formatDateTime(e.receivedAt))
    add("Kaynak" to e.source.name)
    add("Kaynak olay kimliği" to e.sourceEventId)
    add("Doğrulama" to (verifications[e.verification] ?: e.verification))
    when (e.type) {
        "meal" -> add("Tüketilen karbonhidrat" to (e.consumedCarbsG?.let { "${formatNumber(it)} g" } ?: "bilinmiyor"))
        "insulin" -> {
            add("Durum" to (statuses[e.status] ?: e.status.orEmpty()))
            add("İstenen veya önerilen" to formatUnits(e.requestedUnits))
            add("Verildiği bildirilen" to formatUnits(e.deliveredUnits))
            add("Teslim toplamına katılan" to (e.countedUnits?.let {
                formatUnits(it) + if (e.splitEstimate == true) " (süreye göre tahmin)" else ""
            } ?: "katılmadı"))
            add("Birim" to "ünite (U)")
            if (e.delivery == "basal") {
                add("Bazal hız" to (e.rateUnitsPerHour?.let { "${formatNumber(it)} ünite/saat" } ?: "bilinmiyor"))
                add("Dilim bitişi" to (e.endsAt?.let(::formatDateTime) ?: "bilinmiyor"))
            }
            e.possibleDuplicateOf?.let { add("Olası kopyası olduğu kayıt" to it) }
            e.separateFrom?.let { add("Ayrı doz olarak onaylandığı kayıt" to it) }
            e.mergedFrom.forEach {
                add("Eşleşen kopya" to "${it.source.name} (${it.sourceEventId}), ${statuses[it.status]?.lowercase(Locale.forLanguageTag("tr"))}, " +
                    "verilen: ${formatUnits(it.deliveredUnits)}, ulaştı: ${formatDateTime(it.receivedAt)}")
            }
        }
        else -> {
            add("Değer" to "${e.value}")
            add("Birim" to (e.unit ?: "mg/dL"))
        }
    }
}

/** Kayıt için sunulacak "ayrı doz" seçimi: onaylama ya da onayı geri alma. */
data class SeparateChoice(val otherId: String, val separate: Boolean, val text: String, val button: String)

fun separateChoice(e: CareEvent, events: List<CareEvent>): SeparateChoice? {
    val separate = e.possibleDuplicateOf != null
    val otherId = (if (separate) e.possibleDuplicateOf.takeIf { e.separateConfirmable == true } else e.separateFrom) ?: return null
    val name = events.firstOrNull { it.id == otherId }
        ?.let { "${formatDateTime(it.effectiveAt)}, ${insulinTitle(it)}, ${formatUnits(it.deliveredUnits)}, ${it.source.name}" }
        ?: "$otherId (bu günün listesinde değil)"
    val units = formatUnits(e.deliveredUnits)
    return if (separate) SeparateChoice(otherId, true,
        "Şu kaydın kopyası olabilir: $name. Yalnız iki doz da gerçekten verildiyse onaylayın. Onaylarsanız $units toplama eklenir.",
        "Ayrı doz olarak onayla")
    else SeparateChoice(otherId, false,
        "Şu kayıttan ayrı doz olarak onaylandı: $name. Onayı geri alırsanız $units toplamdan çıkar.", "Onayı geri al")
}

enum class Filter(val label: String) { ALL("Tümü"), GLUCOSE("Glukoz"), MEAL("Öğün"), INSULIN("İnsülin") }

/** Zaman çizelgesi satırı: tek kayıt ya da bir saatin sensör ölçümleri. */
data class Item(val key: String, val events: List<CareEvent>) {
    val row: Row
        get() {
            val first = events.first()
            if (first.type != "sensor") return describe(first)
            val values = events.mapNotNull { it.value }
            return Row("${formatTime(first.effectiveAt).take(2)}:00", "Sensör · ${values.size} ölçüm",
                "${values.min()}–${values.max()} mg/dL", null, first.source.name)
        }
}

/** Sensör ölçümleri saatlik gruplanır; liste en yeniden eskiye sıralanır. */
fun toItems(events: List<CareEvent>, filter: Filter): List<Item> {
    val shown = events.filter {
        when (filter) {
            Filter.ALL -> true
            Filter.GLUCOSE -> it.isGlucose
            Filter.MEAL -> it.type == "meal"
            Filter.INSULIN -> it.type == "insulin"
        }
    }
    val (sensor, others) = shown.partition { it.type == "sensor" }
    val groups = sensor.groupBy { formatTime(it.effectiveAt).take(2) }.map { (hour, list) -> Item("sensor-$hour", list) }
    return (others.map { Item(it.id, listOf(it)) } + groups)
        .sortedByDescending { OffsetDateTime.parse(it.events.first().effectiveAt).toInstant() }
}
