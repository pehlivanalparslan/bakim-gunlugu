package org.bakimgunlugu.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun day(d: String) = parseDay(File("../../contract/expected/day-$d.json").readText())

class CoreTest {
    private val today = day("2026-12-23")

    @Test fun `bekleyen bolus görünür ama toplama girmez`() {
        assertEquals("14,55 ünite", formatUnits(today.summary.total))
        val row = toItems(today.events, Filter.INSULIN).map { it.row }.single { it.time == "13:50" }
        assertEquals("3 ünite istendi", row.value)
        assertEquals("Başlatıldı, teyit bekliyor. Toplama katılmadı", row.status)
    }

    @Test fun `dört filtre`() {
        assertEquals(39, toItems(today.events, Filter.ALL).size)
        assertEquals(15, toItems(today.events, Filter.GLUCOSE).size)
        assertEquals(3, toItems(today.events, Filter.MEAL).size)
        assertEquals(21, toItems(today.events, Filter.INSULIN).size)
    }

    @Test fun `kayıtsız günde toplam yoktur`() = assertNull(day("2026-12-20").summary.total)

    @Test fun `ayrıntıda eşleşen Loop kopyası ve iki ayrı zaman`() {
        val fields = detailFields(today.events.single { it.id == "pump-3100" })
        assertTrue(("Uygulama zamanı" to "23 Aralık 07:50") in fields)
        assertTrue(("Sisteme ulaştı" to "23 Aralık 07:53") in fields)
        assertTrue(fields.any { it.first == "Eşleşen kopya" && "loop-3100" in it.second })
    }

    @Test fun `olası kopya açıkça yazılır`() {
        val event = today.events.single { it.id == "pump-3103" }.copy(countedUnits = null, possibleDuplicateOf = "pump-3100")
        val row = toItems(listOf(event), Filter.INSULIN).single().row
        assertEquals("0,8 ünite bildirildi", row.value)
        assertEquals("Olası kopya. Toplama katılmadı", row.status)
        assertEquals("1 kayıt başka bir kaydın kopyası olabilir", gapText(Gap("POSSIBLE_DUPLICATE", 1)))
    }

    @Test fun `ayrı doz seçimi yalnız uygun kayıtta sunulur`() {
        val events = day("2026-12-22").events
        val dose = events.single { it.id == "elle-2001" }
        val choice = separateChoice(dose, events)!!
        assertEquals("pump-2103" to true, choice.otherId to choice.separate)
        assertNull(separateChoice(dose.copy(separateConfirmable = null), events))
        assertNull(separateChoice(events.single { it.id == "pump-2103" }, events))
        val confirmed = dose.copy(possibleDuplicateOf = null, separateFrom = "pump-2103", countedUnits = 2.0)
        assertEquals("Onayı geri al", separateChoice(confirmed, events)!!.button)
        assertEquals("Tamamlandı · Ayrı doz olarak onaylandı", toItems(listOf(confirmed), Filter.INSULIN).single().row.status)
    }

    @Test fun `gün geçişi`() {
        assertEquals("2026-12-22", addDays(today.day, -1))
        assertEquals("23 Aralık 2026, Çarşamba", formatDay(today.day))
    }

    @Test
    fun carriedSegmentShowsDateAndEstimate() {
        val event = CareEvent(
            "insulin", "a", "a", Source("pump", "Örnek pompa"), "2026-12-21T23:00:00+03:00", "2026-12-22T00:30:00+03:00",
            "verified", delivery = "basal", status = "completed", countedUnits = 0.233, carriedOver = true, splitEstimate = true,
        )
        val row = toItems(listOf(event), Filter.ALL).single().row
        assertEquals("21 Aralık 23:00", row.time)
        assertEquals("0,233 ünite bu güne düşen tahmini pay", row.value)
    }
}
