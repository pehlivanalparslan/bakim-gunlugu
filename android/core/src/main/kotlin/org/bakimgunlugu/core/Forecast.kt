package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlinx.serialization.Serializable

// Şekerin yakın gelecekteki tahmini seyri. Yalnız gösterilir: doz hesabına ve uyarılara girmez.
// İnsülin ve karbonhidratı da katan uzun tahmini sunucu hesaplar (Forecast.java). iOS'taki karşılığı: Forecast.swift.

/** [method]: records (yön, insülin, karbonhidrat), trend (yalnız yön), loop (Loop'un kendi tahmini) veya none (çizilmez). */
@Serializable
data class Forecast(
    val method: String, val start: Start? = null, val points: List<Point> = emptyList(),
    /** Tahminde kullanılanlar. */
    val used: List<String> = emptyList(),
    /** Tahminin neden kısa olduğu veya çizilmediği. */
    val missing: List<String> = emptyList(),
) {
    @Serializable
    data class Start(val at: String, val mgDl: Int)

    /** [low] ve [high]: benzetimde on ölçümün sekizinin kaldığı aralık; Loop'un tahmininde aralık yoktur, ikisi de değerin kendisidir. */
    @Serializable
    data class Point(val minutes: Int, val mgDl: Int, val low: Int, val high: Int)

    val drawn get() = start != null && points.isNotEmpty()
    val minutes get() = points.lastOrNull()?.minutes ?: 0

    /** Grafiğin altındaki açıklama; ilki uyarıdır ve yalnız tahmin 70'in altına iniyorsa vardır. */
    fun warning(): String? = points.firstOrNull { it.mgDl < GlucoseLimits.URGENT }
        ?.let { tr("Tahmin {0} dakika içinde 70'in altına iniyor. Hızlı karbonhidratı hazırlayın ve yeniden ölçün.", it.minutes) }

    fun notes(clock: (Instant) -> String = ::formatClock): List<String> {
        val start = start
        if (start == null || points.isEmpty()) return listOf(tr("Şu an çizilmiyor: {0}", missing.joinToString(" ")))
        val from = clock(instantOf(start.at))
        if (method == "loop") return listOf(
            tr("Loop'un kendi tahmini: {0} ölçümünden sonraki {1} dakika.", from, minutes),
            tr("Bilgi içindir; doz için kullanmayın, düşük uyarısının yerine geçmez."),
        )
        return listOfNotNull(
            tr("{0} ölçümünden sonraki {1} dakika. Kullanılan: {2}.", from, minutes, used.joinToString(", ")),
            missing.takeIf { it.isNotEmpty() }?.let { tr("Yalnız yakın süre çiziliyor: {0}", it.joinToString(" ")) },
            tr("Bilgi içindir; doz için kullanmayın, düşük uyarısının yerine geçmez. Açık renkli alan, benzetimde on ölçümün sekizinin kaldığı aralıktır."),
        )
    }
}

/** Bundan eski ölçümden tahmin çizilmez. Sunucudaki kuralın aynısı. */
private val freshFor = Duration.ofMinutes(10)
private const val STEP = 5
private const val TREND_MINUTES = 30
private const val LOOP_MINUTES = 120
/** Aralığın yarısı; dakika ve mg/dL. Benzetimde ölçülen hatadan. */
private val band = listOf(0 to 0.0, 5 to 4.0, 15 to 14.0, 30 to 22.0)

private fun none(reason: String) = Forecast("none", missing = listOf(reason))

/** Tahmin çizilmeyecekse nedeni. [readings] zaman sırasındadır. */
private fun refusal(readings: List<GlucoseReading>, now: Instant): Forecast? {
    val last = readings.lastOrNull()
    return when {
        last == null || Duration.between(last.time, now) > freshFor || last.time > now + Duration.ofMinutes(1) -> none(tr("Son 10 dakikada şeker ölçümü yok."))
        last.mgdl < GlucoseLimits.URGENT -> none(tr("Şeker düşük; önce düşüğü tedavi edin."))
        last.mgdl > 400 -> none(tr("Değer sensörün ölçebildiği aralığın dışında."))
        else -> null
    }
}

/** Yalnız son 20 dakikanın yönünden kısa tahmin; yönün etkisi 20 dakikada söner. [readings] zaman sırasındadır. */
fun trendForecast(readings: List<GlucoseReading>, now: Instant): Forecast {
    refusal(readings, now)?.let { return it }
    val slope = slope(readings) ?: return none(tr("Yönü görmek için son 20 dakikada en az üç ölçüm gerekir."))
    var value = readings.last().mgdl.toDouble()
    val points = (STEP..TREND_MINUTES step STEP).map { minute ->
        value += slope * STEP * (1 - min(1.0, (minute - STEP) / 15.0))
        val (from, to) = band.zipWithNext().first { it.second.first >= minute }
        val half = from.second + (minute - from.first).toDouble() / (to.first - from.first) * (to.second - from.second)
        Forecast.Point(minute, whole(value), whole(value - half), whole(value + half))
    }
    return Forecast("trend", readings.last().let { Forecast.Start(formatIso(it.time), it.mgdl) }, points, listOf(tr("son 20 dakikanın yönü")))
}

/** Sunucudaki Math.round gibi yarım yukarı yuvarlanır. */
private fun whole(value: Double) = floor(value.coerceIn(40.0, 400.0) + 0.5).toInt()

/**
 * Gösterilecek tahmin: önce Loop'un kendisininki, sonra günlükteki kayıtlardan hesaplanan, ikisi de yoksa kısa yön tahmini.
 * Günlüğün tahmini yalnız ekrandaki son ölçümden başlıyorsa kullanılır; başka kişinin veya eski bir ölçümün tahmini karışmaz.
 */
fun chosenForecast(readings: List<GlucoseReading>, now: Instant, loop: LoopStatus?, diary: Forecast?): Forecast {
    refusal(readings, now)?.let { return it }
    val last = readings.last()
    loop?.forecast(last, now)?.let { return it }
    val same = diary?.start?.let { it.mgDl == last.mgdl && abs(Duration.between(instantOf(it.at), last.time).seconds) <= 60 } == true
    if (diary != null && same && diary.drawn) return diary
    return trendForecast(readings, now).let { if (it.drawn) it.copy(missing = listOf(tr("İnsülin ve karbonhidrat kayıtları bu ölçümle eşleşmedi veya okunamıyor."))) else it }
}

/** Loop durduysa veya son tahmini eskiyse null. Kayıtlar 5 dakikada birdir. */
private fun LoopStatus.forecast(last: GlucoseReading, now: Instant): Forecast? {
    val own = predicted ?: return null
    if (stopped(now) || Duration.between(own.start, now) > LoopStatus.LIMIT) return null
    val points = own.values.mapIndexedNotNull { i, value ->
        val minutes = Math.round(Duration.between(last.time, own.start.plusSeconds(i * 300L)).seconds / 60.0).toInt()
        if (minutes in 1..LOOP_MINUTES) whole(value).let { Forecast.Point(minutes, it, it, it) } else null
    }
    return if (points.isEmpty()) null else Forecast("loop", Forecast.Start(formatIso(last.time), last.mgdl), points)
}
