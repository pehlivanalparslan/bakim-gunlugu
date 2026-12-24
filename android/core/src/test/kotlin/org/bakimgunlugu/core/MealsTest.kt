package org.bakimgunlugu.core

import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class MealsTest {
    private val sample = Json.decodeFromString(MealOutcomes.serializer(), File("../../contract/expected/meals-7.json").readText())

    @Test fun `sözleşmedeki öğünler okunur, hesaplanamayan sıralamaya girmez`() {
        assertEquals("ongoing", sample.meals.first().state)
        assertEquals(null, sample.meals.first().riseMgDl)
        assertEquals("Lahmacun ve ayran", sample.highestFirst.first().name)
        assertEquals(sample.meals.count { it.riseMgDl != null }, sample.highestFirst.size)
    }

    @Test fun `bolus zamanının yazımı`() = assertEquals(
        listOf("Bolus 4,5 ünite, yemekten 10 dakika önce", "Bolus 1 ünite, yemekle birlikte", "Bolus 3 ünite, yemekten 12 dakika sonra"),
        listOf(MealBolus(4.5, 10), MealBolus(1.0, 0), MealBolus(3.0, -12)).map(::bolusText))

    @Test fun `uzun boşlukta çizgi kesilir`() =
        assertEquals(listOf(2, 1), mealRuns(listOf(MealPoint(0, 100), MealPoint(30, 110), MealPoint(61, 120))).map { it.size })

    @Test fun `zamanı gelen hatırlatma kalanlardan ayrılır`() {
        val list = SavedReminders("a", listOf(Reminder("x", "2026-12-24T10:00:00+03:00", "X", ""), Reminder("y", "2026-12-25T10:00:00+03:00", "Y", "")))
        val (due, rest) = list.due(Instant.parse("2026-12-24T07:00:00Z"))
        assertEquals(listOf("x"), due.map { it.id })
        assertEquals(Instant.parse("2026-12-25T07:00:00Z"), rest.next)
    }
}
