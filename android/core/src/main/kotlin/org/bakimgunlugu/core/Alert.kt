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
    NO_DATA(Duration.ofHours(1), Duration.ofHours(2)),
    /** Seçilen süredir sınırın üstünde; acele gerektirmediği için seyrek çalar. */
    HIGH(Duration.ofHours(2), Duration.ofHours(2)),
    /** Seçilen hızdan daha hızlı düşüyor ama 20 dakika içinde düşük sınırına inmesi beklenmiyor. */
    DROPPING(Duration.ofHours(1), Duration.ofHours(1)),
    /** Seçilen hızdan daha hızlı yükseliyor. */
    RISING(Duration.ofHours(1), Duration.ofHours(1));

    /** Veri kesintisi, yüksek, hızlı değişim ve düşük uyarıları birbirini susturmaz. */
    internal fun covers(other: AlertKind) = if (this >= NO_DATA || other >= NO_DATA) this == other else this >= other
}

data class Alert(val kind: AlertKind, val title: String, val detail: String)

/**
 * [low] ve [high]: kişinin seçtiği sınırlar, mg/dL. [high] 0 ise yüksek uyarısı kapalıdır; [highMinutes] boyunca yüksek kalınca çalar,
 * 0 ise beklemez. [fast]: hızlı değişim uyarısının hızı, mg/dL/dakika; 0 ise kapalıdır.
 */
data class AlertSettings(val low: Int = 70, val noDataMinutes: Int = 30, val high: Int = 0, val highMinutes: Int = 60, val fast: Int = 0) {
    /** Kaynaktan istenecek geçmiş, dakika: yüksek süresinin tamamı görülebilsin. */
    val historyMinutes get() = if (high == 0) 60 else maxOf(60, highMinutes + 20)

    companion object {
        val highs = listOf(0, 200, 250, 300)
        val highWaits = listOf(0, 30, 60, 120)
        /** Sensörlerin tek (2) ve çift (3) dik okunun başladığı hızlar. */
        val fasts = listOf(0, 2, 3)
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
    /** Şeker verildi. Sayaç dolunca iki bildirim birden çalmasın diye biraz daha uzun susar. */
    fun treated(kind: AlertKind, now: Instant) = AlertHistory(quietUntil + (kind to now + recheckAfter + Duration.ofMinutes(5)))
    fun snoozed(kind: AlertKind, now: Instant) = AlertHistory(quietUntil + (kind to now + kind.snooze))
}

private const val VERY_LOW = 54
/** 20 dakika önceden uyaran alarm, sınırda uyarana göre düşükte geçen süreyi azalttı (20 ergenle küçük bir çalışma). */
private const val LOOK_AHEAD_MINUTES = 20
/** mg/dL/dakika. Bundan yavaş düşüş sensörün oynamasından ayrılamaz. */
private const val SLOWEST_FALL = -0.5
/** Bundan uzun boşlukta şekerin yüksek kaldığı bilinemez. Rapordaki kuralın aynısı. */
private val highGap = Duration.ofMinutes(16)
/** mg/dL/dakika. Bundan hızlı düşerken yüksek uyarısı verilmez. */
private const val COMING_DOWN = -1.0
/** Bunun altındayken hızlı yükselme uyarı değildir: düşük için verilen şeker etkisini gösteriyordur. */
private const val RISING_FROM = 140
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
    highAlert(ordered, now, settings)?.let { return it }
    val age = Duration.between(last.time, now)
    if (age > trendAge || age < clockDrift.negated()) return null
    val slope = slope(ordered) ?: return null
    if (slope > SLOWEST_FALL || last.mgdl + slope * LOOK_AHEAD_MINUTES >= settings.low) return fastAlert(last, slope, settings.fast, at)
    return Alert(AlertKind.FALLING, tr("Şeker düşüyor: {0}", last.valueText), tr("{0}. 20 dakika içinde {1} altına inebilir; hızlı şekeri hazırlayın.", at, settings.low))
}

private fun fastAlert(last: GlucoseReading, slope: Double, fast: Int, at: String): Alert? = when {
    fast == 0 -> null
    slope <= -fast -> Alert(AlertKind.DROPPING, tr("Şeker hızlı düşüyor: {0}", last.valueText),
        tr("{0}. Dakikada yaklaşık {1} mg/dL düşüyor. Etkisi süren insülini kontrol edin, hızlı şeker yanınızda olsun.", at, Math.round(-slope)))
    slope >= fast && last.mgdl >= RISING_FROM -> Alert(AlertKind.RISING, tr("Şeker hızlı yükseliyor: {0}", last.valueText),
        tr("{0}. Dakikada yaklaşık {1} mg/dL yükseliyor. Yemek yendiyse insülinin verilip verilmediğine, yenmediyse sete bakın. Etkisi süren insülini hesaba katmadan ek doz vermeyin.", at, Math.round(slope)))
    else -> null
}

/** Son ölçüme kadar kesintisiz yüksek geçen süre, dakika; son ölçüm yüksek değilse null. [ordered] zaman sırasındadır. */
fun highMinutes(ordered: List<GlucoseReading>, high: Int): Long? {
    val last = ordered.lastOrNull()?.takeIf { it.mgdl > high } ?: return null
    var first = last
    for (reading in ordered.asReversed()) {
        if (reading.mgdl <= high || Duration.between(reading.time, first.time) > highGap) break
        first = reading
    }
    return Duration.between(first.time, last.time).toMinutes()
}

private fun highAlert(ordered: List<GlucoseReading>, now: Instant, settings: AlertSettings): Alert? {
    if (settings.high == 0) return null
    val last = ordered.last()
    val minutes = highMinutes(ordered.filter { it.time <= now + clockDrift }, settings.high) ?: return null
    // Ölçümler beş dakikada birdir; süre dolmasına bir ölçümden az kaldıysa dolmuş sayılır.
    if (minutes < settings.highMinutes - 4 || (slope(ordered) ?: 0.0) <= COMING_DOWN) return null
    if (settings.highMinutes == 0) return Alert(
        AlertKind.HIGH, tr("Şeker yüksek: {0}", last.valueText),
        tr("Ölçüm {0}. Seçtiğiniz {1} sınırının üstünde. Yemekten sonra yükselmesi beklenir; etkisi süren insülini kontrol edin.", formatClock(last.time), settings.high),
    )
    return Alert(
        AlertKind.HIGH, tr("Şeker uzun süredir yüksek: {0}", last.valueText),
        tr("Ölçüm {0}. En az {1} dakikadır {2} üstünde. Seti ve etkisi süren insülini kontrol edin, keton ölçün.", formatClock(last.time), minutes, settings.high),
    )
}

/** Düşük için şeker verildikten sonra yeniden ölçüm (ADA 2026, bölüm 6). */
val recheckAfter: Duration = Duration.ofMinutes(15)

/** Süre dolunca gösterilecek metin. Son ölçüm eskiyse değere güvenilmez, parmaktan ölçüm istenir. */
fun recheckText(last: GlucoseReading?, now: Instant, low: Int = AlertSettings().low): String = when {
    last == null || last.isStale(now) -> tr("Güncel sensör ölçümü yok. Parmak ucundan ölçün; {0} altındaysa yeniden hızlı şeker verin.", low)
    last.mgdl < low -> tr("Hâlâ düşük: {0}, ölçüm {1}. Yeniden hızlı şeker verin ve 15 dakika sonra bir daha ölçün.", last.valueText, formatClock(last.time))
    else -> tr("Son ölçüm {0}, saat {1}. Sensör gecikebilir; belirti sürüyorsa parmak ucundan ölçün.", last.valueText, formatClock(last.time))
}
