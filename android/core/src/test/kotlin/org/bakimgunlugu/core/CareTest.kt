package org.bakimgunlugu.core

import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CareTest {
    private val view = parseCare(File("../../contract/expected/care.json").readText())
    private val now = Instant.parse("2026-12-23T11:00:00Z")
    private fun problem(draft: CareDraft) = assertFailsWith<InvalidEntry> { draft.toRecord(now) }.message

    @Test fun `sözleşmedeki görünümü okur`() {
        assertEquals("due", view.devices.first { it.item == "set" }.status)
        assertEquals("armRight", view.nextSite)
        assertEquals(0.8, view.ketone?.ketoneMmolL)
        // Sunucunun gönderdiği her kodun ekranda bir adı olmalı.
        assertEquals(careItems.keys, view.devices.map { it.item }.toSet())
        assertEquals(careSites.keys, view.sites.map { it.site }.toSet())
        assertEquals(careTests.keys, view.checkups.map { it.test }.toSet())
    }

    @Test fun `değişim son kullanılan süreyi önerir ve yalnız gereken alanları gönderir`() {
        val draft = CareDraft.new(CareKind.CHANGE, view, now)
        assertEquals("3", draft.days)
        assertEquals(CareRecord("change", "2026-12-23T14:00:00+03:00", item = "set", lastsDays = 3, site = "armRight"), draft.copy(site = "armRight").toRecord(now))
        // Rezervuar vücuda takılmaz; önce seçilen bölge gönderilmez.
        assertNull(draft.copy(site = "armRight").withItem("reservoir", view).toRecord(now).site)
        assertEquals("Kaç gün kullanılacağını sayı olarak yazın, örneğin 3.", problem(draft.copy(days = "üç")))
        assertEquals("Kayıt zamanı 14:00 saatinden sonra olamaz.", problem(draft.copy(time = "14:01")))
    }

    @Test fun `ondalık virgül okunur, eksik alan söylenir`() {
        val ketone = CareDraft.new(CareKind.KETONE, view, now)
        assertEquals(0.8, ketone.copy(ketone = "0,8").toRecord(now).ketoneMmolL)
        assertNull(ketone.copy(ketone = "0,8").toRecord(now).vomiting)
        for (bad in listOf("", "0,8,1", "-1", "çok")) assertEquals("Ketonu sayı olarak yazın, örneğin 0,8.", problem(ketone.copy(ketone = bad)))
        assertEquals("Malzemenin adını yazın.", problem(CareDraft.new(CareKind.SUPPLY, view, now).copy(count = "3")))
        // Sonuç yalnız HbA1c içindir.
        val checkup = CareDraft.new(CareKind.CHECKUP, view, now).copy(value = "7,2")
        assertEquals(7.2, checkup.toRecord(now).valuePercent)
        assertNull(checkup.withTest("eye", view).toRecord(now).valuePercent)
        assertEquals(24, checkup.withTest("eye", view).toRecord(now).everyMonths)
    }

    @Test fun `stok düzeltilirken kalan adet şu andan sayılır`() {
        val supply = view.supplies.first { it.item == "sensor" }
        val draft = CareDraft.of(view.records.first { it.id == supply.recordId }, view)
        assertEquals(supply.remaining.toString(), draft.count)
        assertEquals("2026-12-23T14:00:00+03:00", draft.toRecord(now).at)
        assertEquals(supply.recordId, draft.id)
    }

    @Test fun `kart boş alanları göndermez ve ekranda olmayan kişileri korur`() {
        val people = List(4) { Contact("Kişi $it", "0500 000 00 0$it") }
        val draft = CardDraft.of(CareCard(name = "Örnek", weightKg = 27.5, contacts = people))
        assertEquals("27,5", draft.weight)
        assertEquals(CareCard("Örnek", 27.5, contacts = people), draft.toCard())
        assertEquals(people.drop(1), draft.copy(contacts = listOf(Contact("", "")) + draft.contacts.drop(1)).toCard().contacts)
        assertFailsWith<InvalidEntry> { draft.copy(contacts = listOf(Contact("Ad", ""))).toCard() }
    }

    @Test fun `ilaç ve düşük şeker belirtisi kayda çevrilir ve geri açılır`() {
        val view = parseCare(File("../../contract/expected/care.json").readText())
        val now = instantOf(view.now)
        assertEquals(listOf("Örnek vitamin"), view.medicineNames)
        assertFailsWith<InvalidEntry> { CareDraft.new(CareKind.MEDICINE, view, now).toRecord(now) }
        val hypo = CareDraft.new(CareKind.HYPO, view, now).toRecord(now)
        assertNull(hypo.severe)
        assertNull(hypo.text)
        assertEquals(true, CareDraft.of(hypo.copy(id = "h", severe = true), view).severe)
    }
}
