package org.bakimgunlugu.core

import java.io.File
import java.time.OffsetDateTime
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class RecipeTest {
    private val recipes = Json.decodeFromString<List<Recipe>>(File("../../contract/expected/recipes.json").readText())
    private val apple = recipes.first { it.id == "fistik-ezmeli-elma" }

    @Test fun `porsiyon sayısı malzemeyi değiştirir, porsiyonun karbonhidratını değiştirmez`() {
        val first = apple.ingredients.first()
        assertEquals(17, apple.carbs.carbs.roundToInt())
        assertEquals("${first.carbs.roundToInt()} g karbonhidrat", apple.carbs(first, apple.servings))
        assertTrue(apple.amount(first, apple.servings * 2).endsWith("${(first.grams * 2).roundToInt()} g"))
        assertEquals(listOf("¼", "½", "1", "1½", "2¾", "12"), listOf(0.05, 0.5, 1.0, 1.5, 2.74, 12.4).map(::quarters))
    }

    @Test fun `süzgeçler yazdığını tutar`() {
        RecipeMeal.entries.forEach { meal ->
            assertTrue(recipes.of(meal, RecipeFilter.LOW_CARB).all { it.carbs.carbs.roundToInt() <= 20 })
            assertTrue(recipes.of(meal, RecipeFilter.QUICK).all { it.minutes <= 30 })
            assertTrue(recipes.of(meal, RecipeFilter.NO_GLUTEN).none { "Gluten" in it.allergens.orEmpty() })
        }
        assertEquals(recipes.size, RecipeMeal.entries.sumOf { recipes.of(it, null).size })
    }

    @Test fun `öneri Türkiye saatine uyar`() {
        fun at(time: String) = recipes.suggestion(OffsetDateTime.parse("2026-12-23T$time:00+03:00").toInstant())?.meal
        assertEquals(listOf(RecipeMeal.BREAKFAST, RecipeMeal.LUNCH, RecipeMeal.SNACK, RecipeMeal.DINNER, RecipeMeal.SNACK),
            listOf("07:00", "12:00", "16:00", "18:30", "23:00").map(::at))
    }

    @Test fun `tarif öğüne yalnız porsiyonla girer`() {
        val pick = FoodPick.of(apple)
        val estimate = pick.estimate(FoodTable(PhotoService.NONE, 0.15, 0.35, emptyList()))!!
        assertEquals(apple.carbs.carbs, estimate.carbs, 0.001)
        assertEquals(apple.carbs.range, estimate.range)
        assertTrue(AmountUnit.Weighed !in pick.units)
        // Pişen yemeğin ağırlığı bilinmez, gram yazılmaz.
        assertEquals("1 porsiyon", pick.summary)
        assertEquals("porsiyon", pick.label(pick.unit))
    }
}
