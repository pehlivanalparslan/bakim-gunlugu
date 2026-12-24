package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlertTest {
    private val now = Instant.ofEpochSecond(1_766_498_400)
    /** Beş dakika arayla, sonuncusu [age] dakika önce. */
    private fun readings(vararg values: Int, age: Long = 1) =
        values.mapIndexed { i, v -> GlucoseReading(now.minusSeconds((age + (values.size - 1 - i) * 5) * 60), v, null) }
    private fun kind(readings: List<GlucoseReading>, settings: AlertSettings = AlertSettings()) = currentAlert(readings, false, now, settings)?.kind

    @Test fun `düşük, çok düşük ve düşüyor`() {
        assertNull(kind(readings(120, 118, 121)))
        assertEquals(AlertKind.LOW, kind(readings(80, 75, 69)))
        assertNull(kind(readings(70, 70, 70)))
        assertEquals(AlertKind.VERY_LOW, kind(readings(53)))
        assertEquals(AlertKind.LOW, kind(readings(54)))
        assertEquals(AlertKind.VERY_LOW, kind(readings(39)))
        // Dakikada 2 düşüyor: 20 dakika sonra 60.
        assertEquals(AlertKind.FALLING, kind(readings(120, 110, 100)))
        // Aynı hız, ama uzakta.
        assertNull(kind(readings(180, 170, 160)))
        // Çok yavaş iniş ve tek ölçüm yön göstermez.
        assertNull(kind(readings(74, 73, 71)))
        assertNull(kind(readings(75)))
        assertNull(kind(readings(110, 100)))
        // Kişinin sınırı.
        assertEquals(AlertKind.LOW, kind(readings(78), AlertSettings(low = 80)))
        assertNull(kind(readings(66), AlertSettings(low = 65)))
        // Ölçüm aralığının dışındaki değer eğime katılmaz.
        assertNull(slope(readings(401, 300, 290)))
    }

    @Test fun `veri kesintisi`() {
        assertNull(kind(readings(120, age = 29)))
        val alert = currentAlert(readings(120, age = 30), false, now, AlertSettings())!!
        assertEquals(AlertKind.NO_DATA, alert.kind)
        assertEquals("30 dakikadır veri yok", alert.title)
        assertEquals(AlertKind.NO_DATA, kind(readings(120, age = 20), AlertSettings(noDataMinutes = 20)))
        // Eski ölçümle "şeker düşük" denmez; düşükken kesilen veri de uzun beklenmez.
        assertEquals(AlertKind.NO_DATA, kind(readings(60, age = 16)))
        assertEquals(AlertKind.NO_DATA, kind(readings(120, age = -60)))
        assertNull(kind(emptyList()))
        assertEquals(AlertKind.NO_DATA, currentAlert(emptyList(), true, now, AlertSettings())?.kind)
    }

    @Test fun `tekrar ve susturma`() {
        fun AlertHistory.after(kind: AlertKind, minutes: Long) = allows(kind, now + Duration.ofMinutes(minutes))
        val low = AlertHistory().raised(AlertKind.LOW, now)
        assertFalse(low.after(AlertKind.LOW, 14))
        assertTrue(low.after(AlertKind.LOW, 15))
        assertFalse(low.after(AlertKind.FALLING, 5))
        // Daha önemli durum ve veri kesintisi beklemez.
        assertTrue(low.after(AlertKind.VERY_LOW, 1))
        assertTrue(low.after(AlertKind.NO_DATA, 1))
        val quiet = low.snoozed(AlertKind.LOW, now)
        assertFalse(quiet.after(AlertKind.LOW, 29))
        assertTrue(quiet.after(AlertKind.LOW, 30))
        assertTrue(quiet.after(AlertKind.VERY_LOW, 1))
        assertFalse(AlertHistory().snoozed(AlertKind.VERY_LOW, now).after(AlertKind.LOW, 14))
        assertTrue(AlertHistory().snoozed(AlertKind.NO_DATA, now).after(AlertKind.LOW, 1))
    }

    @Test fun `geç, gelecekteki, sırasız ve yinelenen ölçüm düşüyor uyarısı üretmez`() {
        val falling = readings(120, 110, 100)
        assertEquals(AlertKind.FALLING, kind(falling.shuffled(java.util.Random(1)) + falling))
        assertEquals(AlertKind.FALLING, kind(readings(120, 110, 100, age = 10)))
        assertNull(kind(readings(120, 110, 100, age = 11)))
        assertNull(kind(readings(120, 110, 100, age = -3)))
        // Geç gelen eski düşük değer, yeni ölçümün önüne geçmez.
        assertNull(kind(readings(120, 121, 122) + readings(60, age = 20)))
    }

    @Test fun `kesinti yalnız yeni ölçümle biter, sonraki kesinti hemen uyarır`() {
        assertFalse(dataIsBack(readings(120, age = 40), false, now))
        assertFalse(dataIsBack(readings(120, age = 20), false, now))
        assertFalse(dataIsBack(readings(120, age = -30), false, now))
        assertFalse(dataIsBack(readings(120), true, now))
        assertTrue(dataIsBack(readings(120), false, now))
        val muted = AlertHistory().snoozed(AlertKind.NO_DATA, now).raised(AlertKind.LOW, now)
        assertFalse(muted.allows(AlertKind.NO_DATA, now + Duration.ofMinutes(50)))
        assertTrue(muted.dataBack().allows(AlertKind.NO_DATA, now + Duration.ofMinutes(50)))
        assertFalse(muted.dataBack().allows(AlertKind.LOW, now + Duration.ofMinutes(5)))
    }

    @Test fun `aynı eski ölçüm yeniden gelince ulaşma anı değişmez`() {
        val saved = SavedSource(NightscoutLogin("https://ornek.example", null)).received(readings(120).last(), now)
        assertEquals(now.toEpochMilli(), saved.arrivedAt)
        assertEquals(saved, saved.received(readings(120).last(), now.plusSeconds(600)))
        assertEquals(saved, saved.received(readings(90, age = 9).last(), now.plusSeconds(600)))
        val ahead = saved.received(readings(300, age = -60).last(), now)
        assertEquals(110, ahead.received(readings(110).last(), now).last!!.mgdl)
    }
}
