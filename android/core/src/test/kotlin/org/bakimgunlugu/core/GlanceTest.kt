package org.bakimgunlugu.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

private val now = Instant.ofEpochSecond(1_766_498_400)
private val login = DexcomLogin("ornek", "gizli", DexcomRegion.OUTSIDE_US)
private fun saved(minutesAgo: Long, mgdl: Int = 142, trend: Trend? = Trend.SLIGHT_UP) =
    SavedSource(login, last = GlucoseReading(now.minusSeconds(minutesAgo * 60), mgdl, trend))

class GlanceTest {
    @Test fun `güncel, eski, boş ve bağlantısız durum`() {
        val current = Glance.of(saved(3), now)
        assertEquals("142 mg/dL ↗", current.title)
        assertEquals("Ölçüm ${formatClock(now.minusSeconds(180))} · yükseliyor", current.detail)
        val stale = Glance.of(saved(16), now)
        assertEquals("Güncel değil", stale.title)
        // Eski değerin yönü ne yazılır ne okunur.
        assertFalse("↗" in stale.detail || "yükseliyor" in stale.spoken)
        assertEquals(Glance.NoData, Glance.of(SavedSource(login), now))
        assertEquals(Glance.NeedsApp, Glance.of(null, now))
        assertEquals(Glance.NeedsApp, Glance.of(saved(1).copy(rejected = SourceError.BAD_LOGIN), now))
        assertEquals("DÜŞÜK (40 altı) ↘", Glance.of(saved(1, 39, Trend.SLIGHT_DOWN), now).title)
        assertIs<Glance.Stale>(Glance.of(saved(-60), now))
    }

    @Test fun `son ölçüm saklanıp geri okunur`() {
        val value = saved(3)
        val text = sourceJson.encodeToString(SavedSource.serializer(), value)
        assertEquals(value, sourceJson.decodeFromString(SavedSource.serializer(), text))
        // Önceki sürümün kaydında ölçüm yoktur.
        assertEquals(SavedSource(login), sourceJson.decodeFromString(SavedSource.serializer(), text.substringBefore(",\"last\"") + "}"))
    }

    @Test fun `arka planda ölçüm anına göre uyanır`() {
        fun wait(secondsAgo: Long, failures: Int = 0) = nextBackgroundPoll(now.minusSeconds(secondsAgo), now, failures).seconds
        // Ölçümden 5 dakika 15 saniye sonra bakılır, gelmediyse bir dakika boyunca 20 saniyede bir.
        assertEquals(195, wait(120))
        assertEquals(listOf(20L, 20, 60), listOf(315L, 360, 380).map { wait(it) })
        // Eskidiği an kaçırılmaz.
        assertEquals(11, wait(890))
        assertEquals(60, wait(901))
        // Uzun kesintide pil korunur.
        assertEquals(300, wait(1300))
        assertEquals(300, nextBackgroundPoll(null, now, 0).seconds)
        assertEquals(30, wait(320, failures = 1))
    }
}
