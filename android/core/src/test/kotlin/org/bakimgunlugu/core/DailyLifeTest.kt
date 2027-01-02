package org.bakimgunlugu.core

import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class DailyLifeTest {
    private val view = parseCare(File("../../contract/expected/care.json").readText())
    private val now = Instant.parse("2026-12-23T11:00:00Z")
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun `sözleşmedeki yerleri, raporları ve özeti okur`() {
        assertTrue(view.supplies.mapNotNull { it.place }.all(carePlaces::containsKey))
        assertTrue(view.card.card!!.contacts.mapNotNull { it.role }.all(contactRoles::containsKey))
        assertTrue(view.stocks.first { it.item == "sensor" }.note!!.startsWith("Tahmin yapılamıyor"))
        assertEquals(1, view.trips.single().items.first { it.code == "set" }.inBag)
        val sleep = json.decodeFromString(SleepReport.serializer(), File("../../contract/expected/sleep-report-7.json").readText())
        assertEquals("Hedefte %100, altında %0, üstünde %0", sleep.groups.first().text)
        assertEquals("Ölçüm yok", sleep.groups.first().copy(averageMgDl = null).text)
        val visit = json.decodeFromString(VisitSummary.serializer(), File("../../contract/expected/visit-summary-14.json").readText())
        assertTrue("1. Yüzme günlerinde bazalı azaltalım mı?" in visit.shareText)
        assertFalse("ÇÖZGER" in visit.shareText)
        val meals = json.decodeFromString(MealOutcomes.serializer(), File("../../contract/expected/meals-7.json").readText())
        assertEquals("ortanca +60 mg/dL", meals.similar[1].rise)
        assertEquals("veri yetersiz", meals.similar[1].copy(medianRiseMgDl = null).rise)
    }

    @Test fun `uyku gece yarısını aşar, gelecekte bitemez`() {
        val draft = CareDraft.new(CareKind.SLEEP, view, now).copy(date = "2026-12-22", time = "23:30", until = "07:00")
        assertEquals(CareRecord("sleep", "2026-12-22T23:30:00+03:00", minutes = 450), draft.toRecord(now))
        assertFailsWith<InvalidEntry> { draft.copy(date = "2026-12-23", time = "13:00", until = "15:00").toRecord(now) }
        assertFailsWith<InvalidEntry> { draft.copy(until = "23:30").toRecord(now) }
        assertEquals("07:00", CareDraft.of(draft.toRecord(now).copy(id = "a"), view).until)
    }

    @Test fun `not seçilmedikçe paylaşılmaz, seyahat işaretleri korunur`() {
        assertNull(CareDraft.new(CareKind.NOTE, view, now).copy(text = "Zor gün").toRecord(now).share)
        val trip = view.records.first { it.kind == "trip" }
        assertEquals(trip.done, CareDraft.of(trip, view).copy(name = "Kamp").toRecord(now).done)
        assertFailsWith<InvalidEntry> { CareDraft.of(trip, view).copy(endsOn = "2027-01-01").toRecord(now) }
        // Plan düzeltmede korunur; ülke yazısı değişince seçim düşer ve kaydedilmez.
        val draft = CareDraft.of(trip, view)
        assertEquals(trip.plan, draft.toRecord(now).plan)
        assertEquals("Avusturya", draft.countryText)
        assertFailsWith<InvalidEntry> { draft.withCountryText("Avus").toRecord(now) }
        assertEquals(TripPlan(flight = true), draft.withCountryText("").copy(insulin = "").toRecord(now).plan)
        assertFailsWith<InvalidEntry> { draft.copy(insulin = "çok").toRecord(now) }
    }

    @Test fun `ülke Türkçe harf aranmadan bulunur, eski sunucunun seyahati okunur`() {
        val all = listOf("Çin", "Hindiçin", "İtalya").map { Country(it, it, emptyList()) }
        assertEquals(listOf("Çin", "Hindiçin"), all.search("cin").map { it.name })
        assertEquals(listOf("İtalya"), all.search("ital").map { it.name })
        assertEquals(emptyList(), all.search(" "))
        val old = Json.decodeFromString<Trip>("""{"recordId":"a","name":"Gezi","startsOn":"2027-01-01","endsOn":"2027-01-02","days":2,"items":[{"code":"set","text":"Set","done":true}]}""")
        assertEquals(1 to 1, old.doneCount to old.size)
    }

    @Test fun `telefondaki kart süreyle açılır ve dolan planı kendisi söyler`() {
        val card = OfflineCard("a", "2026-12-23T14:00:00+03:00", view.card)
        assertTrue(card.canOpen(now))
        assertTrue(card.canOpen(Instant.parse("2027-01-06T10:59:59Z")))
        assertFalse(card.canOpen(Instant.parse("2027-01-06T11:00:00Z")))
        assertFalse(card.copy(card = view.card.copy(offlineUntil = null)).canOpen(now))
        val ends = card.copy(card = view.card.copy(card = view.card.card!!.copy(validUntil = "2026-12-24")))
        assertEquals("ok", ends.status(now))
        assertEquals("expired", ends.status(Instant.parse("2026-12-24T21:00:00Z")))
        assertTrue(card.clockWrong(now.minusSeconds(3600)))
    }

    @Test fun `deneme yalnız kilitli telefonda duyulunca geçer ve değişiklikte yinelenir`() {
        val passed = AlertTrial(now.toEpochMilli(), "A", "Hoparlör", now.toEpochMilli() + 15_000, locked = true, heard = Heard.SOUND)
        fun state(test: AlertTrial?, system: String = "A", output: String = "Hoparlör", after: Duration = Duration.ofMinutes(1)) =
            alertTestResult(test, system, output, now + after).state
        assertEquals(TestState.PASSED, state(passed))
        assertEquals(TestState.NEVER, state(null))
        assertEquals(TestState.WAITING, state(passed.copy(shownAt = null, heard = null)))
        // Hiç gelmeyen deneme, yanıt verilmiş olsa bile geçmez.
        assertEquals(TestState.FAILED, state(passed.copy(shownAt = null), after = Duration.ofMinutes(6)))
        assertEquals(TestState.ASK, state(passed.copy(heard = null), after = Duration.ofDays(2)))
        assertEquals(TestState.REPEAT, state(passed.copy(locked = false)))
        assertEquals(TestState.REPEAT, state(passed, system = "B"))
        assertEquals(TestState.REPEAT, state(passed, output = "Kulaklık"))
        assertEquals(TestState.REPEAT, state(passed, after = Duration.ofDays(30)))
        assertEquals(TestState.REPEAT, state(passed, after = Duration.ofMinutes(-10)))
        for (heard in Heard.entries - Heard.SOUND) assertTrue(state(passed.copy(heard = heard)) != TestState.PASSED)
    }
}
