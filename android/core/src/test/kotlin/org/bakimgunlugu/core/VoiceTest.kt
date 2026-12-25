package org.bakimgunlugu.core

import java.io.File
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.double

class VoiceTest {
    private val now = Instant.parse("2026-12-23T11:00:00Z")

    private fun wire(name: String) = Regex("_(.)").replace(name.lowercase()) { it.groupValues[1].uppercase() }
    private fun shown(command: Command): Map<String, Any?> = when (command) {
        is Command.Entry -> mapOf(
            "kind" to "entry", "type" to command.type.wireName, "amount" to command.amount, "delivery" to command.longActing?.let { if (it) "longActing" else "bolus" }, "name" to command.name,
            "minutesAgo" to command.minutesAgo?.toDouble(), "time" to command.time, "unsure" to command.unsure.map { wire(it.name) }.ifEmpty { null },
        ).filterValues { it != null }
        is Command.Add -> mapOf("kind" to "add", "what" to command.what)
        is Command.Ask -> mapOf("kind" to "ask", "what" to wire(command.what.name))
        is Command.Go -> mapOf("kind" to "go", "to" to wire(command.to.name))
        is Command.Refused -> mapOf("kind" to "refused", "why" to wire(command.why.name))
        Command.Help -> mapOf("kind" to "help")
        Command.Unknown -> mapOf("kind" to "unknown")
    }

    private fun value(json: JsonElement): Any = when {
        json is JsonArray -> json.map { it.jsonPrimitive.content }
        json.jsonPrimitive.isString -> json.jsonPrimitive.content
        else -> json.jsonPrimitive.double
    }

    @AfterTest
    fun turkish() = Language.use("tr")

    @Test
    fun `ortak örneklerin hepsi web'deki gibi anlaşılır`() = same("voice-cases.json")

    @Test
    fun `İngilizce örneklerin hepsi web'deki gibi anlaşılır`() {
        Language.use("en")
        same("voice-cases-en.json")
    }

    private fun same(file: String) {
        val cases = Json.parseToJsonElement(File("../../contract/$file").readText()).jsonArray.map { it.jsonObject }
        assert(cases.size > 100)
        fun line(text: String, result: Map<String, Any?>) = "$text → ${result.toSortedMap()}"
        assertEquals(
            cases.joinToString("\n") { case: JsonObject -> line(value(case.getValue("text")) as String, (case - "text").mapValues { value(it.value) }) },
            cases.joinToString("\n") { case -> value(case.getValue("text")).let { line(it as String, shown(understand(it))) } },
        )
    }

    private fun draft(text: String) = EntryDraft.new("2026-12-22", now).copy(carbs = "80", units = "9").fill(understand(text) as Command.Entry, now)

    @Test
    fun `söylenen kayıt formu doldurur, eski yazılanlar kalmaz`() {
        val insulin = draft("20 dakika önce 4 buçuk ünite yaptım")
        assertEquals(listOf(EntryType.INSULIN, "2026-12-23", "13:40", "4,5", "", ""), listOf(insulin.type, insulin.date, insulin.time, insulin.units, insulin.carbs, insulin.glucose))
        val vague = draft("saat 8'de 3 ünite yaptım")
        assertEquals(listOf("3", null), listOf(vague.units, vague.time))
        // Formda önceden seçili kalan tür söylenen doza geçmez.
        fun longActing(before: Boolean, text: String) = EntryDraft.new("2026-12-22", now).copy(longActing = before).fill(understand(text) as Command.Entry, now).longActing
        assertEquals(listOf(false, false, true), listOf(longActing(true, "4 ünite yaptım"), longActing(true, "Novorapid 4 ünite"), longActing(false, "Lantus 14 ünite")))
        assertNull(draft("saat 23:30'da 3 ünite yaptım").time)
        assertEquals("2026-12-22", draft("15 saat önce 3 ünite yaptım").date)
    }

    @Test
    fun `anlaşılan her zaman kaydedilmediğiyle birlikte söylenir`() {
        fun read(text: String) = readBack(understand(text) as Command.Entry, now)
        assertEquals("Anlaşılan: Hızlı etkili insülin, 4 ünite, saat 14:00. Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin. Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.", read("4 ünite yaptım"))
        assertEquals("Anlaşılan: Uzun etkili insülin, 14 ünite, saat 14:00. Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.", read("Lantus 14 ünite"))
        assertEquals("Anlaşılan: Öğün, 200 gram pilav, saat 14:00. Söylenen gram yiyeceğin ağırlığı olabilir, karbonhidrat boş bırakıldı. Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.", read("200 gram pilav yedim"))
        assertEquals("Anlaşılan: Hızlı etkili insülin, 3 ünite. Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin. Söylenen saat henüz gelmedi, boş bırakıldı. Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.", read("saat 23:30'da 3 ünite yaptım"))
    }

    @Test
    fun `yanıtlar günlükteki değeri saatiyle söyler`() {
        val view = parseDay(File("../../contract/expected/day-2026-12-23.json").readText())
        assertEquals("Son şeker 176 mg/dL, sensör, saat 13:55, 5 dakika önce.", answer(Asked.GLUCOSE, view))
        assertEquals("Son şeker 176 mg/dL, sensör, saat 13:55, 25 dakika önce. Güncel değil.", answer(Asked.GLUCOSE, view.copy(now = "2026-12-23T14:20:00+03:00")))
        assertEquals("Bugün 3 öğün kaydı var. Yazılan karbonhidrat 105 gram. 1 öğünün miktarı yazılmadı.", answer(Asked.CARBS, view))
        assert(answer(Asked.INSULIN, view).contains("Bugünkü teyitli insülin 14,55 ünite. Toplamda eksik var; ayrıntısı günlükte."))
        val hidden = view.copy(hidden = listOf("glucose", "insulin", "meals"))
        listOf(Asked.GLUCOSE, Asked.INSULIN, Asked.CARBS).forEach { assertEquals("Bu bilgi sizinle paylaşılmadı.", answer(it, hidden)) }
        assertEquals("Bugün şeker ölçümü yok.", answer(Asked.GLUCOSE, view.copy(events = emptyList())))
    }
}
