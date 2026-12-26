package org.bakimgunlugu.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class LabelTest {
    @Test
    fun `ortak etiketler web'deki gibi okunur`() {
        val cases = Json.parseToJsonElement(File("../../contract/label-cases.json").readText()).jsonArray.map { it.jsonObject }
        assertTrue(cases.size > 30)
        val lines = cases.map { case ->
            val words = case.getValue("words").jsonArray.map { it.jsonArray }.map { w ->
                val (x0, y0, x1, y1, h) = w.drop(1).map { it.jsonPrimitive.double }
                LabelWord(w[0].jsonPrimitive.content, x0, y0, x1, y1, h)
            }
            val note = case.getValue("note").jsonPrimitive.content
            val wanted = case.getValue("expected").takeIf { it !is JsonNull }?.jsonObject?.mapValues { (key, value) ->
                if (key == "doubts") value.jsonArray.map { it.jsonPrimitive.content } else value.jsonPrimitive.doubleOrNull ?: value.jsonPrimitive.content
            }?.filterValues { it != emptyList<String>() }
            val read = readLabel(words)?.let { r ->
                mapOf("per100" to r.carbs.per100?.value, "portion" to r.carbs.portion?.value, "loose" to r.carbs.loose?.value, "weight" to r.portion, "measure" to r.measure.wireName,
                    "doubts" to LabelDraft().filled(r).doubts(r).map { it.name.lowercase() }.ifEmpty { null }).filterValues { it != null }
            }
            "$note → ${wanted?.toSortedMap()}" to "$note → ${read?.toSortedMap()}"
        }
        assertEquals(lines.joinToString("\n") { it.first }, lines.joinToString("\n") { it.second })
    }

    @Test
    fun `porsiyon değeri 100 grama çevrilir`() {
        assertEquals(60.0, LabelDraft("Bisküvi", "15", Basis.PORTION, "25").per100)
        assertEquals(OwnFood("Bisküvi", 33.33, 30.0, FoodUnit.G), LabelDraft(" Bisküvi ", "10", Basis.PORTION, "30").toFood())
        assertNull(LabelDraft("Bisküvi", "15", Basis.PORTION).per100)
        assertNull(LabelDraft("Bisküvi", "15").per100)
        assertNull(LabelDraft("Bisküvi", "621", Basis.PER100).per100)
        assertEquals(130.0, LabelDraft("Şurup", "130", Basis.PER100, measure = FoodUnit.ML).per100)
    }

    @Test
    fun `eksik etiket neden eklenemediğini söyler`() {
        fun why(draft: LabelDraft) = assertFailsWith<InvalidEntry> { draft.toFood() }.message!!
        assertTrue("adını" in why(LabelDraft(carbs = "10", basis = Basis.PER100)))
        assertTrue("100 g için mi" in why(LabelDraft("Süt", "10")))
        assertTrue("kaç g" in why(LabelDraft("Süt", "10", Basis.PORTION)))
        assertTrue("olanaksız" in why(LabelDraft("Süt", "621", Basis.PER100)))
    }

    @Test
    fun `porsiyonu yazmayan besin tartılarak eklenir ve aynı adlı eskisinin yerine geçer`() {
        fun food(id: String, name: String) = Food(id, name, 10.0, 0.2, emptyList(), FoodUnit.ML, own = true)
        val table = FoodTable(PhotoService.NONE, 0.15, 0.35, listOf(food("1", "İçecek"))).with(food("2", "içecek"))
        assertEquals(listOf("2"), table.own.map { it.id })
        assertEquals(emptyList(), table.without("2").own)
        val pick = FoodPick.of(table.own.first())
        assertEquals("" to AmountUnit.Weighed, pick.amount to pick.unit)
        assertEquals(20.0, pick.copy(amount = "200").estimate(table)!!.carbs)
    }
}
