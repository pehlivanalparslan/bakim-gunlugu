package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant

/**
 * Uyarı türleri, önem sırasıyla. [repeat]: durum sürerken aynı veya daha önemsiz uyarının yeniden çalmasına kadar geçen süre.
 * [snooze]: "Sustur" düğmesinin süresi. Daha önemli bir durum susturmayı beklemez.
 */
enum class AlertKind(val repeat: Duration, val snooze: Duration) {
    /** 20 dakika içinde sınırın altına inecek gibi görünüyor. */
    FALLING(Duration.ofMinutes(30), Duration.ofMinutes(30)),
    LOW(Duration.ofMinutes(15), Duration.ofMinutes(30)),
    VERY_LOW(Duration.ofMinutes(5), Duration.ofMinutes(15)),
    /** Ölçüm gelmiyor veya kaynak girişi reddetti; şeker uyarıları çalışamaz. */
    NO_DATA(Duration.ofHours(1), Duration.ofHours(2));

    /** Veri kesintisi ile şeker uyarıları birbirini susturmaz. */
    internal fun covers(other: AlertKind) = if (this == NO_DATA || other == NO_DATA) this == other else this >= other
}

data class Alert(val kind: AlertKind, val title: String, val detail: String)

/** [low]: kişinin seçtiği düşük sınırı, mg/dL. */
data class AlertSettings(val low: Int = 70, val noDataMinutes: Int = 30) {
    companion object {
        val lows = listOf(65, 70, 80)
        val waits = listOf(20, 30, 60)
    }
}

/** Her türün son çaldığı ve susturulduğu an; telefon yeniden başlasa da saklanır. */
data class AlertHistory(val quietUntil: Map<AlertKind, Instant> = emptyMap()) {
    fun allows(kind: AlertKind, now: Instant) = quietUntil.none { (other, until) -> other.covers(kind) && now < until }
    /** Yeni ölçüm geldi, kesinti bitti: sonraki kesinti ayrı bir olaydır ve beklemeden uyarır. */
    fun dataBack() = AlertHistory(quietUntil - AlertKind.NO_DATA)
    fun raised(kind: AlertKind, now: Instant) = AlertHistory(quietUntil + (kind to now + kind.repeat))
    fun snoozed(kind: AlertKind, now: Instant) = AlertHistory(quietUntil + (kind to now + kind.snooze))
}

private const val VERY_LOW = 54
/** 20 dakika önceden uyaran alarm, sınırda uyarana göre düşükte geçen süreyi azalttı (20 ergenle küçük bir çalışma). */
private const val LOOK_AHEAD_MINUTES = 20
/** mg/dL/dakika. Bundan yavaş düşüş sensörün oynamasından ayrılamaz. */
private const val SLOWEST_FALL = -0.5
private val trendWindow = Duration.ofMinutes(20)

/** Son 20 dakikanın eğimi, mg/dL/dakika; en az üç ölçüm ve 9 dakika gerekir. Sunucudaki kuralın aynısı (NowAdvice.java). */
fun slope(readings: List<GlucoseReading>): Double? {
    val last = readings.lastOrNull() ?: return null
    val recent = readings.filter { it.time > last.time - trendWindow && it.mgdl in 40..400 }
    if (recent.size < 3) return null
    val minutes = Duration.between(recent.first().time, recent.last().time).seconds / 60.0
    return if (minutes < 9) null else (recent.last().mgdl - recent.first().mgdl) / minutes
}

/** "Düşüyor" uyarısı bundan eski ölçümle verilmez: şeker o arada dönmüş olabilir. */
private val trendAge = Duration.ofMinutes(10)
/** Telefon ve sensör saatleri birkaç saniye ayrı olabilir; bundan ileri ölçümden yön çıkarılmaz. */
private val clockDrift = Duration.ofMinutes(1)

/** Kesinti ancak yeni ölçümle biter; eski ölçümün yeniden indirilmesi yetmez. */
fun dataIsBack(readings: List<GlucoseReading>, rejected: Boolean, now: Instant) = !rejected && inOrder(readings).lastOrNull()?.isStale(now) == false

/** Şu an uyarı gerektiren durum; yoksa null. Ölçümler sırasız veya yinelenmiş gelebilir. */
fun currentAlert(readings: List<GlucoseReading>, rejected: Boolean, now: Instant, settings: AlertSettings): Alert? {
    if (rejected) return Alert(AlertKind.NO_DATA, tr("Uyarılar çalışmıyor"), tr("Kaynağın girişi reddedildi. Bakım Günlüğü'nü açıp yeniden bağlanın; o zamana kadar sensörün kendi uygulamasına bakın."))
    val ordered = inOrder(readings)
    val last = ordered.lastOrNull() ?: return null
    val at = tr("Ölçüm {0}", formatClock(last.time))
    if (last.isStale(now)) {
        // Düşükken kesilen veri daha uzun beklenmez.
        val wait = if (last.mgdl < settings.low) 15 else settings.noDataMinutes
        val age = last.ageMinutes(now)
        val ahead = last.time > now
        if (!ahead && age < wait) return null
        return Alert(
            AlertKind.NO_DATA, if (ahead) tr("Telefonun saati yanlış olabilir") else tr("{0} dakikadır veri yok", age),
            tr("Son: {0}, {1}. Şeker uyarıları çalışamıyor; sensörün kendi uygulamasına bakın.", last.valueText, formatClock(last.time)),
        )
    }
    if (last.mgdl < VERY_LOW) return Alert(AlertKind.VERY_LOW, tr("Çok düşük: {0}", last.valueText), tr("{0}. Hemen hızlı şeker verin, 15 dakika sonra yeniden ölçün.", at))
    if (last.mgdl < settings.low) return Alert(AlertKind.LOW, tr("Şeker düşük: {0}", last.valueText), tr("{0}. Düşük şeker adımlarını uygulayın, 15 dakika sonra yeniden ölçün.", at))
    val age = Duration.between(last.time, now)
    if (age > trendAge || age < clockDrift.negated()) return null
    val slope = slope(ordered) ?: return null
    if (slope > SLOWEST_FALL || last.mgdl + slope * LOOK_AHEAD_MINUTES >= settings.low) return null
    return Alert(AlertKind.FALLING, tr("Şeker düşüyor: {0}", last.valueText), tr("{0}. 20 dakika içinde {1} altına inebilir; hızlı şekeri hazırlayın.", at, settings.low))
}
