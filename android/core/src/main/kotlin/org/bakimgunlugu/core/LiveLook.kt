package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// Canlı ekranın, günlüğün ve raporun üst bölümlerinde üç tasarımın ortak bilgisi. Tasarımlar yalnız çizer; neyin yazıldığına burada karar verilir.
// iOS'taki karşılığı: LiveLook.swift ve DayParts.swift.

enum class LiveTone {
    CURRENT, LOW, STALE,
    /** Gösterilecek ölçüm yok. */
    EMPTY;

    companion object {
        /** 70 mg/dL altı genel sınırdır; yüksek değer ayrı bir duruma geçmez. */
        fun of(reading: GlucoseReading?, now: Instant) = when {
            reading == null -> EMPTY
            reading.isStale(now) -> STALE
            reading.mgdl < 70 -> LOW
            else -> CURRENT
        }
    }
}

/** Değerin altındaki başlık. Eski ölçümde yön söylenmez. */
fun liveTitle(reading: GlucoseReading, now: Instant): String = when (LiveTone.of(reading, now)) {
    LiveTone.STALE -> tr("Güncel değil")
    LiveTone.LOW -> reading.trend?.let { tr("Düşük, {0}", it.spoken) } ?: tr("Düşük")
    else -> (reading.trend?.spoken ?: tr("yön bilinmiyor")).replaceFirstChar { it.titlecase(java.util.Locale.forLanguageTag(Language.code)) }
}

/** Eski ölçüm. Büyük yerde değer değil [liveTitle] yazar; bu satır onun altında küçük durur. */
fun lastReadingText(reading: GlucoseReading): String = tr("Son: {0}, {1}", reading.valueText, formatClock(reading.time))

/** Üst bölümdeki eğrinin bir ölçümü. [x] çizilen süre içindeki yerdir, 0..1; kadranda günün saati. Yalnız aynı [segment] içindeki noktalar birleşir. */
data class CurvePoint(val x: Double, val value: Double, val segment: Int = 0)

private fun curve(readings: List<Pair<Instant, Int>>, place: (Instant) -> Double): List<CurvePoint> {
    val steps = readings.zipWithNext { a, b -> Duration.between(a.first, b.first).toMillis() / 1000.0 }
    val typical = if (steps.isEmpty()) 0.0 else steps.sorted()[(steps.size - 1) / 2]
    val limit = maxOf(11 * 60.0, typical * 2.2)
    var segment = 0
    return readings.mapIndexed { i, (time, value) ->
        if (i > 0 && steps[i - 1] > limit) segment++
        CurvePoint(place(time), value.toDouble(), segment)
    }
}

/** [hours] saatlik pencere [now] ile biter. */
fun liveCurve(readings: List<GlucoseReading>, hours: Int, now: Instant): List<CurvePoint> {
    val start = now.minus(Duration.ofHours(hours.toLong()))
    return curve(readings.filter { it.time in start..now }.map { it.time to it.mgdl }) { Duration.between(start, it).toMillis() / (hours * 3_600_000.0) }
}

/** Kadran kendi üstüne binmesin diye son 22 saat çizilir. */
const val DIAL_HOURS = 22

fun dialCurve(readings: List<GlucoseReading>, now: Instant, zone: ZoneId = ZoneId.systemDefault()): List<CurvePoint> =
    curve(readings.filter { it.time in now.minus(Duration.ofHours(DIAL_HOURS.toLong()))..now }.map { it.time to it.mgdl }) { it.atZone(zone).toLocalTime().toSecondOfDay() / 86_400.0 }

/** Eğrinin altındaki saat başları ve yerleri. */
fun liveHours(hours: Int, every: Int, now: Instant, zone: ZoneId = ZoneId.systemDefault()): List<Pair<Double, String>> {
    val start = now.minus(Duration.ofHours(hours.toLong()))
    return generateSequence(start.atZone(zone).truncatedTo(ChronoUnit.HOURS)) { it.plusHours(1) }.takeWhile { it.toInstant() <= now }
        .filter { it.toInstant() >= start && it.hour % every == 0 }
        .map { Duration.between(start, it.toInstant()).toMillis() / (hours * 3_600_000.0) to formatClock(it.toInstant(), zone) }.toList()
}

/** Bugünün günlükteki toplamı. */
data class LiveFact(val meal: Boolean, val name: String, val value: String)

