package org.bakimgunlugu.core

import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** Rapor dönemleri: gün sayısı ve adı. */
val reportPeriods = listOf(7 to "7 gün", 14 to "14 gün", 30 to "30 gün", 90 to "3 ay")

/** Bundan az ölçülen dönemin özeti yanıltabilir. */
const val ENOUGH_COVERAGE = 70

@Serializable
data class Target(val lowMgDl: Int, val highMgDl: Int, val goalPercent: Int)

@Serializable
data class Band(val code: String, val fromMgDl: Int? = null, val toMgDl: Int? = null, val minutes: Int, val percent: Double) {
    val title get() = when (code) {
        "VERY_LOW" -> "Çok düşük"
        "LOW" -> "Düşük"
        "IN_RANGE" -> "Hedef aralıkta"
        "HIGH" -> "Yüksek"
        else -> "Çok yüksek"
    }
    val limits get() = when {
        fromMgDl == null -> "${toMgDl!! + 1} mg/dL altı"
        toMgDl == null -> "${fromMgDl - 1} mg/dL üstü"
        else -> "$fromMgDl–$toMgDl mg/dL"
    }
}

@Serializable
data class HourBand(val hour: Int, val p10: Int, val p25: Int, val median: Int, val p75: Int, val p90: Int, val days: Int)

@Serializable
data class ReportDay(
    val day: String, val measuredMinutes: Int,
    val belowPercent: Double? = null, val inRangePercent: Double? = null, val abovePercent: Double? = null,
)

@Serializable
data class PreviousPeriod(val inRangePercent: Double, val coveragePercent: Double)

@Serializable
data class SourceCount(val name: String, val readings: Int)

@Serializable
data class Advice(val kind: String, val title: String, val finding: String, val action: String)

/** Ölçüm yoksa ilgili alan null kalır; sıfır varsayılmaz. */
@Serializable
data class Report(
    val days: Int, val from: String, val to: String, val now: String, val target: Target,
    val measuredMinutes: Int, val coveragePercent: Double, val daysWithData: Int, val bands: List<Band>,
    val averageMgDl: Double? = null, val variationPercent: Double? = null, val estimatedA1cPercent: Double? = null,
    val previous: PreviousPeriod? = null, val hours: List<HourBand>, val daily: List<ReportDay>, val sources: List<SourceCount>,
    val adviceDays: Int, val advice: List<Advice>,
) {
    val inRange get() = bands.firstOrNull { it.code == "IN_RANGE" }
}

/** Kişisel günlüğe gönderilen ölçümler. */
@Serializable
data class GlucoseUpload(val source: String, val readings: List<Item>) {
    @Serializable
    data class Item(val at: String, val mgDl: Int)

    companion object {
        /** Sunucu bir istekte en çok bu kadar ölçüm alır. */
        const val MAX = 2000

        fun of(source: String, readings: List<GlucoseReading>) =
            GlucoseUpload(source, readings.map { Item(Instant.ofEpochSecond(it.time.epochSecond).toString(), it.mgdl) })
    }
}

/** Sunucunun kabul ettiği değer aralığı; dışındakiler sensör hatasıdır. */
val GlucoseReading.canBeStored get() = mgdl in 20..600

fun formatPercent(n: Double) = "%${formatNumber(n)}"

fun formatDuration(minutes: Int) = listOfNotNull(
    "${minutes / 60} saat".takeIf { minutes >= 60 }, "${minutes % 60} dakika".takeIf { minutes % 60 > 0 || minutes < 60 },
).joinToString(" ")

/** Yüzdenin bir gündeki karşılığı. */
fun perDay(percent: Double) = formatDuration((percent / 100 * 1440).roundToInt())

/** Önceki dönemle fark; karşılaştırılamıyorsa null. */
fun changeText(report: Report): String? {
    val change = Math.round(((report.inRange?.percent ?: return null) - (report.previous ?: return null).inRangePercent) * 10) / 10.0
    return "Önceki ${report.days} güne göre " + when {
        change == 0.0 -> "değişmedi"
        change > 0 -> "${formatNumber(change)} puan arttı"
        else -> "${formatNumber(-change)} puan azaldı"
    }
}

fun hourText(h: HourBand) = "%02d:00–%02d:00: tipik ${h.median} mg/dL, sürenin yarısı ${h.p25}–${h.p75}, yüzde 80'i ${h.p10}–${h.p90} arasında (${h.days} gün)"
    .format(h.hour, h.hour + 1)

fun dayText(d: ReportDay) = "${formatDayMonth(d.day)}: " + if (d.inRangePercent == null) "ölçüm yok" else
    "aralıkta ${formatPercent(d.inRangePercent)}, altında ${formatPercent(d.belowPercent ?: 0.0)}, üstünde ${formatPercent(d.abovePercent ?: 0.0)} (${formatDuration(d.measuredMinutes)} ölçüldü)"
