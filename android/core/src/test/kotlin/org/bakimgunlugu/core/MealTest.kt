package org.bakimgunlugu.core

import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class MealTest {
    private val foods = Json { ignoreUnknownKeys = true }.decodeFromString<List<Food>>(File("../../contract/foods.json").readText())
    private val table = FoodTable(PhotoService.TEST, 0.15, 0.35, foods)
    private fun food(id: String) = foods.first { it.id == id }
    private val rice = FoodPick.of(PhotoItem("pilav", "Pirinç pilavı", 200.0, 28.0, 0.3), table, test = true)

    @Test fun `aralık miktarın nasıl belirlendiğine bağlıdır`() {
        assertEquals("36–76", listOf(rice).total(table)!!.range)
        assertEquals("48–64", listOf(rice.with(AmountUnit.Weighed)).total(table)!!.range)
        val breakfast = listOf(FoodPick.of(food("ekmek")).copy(amount = "2"), FoodPick.of(food("elma")))
        assertEquals("35–56", breakfast.total(table)!!.range)
        assertNull((breakfast + rice.copy(amount = "çok")).total(table))
        assertNull(emptyList<FoodPick>().total(table))
    }

    @Test fun `birim değişince yanlış miktar kalmaz`() {
        val portion = rice.with(AmountUnit.Of(rice.portions[1]))
        assertEquals("1", portion.amount)
        assertEquals("", portion.with(AmountUnit.Weighed).amount)
        assertEquals("200", rice.with(AmountUnit.Weighed).amount)
        assertTrue(portion.test)
    }

    @Test fun `arama Türkçe harf yazılmadan da bulur`() {
        assertEquals("pilav", table.search("PIRINC").first().id)
        assertEquals("elma", table.search("elma").first().id)
        assertEquals(emptyList(), table.search(" "))
        assertEquals("ispanak", table.search("ıspanak").first().id)
        assertEquals("mercimek-corbasi", table.search("corba mercimek").first().id)
        assertTrue(table.search("ekmek").any { it.id == "cavdar-ekmek" })
    }

    @Test fun `liste başlıklara ayrılır, sık yenen öğünlerin yiyecekleri öne çıkar`() {
        assertEquals("Ekmek ve hamur işi", table.groups.first())
        assertTrue(foods.all { it.group != null })
        assertEquals("1 dilim (25 g): 13 g karbonhidrat", food("ekmek").hint)
        // Adında virgül olan yiyecek de tanınır, başka yiyeceğin adının parçası sayılmaz.
        val meals = listOf("Makarna, sade, Yoğurt", "yoğurt, Elma, Tavuk", "Kahvaltı").map { FrequentMeal(it, times = 2) }
        assertEquals(listOf("makarna", "yogurt", "elma"), table.eatenIn(meals).map { it.id })
        assertEquals(9, table.staples(listOf(food("elma"))).size)
    }

    @Test fun `aynı yiyecek yeniden eklenince miktar artar, düğmeler sıfıra inmez`() {
        val bread = FoodPick.of(food("ekmek"))
        val picks = listOf(rice).put(bread).put(bread.copy(amount = "1,5"))
        assertEquals(listOf("200 g", "2,5 dilim (62,5 g)"), picks.map { it.summary })
        assertEquals(3, picks.put(FoodPick.of(food("pilav"))).size)
        val half = bread.stepped(false)!!
        assertEquals("0,5", half.amount)
        assertNull(half.stepped(false))
        assertEquals("210", rice.stepped(true)!!.amount)
    }

    @Test fun `forma yazar, yazılmış öğün adını değiştirmez`() {
        val draft = EntryDraft.new("2026-12-23", Instant.parse("2026-12-23T11:00:00Z"))
        val filled = draft.with(listOf(rice), listOf(rice).total(table)!!)
        assertEquals("56" to "Pirinç pilavı", filled.carbs to filled.mealName)
        assertTrue(filled.testEstimate)
        assertEquals("Öğle", draft.copy(mealName = "Öğle").with(listOf(rice), listOf(rice).total(table)!!).mealName)
        // Seçim düzeltilince tahminin yazdığı ad da değişir.
        val apple = listOf(FoodPick.of(food("elma")))
        assertEquals("Elma" to apple, filled.with(apple, apple.total(table)!!).let { it.mealName to it.picks })
    }
}
