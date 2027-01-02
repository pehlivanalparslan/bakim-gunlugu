package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant

/** Bildirimde ve ana ekran bileşeninde bir anda gösterilecek durum. iOS'taki karşılığı: Glance.swift. */
sealed interface Glance {
    val title: String
    val detail: String
    /** Ekran okuyucunun okuduğu tam cümle. */
    val spoken: String get() = "$title. $detail"

    /** Bağlantı yok veya yeniden giriş gerekiyor. */
    data object NeedsApp : Glance {
        override val title get() = tr("Bağlantı gerekli")
        override val detail get() = tr("Bakım Günlüğü'nü açın")
    }

    data object NoData : Glance {
        override val title get() = tr("Veri yok")
        override val detail get() = tr("Kaynaktan yeni ölçüm bekleniyor")
    }

    data class Current(val reading: GlucoseReading) : Glance {
        override val title = listOfNotNull(reading.valueText, reading.trend?.arrow).joinToString(" ")
        override val detail = listOfNotNull(tr("Ölçüm {0}", formatClock(reading.time)), reading.trend?.spoken).joinToString(" · ")
        override val spoken = listOfNotNull(reading.valueText, reading.trend?.spoken, tr("saat {0}", formatClock(reading.time))).joinToString(", ")
    }

    /** Eski ölçüm büyük yazılmaz ve yönü gösterilmez; bakan kişi onu şimdiki değer sanmasın. */
    data class Stale(val reading: GlucoseReading) : Glance {
        override val title = tr("Güncel değil")
        override val detail = tr("Son: {0}, {1}", reading.valueText, formatClock(reading.time))
    }

    companion object {
        fun of(saved: SavedSource?, now: Instant): Glance {
            if (saved == null || saved.rejected != null) return NeedsApp
            return ofReading(saved.last, now)
        }

        fun ofReading(last: GlucoseReading?, now: Instant): Glance {
            if (last == null) return NoData
            return if (last.isStale(now)) Stale(last) else Current(last)
        }
    }
}

/**
 * Uygulama kapalıyken bir sonraki sorguya kadar beklenecek süre. Yeni ölçüm beklenen anda 20 saniyede bir bakılır;
 * uzun süredir gelmiyorsa pil bitmesin diye 5 dakikada bire iner. Ölçüm eskidiği anda da uyanılır, ekran "Güncel değil"e döner.
 */
fun nextBackgroundPoll(lastReading: Instant?, now: Instant, failures: Int): Duration {
    val wait = nextPoll(lastReading, now, failures)
    val late = lastReading?.let { Duration.between(it.plusSeconds(5 * 60 + 15), now) } ?: Duration.ofDays(1)
    if (late > Duration.ofMinutes(15)) return maxOf(wait, Duration.ofMinutes(5))
    if (failures == 0 && !late.isNegative && late < Duration.ofMinutes(1)) return Duration.ofSeconds(20)
    val untilStale = Duration.between(now, lastReading?.plusSeconds(15 * 60 + 1))
    return if (untilStale > Duration.ZERO) minOf(wait, untilStale) else wait
}
