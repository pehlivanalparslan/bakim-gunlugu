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
}
