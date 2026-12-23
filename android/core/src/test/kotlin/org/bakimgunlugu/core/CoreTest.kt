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
        assertEquals(listOf(11, 1, 3, 7), Filter.entries.map { toItems(today.events, it).size })
        assertEquals(listOf(2, 1, 0, 1), Filter.entries.map { folds(today, it).size })
    }

    @Test fun `sensör ve bazal tek satırda toplanır, hiçbir kayıt kaybolmaz`() {
        val (sensor, basal) = folds(today, Filter.ALL)
        assertEquals("90–176" to "157 ölçüm, mg/dL", sensor.amount to sensor.note)
        assertEquals("9 ünite" to "14 dilim, 1 dilim toplama katılmadı", basal.amount to basal.note)
        val listed = (toItems(today.events, Filter.ALL) + sensor.items + basal.items).flatMap { it.events }.map { it.id }
        assertEquals(today.events.map { it.id }.sorted(), listed.sorted())
    }

    @Test fun `listede toplama katılmayan miktar metinle de belirtilir`() {
        fun line(id: String) = toItems(today.events, Filter.ALL).single { it.key == id }.row.line
        val lines = toItems(today.events, Filter.INSULIN).map { it.row }.associate { it.time to it.line }
        assertEquals(Line("Pompa bolusu", "3 ünite", "Teyit bekliyor", "Toplama katılmadı", false), lines["13:50"])
        assertEquals(Line("Pompa bolusu", "0,8 ünite", "Kısmen uygulandı", "2 ünite istendi"), lines["10:35"])
        assertEquals("Karbonhidrat bilinmiyor", line(today.events.single { it.type == "meal" && it.consumedCarbsG == null }.id).more)
        val conflict = today.events.single { it.id == "pump-3103" }.copy(countedUnits = null, verification = "conflict")
        assertEquals("? ünite", toItems(listOf(conflict), Filter.ALL).single().row.line.amount)
    }

    @Test fun `eksik uyarısının başlığı ve olası kopyanın miktarı`() {
        assertEquals("Toplam kısmi, üç eksik var", gapTitle(today.summary.gaps))
        val duplicates = day("2026-12-22").events.filter { it.possibleDuplicateOf != null }
        assertEquals("2 ünite toplama katılmadı. İnceleyin.", duplicateText(duplicates))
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
        val row = Item("a", listOf(event)).row
        assertEquals("21 Aralık 23:00", row.time)
        assertEquals("0,233 ünite bu güne düşen tahmini pay", row.value)
    }
}

class ReportTest {
    private val report = kotlinx.serialization.json.Json.decodeFromString(Report.serializer(), java.io.File("../../contract/expected/report-14.json").readText())

    @kotlin.test.Test fun `sözleşmedeki rapor okunur`() {
        kotlin.test.assertEquals(listOf("54 mg/dL altı", "54–69 mg/dL", "70–180 mg/dL", "181–250 mg/dL", "250 mg/dL üstü"), report.bands.map { it.limits })
        kotlin.test.assertEquals("20 Aralık: ölçüm yok", dayText(report.daily.first { it.day == "2026-12-20" }))
        kotlin.test.assertEquals("Önceki 14 güne göre 2,6 puan arttı", changeText(report))
        kotlin.test.assertEquals(null, changeText(report.copy(previous = null)))
    }

    @kotlin.test.Test fun `süre yazımı`() =
        kotlin.test.assertEquals(listOf("0 dakika", "1 saat", "21 saat 7 dakika"), listOf(0, 60, 1267).map(::formatDuration))

    @kotlin.test.Test fun `gönderilen ölçümün biçimi`() {
        val upload = GlucoseUpload.of("Dexcom", listOf(GlucoseReading(java.time.Instant.parse("2026-12-23T10:00:00.123Z"), 120, null)))
        kotlin.test.assertEquals("""{"source":"Dexcom","readings":[{"at":"2026-12-23T10:00:00Z","mgDl":120}]}""",
            kotlinx.serialization.json.Json.encodeToString(GlucoseUpload.serializer(), upload))
    }
}
