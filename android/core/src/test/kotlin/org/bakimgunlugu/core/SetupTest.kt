package org.bakimgunlugu.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SetupTest {
    private val now = Instant.parse("2026-12-27T09:00:00Z")
    private fun reading(minutes: Long) = GlucoseReading(now.minusSeconds(minutes * 60), 120, Trend.FLAT)

    private fun log(minutes: Long) = InsulinLog(emptyList(), emptyList(), incomplete = false, now.minusSeconds(86_400), now.minusSeconds(minutes * 60))

    @Test fun `rehber adımları sırayla`() {
        assertEquals(5, GuideStep.count)
        assertEquals(listOf(null, 1, 2, 3, 4, 5, null), GuideStep.entries.map { it.number })
        assertEquals(GuideStep.DONE, GuideStep.DONE.next)
        assertEquals(null, GuideStep.WELCOME.previous)
        assertEquals(GuideStep.SENSOR, GuideStep.PUMP.previous)
    }

    @Test fun `sensörün durumu ne yapılacağını söyler`() {
        fun line(vendor: Vendor?, last: GlucoseReading? = null, loaded: Boolean = true, error: SourceError? = null) = sensorLine(vendor, last, loaded, error, now)
        assertEquals(SetupLine.State.MISSING, line(null).state)
        assertEquals(SetupLine(SetupLine.State.WORKING, "Çalışıyor. Son ölçüm 3 dakika önce."), line(Vendor.DEXCOM, reading(3)))
        assertEquals(SetupLine.State.PROBLEM, line(Vendor.DEXCOM, reading(40)).state)
        assertEquals(SetupLine.State.WORKING, line(Vendor.DEXCOM, loaded = false).state)
        // Dexcom'da en sık neden: Paylaşım kapalıdır.
        assertTrue(line(Vendor.DEXCOM).text.contains("Paylaşım"))
        // Eski ölçüm dururken giriş reddedildiyse önce giriş gerekir.
        assertEquals(SetupLine(SetupLine.State.PROBLEM, SourceError.BAD_LOGIN.text(Vendor.DEXCOM)), line(Vendor.DEXCOM, reading(3), error = SourceError.BAD_LOGIN))
    }

    @Test fun `pompa yalnız okunabiliyorsa bağlı görünür`() {
        assertEquals(SetupLine.State.MISSING, pumpLine(null, null, null, null, now).state)
        assertEquals(SetupLine(SetupLine.State.WORKING, "Dozlar Nightscout üzerinden geliyor. Son okuma 2 dakika önce."), pumpLine(Vendor.NIGHTSCOUT, log(2), now.minusSeconds(120), null, now))
        // Glooko gibi geç gelen kaynakta okuma yeni olsa da son dozlar bilinmez.
        assertTrue(pumpLine(Vendor.GLOOKO, log(40), now, null, now).run { state == SetupLine.State.PROBLEM && "Sonraki dozlar bilinmiyor" in text })
        assertEquals(SetupLine.State.PROBLEM, pumpLine(Vendor.NIGHTSCOUT, log(0), now, SourceError.OFFLINE, now).state)
    }

    @Test fun `kalem seçilince eksik görünmez, bağlı pompa kendi durumunu gösterir`() {
        assertEquals(SetupLine(SetupLine.State.WORKING, "Elle giriş. Dozlarınızı günlükte \"+\" düğmesiyle yazın."), pumpLine(null, null, null, null, now, pen = true))
        assertEquals(pumpLine(Vendor.NIGHTSCOUT, log(2), now, null, now), pumpLine(Vendor.NIGHTSCOUT, log(2), now, null, now, pen = true))
        assertEquals(SetupLine.State.PROBLEM, pumpLine(Vendor.GLOOKO, null, null, SourceError.OFFLINE, now, pen = true).state)
    }

    @Test fun `özet uyarının kapalı olduğunu yazar`() {
        assertEquals(SetupLine(SetupLine.State.MISSING, "Kapalı. Şeker düşünce bildirim gelmez."), alertLine(on = false, allowed = true, sensor = true))
        assertEquals(SetupLine.State.PROBLEM, alertLine(on = true, allowed = false, sensor = true).state)
        assertEquals(SetupLine(SetupLine.State.WORKING, "Açık. Şeker düşünce bildirim gelir."), alertLine(on = true, allowed = true, sensor = true))
        assertEquals("Açık. Sensörü bağlayınca çalışır.", alertLine(on = true, allowed = true, sensor = false).text)
    }

    @Test fun `eksikler bilerek geçileni saymaz`() {
        val missing = SetupLine(SetupLine.State.MISSING, "")
        val broken = SetupLine(SetupLine.State.PROBLEM, "")
        assertEquals(1, setupGaps(false, missing, diarySkipped = false).size)
        assertEquals(0, setupGaps(false, missing, diarySkipped = true).size)
        // Bağlı günlük bozulursa, önceden geçilmiş olması gizlemez.
        assertEquals(1, setupGaps(false, broken, diarySkipped = true).size)
        assertEquals(2, setupGaps(true, missing, diarySkipped = false).size)
    }
}
