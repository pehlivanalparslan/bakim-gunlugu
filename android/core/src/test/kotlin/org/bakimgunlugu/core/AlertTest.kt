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

    private val high = AlertSettings(high = 250, highMinutes = 60)
    private fun steady(value: Int, count: Int) = IntArray(count) { value }

    @Test fun `yüksek uyarısı yalnız açıksa ve süre dolunca çalar`() {
        // 13 ölçüm: 60 dakika.
        assertNull(kind(readings(*steady(280, 13))))
        assertEquals(AlertKind.HIGH, kind(readings(*steady(280, 13)), high))
        assertNull(kind(readings(*steady(280, 6)), high))
        assertEquals(AlertKind.HIGH, kind(readings(*steady(280, 7)), high.copy(highMinutes = 30)))
        assertNull(kind(readings(*steady(250, 13)), high))
        // Arada sınıra inen ölçüm süreyi baştan başlatır.
        assertNull(kind(readings(*steady(280, 6), 240, *steady(280, 6)), high))
        // Uzun boşlukta yüksek kaldığı varsayılmaz.
        assertNull(kind(readings(*steady(280, 3), age = 60) + readings(*steady(280, 3)), high))
        // Dakikada 2 düşüyor: insülin çalışıyor.
        assertNull(kind(readings(*steady(330, 10), 320, 310, 300), high))
        assertEquals(AlertKind.NO_DATA, kind(readings(*steady(280, 13), age = 31), high))
        assertEquals(AlertKind.HIGH, kind(readings(*steady(401, 13)), high))
        val alert = currentAlert(readings(*steady(280, 13)), false, now, high)!!
        assertEquals("Şeker uzun süredir yüksek: 280 mg/dL", alert.title)
        assertTrue("En az 60 dakikadır 250 üstünde" in alert.detail)
    }

    @Test fun `beklemeden uyarma seçildiyse tek yüksek ölçüm yeter`() {
        val now = high.copy(highMinutes = 0)
        assertEquals("Şeker yüksek: 251 mg/dL", currentAlert(readings(251), false, this.now, now)!!.title)
        assertNull(kind(readings(250), now))
        assertNull(kind(readings(300, 280, 260), now))
    }

    @Test fun `hızlı değişim yalnız açıksa uyarır, düşükten çıkarken uyarmaz`() {
        val fast = AlertSettings(fast = 2)
        assertNull(kind(readings(150, 160, 170)))
        assertEquals(AlertKind.RISING, kind(readings(150, 160, 170), fast))
        assertNull(kind(readings(150, 160, 170), fast.copy(fast = 3)))
        assertEquals(AlertKind.DROPPING, kind(readings(200, 190, 180), fast))
        assertNull(kind(readings(80, 100, 120), fast))
        assertEquals(AlertKind.FALLING, kind(readings(120, 110, 100), fast))
        assertNull(kind(readings(150, 160, 170, age = 11), fast))
        val quiet = AlertHistory().raised(AlertKind.RISING, now)
        assertTrue(quiet.allows(AlertKind.LOW, now) && quiet.allows(AlertKind.HIGH, now) && quiet.allows(AlertKind.DROPPING, now))
        assertFalse(quiet.allows(AlertKind.RISING, now + Duration.ofMinutes(59)))
    }

    @Test fun `istenen geçmiş yüksek süresini kapsar`() {
        assertEquals(60, AlertSettings().historyMinutes)
        assertEquals(80, high.historyMinutes)
        assertEquals(140, high.copy(highMinutes = 120).historyMinutes)
    }

    @Test fun `yüksek ile düşük birbirini susturmaz`() {
        val quiet = AlertHistory().snoozed(AlertKind.HIGH, now)
        assertTrue(quiet.allows(AlertKind.LOW, now) && quiet.allows(AlertKind.FALLING, now) && quiet.allows(AlertKind.NO_DATA, now))
        assertFalse(quiet.allows(AlertKind.HIGH, now + Duration.ofMinutes(119)))
        assertTrue(AlertHistory().snoozed(AlertKind.VERY_LOW, now).allows(AlertKind.HIGH, now))
    }

    @Test fun `şeker verilince düşük susar, çok düşük yine çalar`() {
        val treated = AlertHistory().treated(AlertKind.LOW, now)
        assertFalse(treated.allows(AlertKind.LOW, now + Duration.ofMinutes(19)))
        assertTrue(treated.allows(AlertKind.LOW, now + Duration.ofMinutes(20)))
        assertTrue(treated.allows(AlertKind.VERY_LOW, now + Duration.ofMinutes(1)))
    }

    @Test fun `sayaç dolunca metin son ölçüme bakar`() {
        assertTrue("Hâlâ düşük: 65" in recheckText(readings(65).last(), now))
        assertTrue("Son ölçüm 90" in recheckText(readings(90).last(), now))
        assertTrue("Parmak ucundan ölçün" in recheckText(readings(90, age = 20).last(), now))
        assertTrue("Parmak ucundan ölçün" in recheckText(null, now))
        assertTrue("Hâlâ düşük" in recheckText(readings(75).last(), now, low = 80))
    }
}
