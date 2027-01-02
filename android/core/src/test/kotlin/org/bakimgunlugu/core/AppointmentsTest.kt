package org.bakimgunlugu.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppointmentsTest {
    private val view = parseAppointments(
        """{"enabled":true,"sample":true,"now":"2026-12-28T10:00:00+03:00","mayBook":true,"needsPlan":false,"emergency":"112'yi arayın.","notice":{"version":"v1","lines":["Bilgi"]},
            "kinds":[{"code":"doctor","name":"Doktor"}],"parts":[{"code":"glucose","name":"Şeker","description":"","allowed":true},{"code":"meals","name":"Öğün","description":"","allowed":true}],
            "days":[7,14],"keeps":[{"code":"end","name":"Görüşme bitince"},{"code":"day","name":"1 gün sonra"}],"yeni":1,"appointments":[
            {"id":"a","professional":$DOCTOR,"visit":"online","startsAt":"2026-12-28T10:05:00+03:00","endsAt":"2026-12-28T10:35:00+03:00","state":"joinable","bookedBy":"Ece"},
            {"id":"b","professional":$DOCTOR,"visit":"inPerson","startsAt":"2026-12-27T10:05:00+03:00","endsAt":"2026-12-27T10:35:00+03:00","state":"cancelled","bookedBy":"Ece"}]}""",
    )

    @Test fun `kapalı sunucunun yanıtı okunur`() = assertFalse(parseAppointments("""{"enabled":false}""").enabled)

    @Test fun `randevuları ayırır ve boş saatleri Türkiye gününe böler`() {
        assertEquals(listOf("a"), view.ahead.map { it.id })
        assertEquals(listOf("b"), view.past.map { it.id })
        assertTrue(view.ahead[0].cancellable(view.now))
        assertFalse(view.ahead[0].cancellable(view.ahead[0].startsAt))
        // 21:30 UTC Türkiye'de ertesi gündür.
        assertEquals(mapOf("2026-12-29" to listOf("2026-12-28T21:30:00Z"), "2026-12-30" to listOf("2026-12-30T09:00:00+03:00")), view.ahead[0].professional.slotDays)
    }

    @Test fun `hiçbir kayıt seçili gelmez, seçim değişince rıza düşer`() {
        val nothing = view.nothingShared
        assertEquals(SharingInput(emptyList(), 7, "end", false), nothing)
        val agreed = nothing.toggled("glucose").copy(consent = true)
        assertEquals(agreed, agreed.checked())
        listOf(agreed.toggled("meals"), agreed.within(14), agreed.until("day")).forEach { changed ->
            assertFalse(changed.consent)
            assertFailsWith<InvalidEntry> { changed.checked() }
        }
        assertEquals(nothing, nothing.checked())
    }

    @Test fun `acil değil ve bilgilendirme onayı olmadan randevu gönderilmez`() {
        val draft = BookingDraft("k", view.ahead[0].professional, "2026-12-30T09:00:00+03:00", "  ", view.nothingShared)
        assertTrue("112" in assertFailsWith<InvalidEntry> { draft.toBooking(view) }.message!!)
        assertFailsWith<InvalidEntry> { draft.copy(notEmergency = true).toBooking(view) }
        val ready = draft.copy(notEmergency = true, informed = true)
        assertEquals(Booking("d", ONLINE, "2026-12-30T09:00:00+03:00", null, informed = true, notEmergency = true, version = "v1"), ready.toBooking(view))
        assertFailsWith<InvalidEntry> { ready.copy(sharing = view.nothingShared.toggled("glucose")).toBooking(view) }
        assertEquals(listOf("glucose"), ready.copy(sharing = view.nothingShared.toggled("glucose").copy(consent = true)).toBooking(view).sharing?.parts)
    }

    @Test fun `görüşme izni yalnız kendi sunucusunun sayfasına verilir ve bilet adrese yazılmaz`() {
        val page = CallPage("https://192.168.1.20:8443/gorusme.html", VideoCall(false, "wss://gorusme.example", "gizli-bilet", "2026-12-28T10:35:00+03:00")) { false }
        assertTrue(page.owns("https://192.168.1.20:8443/"))
        listOf("http://192.168.1.20:8443/", "https://192.168.1.20/", "https://192.168.1.20:8443@kotu.example/", "https://kotu.example:8443/", "about:blank", "tel:112", "", null).forEach { assertFalse(page.owns(it), it) }
        assertTrue(CallPage("https://gunluk.example/gorusme.html", page.call) { false }.owns("https://gunluk.example:443/"))
        assertFalse("gizli-bilet" in page.address)
        assertTrue("\"ticket\":\"gizli-bilet\"" in page.start("Örnek \"Doktor\""))
        assertTrue("""Örnek \"Doktor\"""" in page.start("Örnek \"Doktor\""))
        assertNull(view.ahead[0].sharing)
    }

    private companion object {
        const val DOCTOR = """{"id":"d","kind":"doctor","kindName":"Doktor","name":"Örnek Doktor A","specialty":"Çocuk endokrinolojisi","languages":["tr"],"visits":["online"],"minutes":30,
            "slots":["2026-12-28T21:30:00Z","2026-12-30T09:00:00+03:00"]}"""
    }
}
