package org.bakimgunlugu.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HealthTest {
    private val view = parseHealth(File("../../contract/expected/health.json").readText())
    private fun kind(code: String) = view.measureTypes.first { it.code == code }

    @Test fun `sözleşmedeki görünümü okur ve yazar`() {
        assertEquals(listOf("16 gün kaldı", "50 gün kaldı", null, "Geçerli"), view.documents.map(::validityText))
        assertEquals("Bugün doluyor", validityText(view.documents[0].copy(daysLeft = 0)))
        fun text(type: String) = view.series.first { it.type == type }.let { amountText(it.values[0], it.unit) to seriesText(it) }
        assertEquals("%7,2" to "14.09.2026\nönceki %7,6 (10.06.2026)", text("hba1c"))
        assertEquals("102/64 mmHg" to "14.09.2026", text("bloodPressure"))
        assertEquals("23.12.2026\n7 günlük ortalama 9300 adım", text("steps").second)
        assertEquals("Rapordaki aralık 20–50", limitsText(view.series.first { it.type == "vitaminD" }.values[0]))
        // Sunucunun gönderdiği her grubun ekranda bir adı olmalı.
        assertEquals(measureGroups.keys, view.measureTypes.map { it.group }.toSet())
    }

    @Test fun `belge taslağı boş alanları göndermez ve sınırları söyler`() {
        val draft = DocumentDraft.of(view.documents.first { it.type == "cozger" }, view)
        // Ad, türün adıyla aynıysa ayrıca gönderilmez.
        assertEquals(DocumentInput("cozger", null, "2025-02-12", "2027-02-11", "Örnek Devlet Hastanesi"), draft.toInput())
        assertFailsWith<InvalidEntry> { draft.copy(validUntil = "2025-02-11").toInput() }
        val kind = view.documentTypes.first { it.code == "cozger" }
        assertEquals(listOf(null to "90 gün önce (önerilen)", 7 to "7 gün önce", 14 to "14 gün önce", 30 to "30 gün önce", 45 to "45 gün önce", 60 to "60 gün önce", 120 to "120 gün önce", 180 to "180 gün önce"), noticeOptions(kind, 45))
        assertEquals(null to "Hatırlatma yok", noticeOptions(view.documentTypes.first { it.code == "labResult" }, null).first())
        assertEquals(180, DocumentDraft.of(view.documents.first { it.type == "cozger" }.copy(noticeDays = 180), view).toInput().noticeDays)
        fun files(count: Int, bytes: Int = 1) = List(count) { NewFile("$it.pdf", PDF, ByteArray(bytes)) }
        assertEquals(10, draft.with(files(10)).added.size)
        assertFailsWith<InvalidEntry> { draft.with(files(10)).with(files(1)) }
        assertFailsWith<InvalidEntry> { draft.with(files(1, MAX_FILE_BYTES + 1)) }
        assertFailsWith<InvalidEntry> { draft.with(files(3, MAX_FILE_BYTES)) }
        val waiting = draft.with(files(2))
        assertEquals(waiting.added[0].id, waiting.uploaded(waiting.added[0]).stored.single().id)
    }

    @Test fun `ölçü yalnız türüne ait alanları gönderir`() {
        val draft = MeasureDraft.new(view).copy(value = "27,5", value2 = "9", name = "x", unit = "y", low = "1", high = "2")
        assertEquals(MeasureInput("weight", "2026-12-23", 27.5), draft.toInput(kind("weight")))
        assertEquals(MeasureInput("tsh", "2026-12-23", 27.5, low = 1.0, high = 2.0), draft.copy(type = "tsh").toInput(kind("tsh")))
        assertFailsWith<InvalidEntry> { draft.copy(type = "otherLab", unit = " ").toInput(kind("otherLab")) }
        assertFailsWith<InvalidEntry> { draft.copy(value = "çok").toInput(kind("weight")) }
        val saved = view.series.first { it.type == "vitaminD" }.values[0]
        assertEquals(MeasureInput("vitaminD", saved.day, 17.5, low = 20.0, high = 50.0), MeasureDraft.of(saved).toInput(kind("vitaminD")))
    }

    @Test fun `aktarılan değer yuvarlanır, sınır dışındaki atlanır`() {
        fun one(type: String, value: Double, second: Double? = null, day: String = "2026-12-22") = importable(listOf(DailyValue(type, day, value, second)), view).singleOrNull()
        assertEquals(30.3, one("weight", 30.2513)?.value)
        assertEquals(DailyValue("bloodPressure", "2026-12-22", 103.0, 65.0), one("bloodPressure", 102.6, 64.5))
        assertEquals(null, one("bloodPressure", 102.0))
        assertEquals(null, one("bloodPressure", 60.0, 80.0))
        assertEquals(null, one("weight", 0.2))
        assertEquals(null, one("weight", Double.NaN))
        assertEquals(null, one("steps", 10.0, day = "2026-12-24"))
        assertEquals(null, one("bilinmeyen", 10.0))
    }
}
