package org.bakimgunlugu.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class EntryDraftTest {
    private val now = Instant.parse("2026-12-23T21:30:00Z")

    @Test fun `gün Türkiye saatine göredir, geçmiş günün saati tahmin edilmez`() {
        assertEquals("00:30", EntryDraft.new("2026-12-24", now).time)
        assertNull(EntryDraft.new("2026-12-23", now).time)
        assertFailsWith<InvalidEntry> { EntryDraft.new("2026-12-23", now).copy(mealName = "Elma").toEntry(now) }
    }

    @Test fun `yazılanlar kayda çevrilir`() {
        val draft = EntryDraft.new("2026-12-24", now)
        assertEquals(Entry("meal", "2026-12-24T00:30:00+03:00", mealName = "Elma", carbsG = 12.5), draft.copy(mealName = " Elma ", carbs = "12,5").toEntry(now))
        assertNull(draft.copy(mealName = "Elma").toEntry(now).carbsG)
        // Başka türün alanına yazılan gönderilmez.
        assertEquals(Entry("insulin", "2026-12-24T00:30:00+03:00", units = 2.0), draft.copy(type = EntryType.INSULIN, mealName = "Elma", units = "2").toEntry(now))
        assertFailsWith<InvalidEntry> { draft.toEntry(now) }
        listOf("", "iki", "-1", "1,2,3", "1e3").forEach { assertFailsWith<InvalidEntry>(it) { draft.copy(type = EntryType.INSULIN, units = it).toEntry(now) } }
        assertFailsWith<InvalidEntry> { draft.copy(mealName = "Elma", time = "00:31").toEntry(now) }
    }

    @Test fun `kayıt düzeltme formuna olduğu gibi gelir`() {
        val event = CareEvent("insulin", "a", "a", Source("manual", "Elle giriş"), "2026-12-23T21:15:00Z", "2026-12-23T21:15:00Z", "verified", deliveredUnits = 2.5)
        val draft = EntryDraft.of(event)
        assertEquals(EntryDraft("a", true, EntryType.INSULIN, "2026-12-24", "00:15", units = "2,5"), draft)
    }

    @Test fun `uzun etkili doz türüyle gönderilir ve düzeltirken korunur`() {
        val draft = EntryDraft.new("2026-12-24", now).copy(type = EntryType.INSULIN, units = "14", longActing = true)
        assertEquals(Entry("insulin", "2026-12-24T00:30:00+03:00", units = 14.0, delivery = "longActing"), draft.toEntry(now))
        val event = CareEvent("insulin", "a", "a", Source("manual", "Elle giriş"), "2026-12-23T21:15:00Z", "2026-12-23T21:15:00Z", "verified",
            delivery = "longActing", status = "completed", deliveredUnits = 14.0, countedUnits = 14.0)
        assertEquals(true, EntryDraft.of(event).longActing)
        assertEquals("Uzun etkili insülin", Item("a", listOf(event)).row.title)
        assertEquals(1, toItems(listOf(event), Filter.INSULIN).size)
    }

    @Test fun `saat beşer dakika kayar, gece yarısını geçer, geleceğe geçmez`() {
        assertEquals("2026-12-23" to "23:58", shiftTime("2026-12-24", "00:03", -5, now))
        assertEquals("2026-12-24" to "00:30", shiftTime("2026-12-24", "00:25", 5, now))
        assertNull(shiftTime("2026-12-24", "00:26", 5, now))
    }

    @Test fun `sık yenen öğün adı ve son miktarı doldurur, bilinmeyen miktar sıfır olmaz`() {
        val meals = kotlinx.serialization.json.Json.decodeFromString<List<FrequentMeal>>(java.io.File("../../contract/expected/frequent-meals.json").readText())
        val draft = EntryDraft.new("2026-12-24", now)
        assertEquals("Okul yemeği: makarna ve yoğurt" to "55", draft.with(meals.first()).let { it.mealName to it.carbs })
        assertNull(draft.copy(carbs = "10").with(FrequentMeal("Simit", null, 2)).toEntry(now).carbsG)
    }

    @Test fun `günün özeti bilinmeyen miktarı en az diye yazar`() {
        val day = parseDay(java.io.File("../../contract/expected/day-2026-12-23.json").readText()).overview!!
        assertEquals("en az 105", day.carbs)
        assertEquals("105", day.copy(mealsWithoutCarbs = 0).carbs)
        assertNull(day.copy(carbsG = null).carbs)
    }
}
