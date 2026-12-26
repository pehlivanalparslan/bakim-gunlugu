package org.bakimgunlugu.core

import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** Rapor dönemleri: gün sayısı ve adı. */
val reportPeriods get() = listOf(7 to tr("7 gün"), 14 to tr("14 gün"), 30 to tr("30 gün"), 90 to tr("3 ay"))

/** Bundan az ölçülen dönemin özeti yanıltabilir. */
const val ENOUGH_COVERAGE = 70

@Serializable
data class Target(val lowMgDl: Int, val highMgDl: Int, val goalPercent: Int)

@Serializable
data class Band(val code: String, val fromMgDl: Int? = null, val toMgDl: Int? = null, val minutes: Int, val percent: Double) {
    val title get() = when (code) {
        "VERY_LOW" -> tr("Çok düşük")
        "LOW" -> tr("Düşük")
        "IN_RANGE" -> tr("Hedef aralıkta")
        "HIGH" -> tr("Yüksek")
        else -> tr("Çok yüksek")
    }
    val limits get() = when {
        fromMgDl == null -> tr("{0} mg/dL altı", toMgDl!! + 1)
        toMgDl == null -> tr("{0} mg/dL üstü", fromMgDl - 1)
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
    val deviationMgDl: Double? = null, val lowEpisodes: Int? = null, val highEpisodes: Int? = null,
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

fun formatPercent(n: Double) = tr("%{0}", formatNumber(n))

fun formatDuration(minutes: Int) = listOfNotNull(
    tr("{0} saat", minutes / 60).takeIf { minutes >= 60 }, tr("{0} dakika", minutes % 60).takeIf { minutes % 60 > 0 || minutes < 60 },
).joinToString(" ")

/** Yüzdenin bir gündeki karşılığı. */
fun perDay(percent: Double) = formatDuration((percent / 100 * 1440).roundToInt())

/** Önceki dönemle fark; karşılaştırılamıyorsa null. */
fun changeText(report: Report): String? {
    val change = Math.round(((report.inRange?.percent ?: return null) - (report.previous ?: return null).inRangePercent) * 10) / 10.0
    return when {
        change == 0.0 -> tr("Önceki {0} güne göre değişmedi", report.days)
        change > 0 -> tr("Önceki {0} güne göre {1} puan arttı", report.days, formatNumber(change))
        else -> tr("Önceki {0} güne göre {1} puan azaldı", report.days, formatNumber(-change))
    }
}

fun hourText(h: HourBand) = tr("{0}–{1}: tipik {2} mg/dL, sürenin yarısı {3}–{4}, yüzde 80'i {5}–{6} arasında ({7} gün)", "%02d:00".format(h.hour), "%02d:00".format(h.hour + 1),
    h.median, h.p25, h.p75, h.p10, h.p90, h.days)

fun dayText(d: ReportDay) = "${formatDayMonth(d.day)}: " + if (d.inRangePercent == null) tr("ölçüm yok") else
    tr("aralıkta {0}, altında {1}, üstünde {2} ({3} ölçüldü)", formatPercent(d.inRangePercent), formatPercent(d.belowPercent ?: 0.0), formatPercent(d.abovePercent ?: 0.0), formatDuration(d.measuredMinutes))