/** Yalnız kişisel günlükte açık olan bugün için; başka gün veya örnek veri canlı değerin yanına yazılmaz. Paylaşılmayan tür görünmez. */
fun liveFacts(view: DayView?, personal: Boolean, now: Instant): List<LiveFact> {
    if (!personal || view == null || view.day != view.today || view.day != turkeyDay(now)) return emptyList()
    return listOfNotNull(
        view.overview?.takeIf { "meals" !in view.hidden }?.let { o ->
            o.meals?.let { count -> LiveFact(true, tr("Bugün karbonhidrat"), o.carbs?.let { "$it g" } ?: if (count > 0) tr("Bilinmiyor") else tr("Kayıt yok")) }
        },
        LiveFact(false, tr("Bugün bolus"), view.summary.bolus?.let(::formatUnits) ?: tr("Bilinmiyor")).takeIf { "insulin" !in view.hidden },
    )
}

/** Günün dört bölümü; saatler Türkiye saatidir. */
enum class DayPart(private val nameKey: String) {
    NIGHT(trKey("Gece")), MORNING(trKey("Sabah")), AFTERNOON(trKey("Öğleden sonra")), EVENING(trKey("Akşam"));

    val label get() = trOf(nameKey)
    val hours get() = "%02d:00–%02d:00".format(ordinal * 6, ordinal * 6 + 6)
}

/** Bir bölümün kayıtları ve o saatlerdeki sensör eğrisi; eğride x bölümün içindeki yerdir. */
data class DayPartItems(val part: DayPart, val items: List<Item>, val curve: List<CurvePoint>) {
    /** "72–212 mg/dL"; ölçüm yoksa null. */
    val range get() = if (curve.isEmpty()) null else {
        val low = curve.minOf { it.value }.toInt()
        val high = curve.maxOf { it.value }.toInt()
        if (low == high) "$low mg/dL" else "$low–$high mg/dL"
    }
}

private fun dayPlace(view: DayView, time: Instant) = Duration.between(instantOf("${view.day}T00:00:00+03:00"), time).toMillis() / 86_400_000.0

/** Günün sensör eğrisi; x günün saatidir, 0..1. */
fun dayCurve(view: DayView): List<CurvePoint> =
    curve(view.events.filter { it.type == "sensor" }.mapNotNull { e -> e.value?.let { instantOf(e.effectiveAt) to it } }
        .filter { dayPlace(view, it.first) in 0.0..<1.0 }.sortedBy { it.first }) { dayPlace(view, it) }

/**
 * Kayıtlar gün bölümlerine ayrılır, en yeni bölüm üsttedir ve bölüm içindeki sıra değişmez.
 * Kaydı olmayan bölüm, yalnız süzgeç şekeri de gösteriyorsa ve ölçümü varsa yazılır.
 */
fun dayParts(view: DayView, items: List<Item>, filter: Filter): List<DayPartItems> {
    val curve = dayCurve(view)
    // Önceki günden süren doz ilk bölümde kalır.
    val grouped = items.groupBy { Math.floor(dayPlace(view, instantOf(it.events.first().effectiveAt)) * 4).toInt().coerceIn(0, 3) }
    return DayPart.entries.reversed().mapNotNull { part ->
        val index = part.ordinal
        val points = curve.filter { (it.x * 4).toInt().coerceAtMost(3) == index }.map { it.copy(x = it.x * 4 - index) }
        val own = grouped[index].orEmpty()
        if (own.isEmpty() && (points.isEmpty() || filter != Filter.ALL && filter != Filter.GLUCOSE)) null else DayPartItems(part, own, points)
    }
}

/** Aralık payları 100 parçaya bölünür; yuvarlama farkı en büyük kalanlara verilir. Payı olan aralık en az bir parçadır. */
fun hundredShares(bands: List<Band>): List<String> {
    val shown = bands.filter { it.percent > 0 }
    val sum = shown.sumOf { it.percent }
    if (sum <= 0) return emptyList()
    val exact = shown.map { it.percent / sum * 100 }
    val counts = exact.map { maxOf(1, it.toInt()) }.toMutableList()
    while (counts.sum() != 100) {
        if (counts.sum() < 100) counts[counts.indices.maxBy { exact[it] - counts[it] }]++ else counts[counts.indices.maxBy { counts[it] }]--
    }
    return shown.flatMapIndexed { i, band -> List(counts[i]) { band.code } }
}
