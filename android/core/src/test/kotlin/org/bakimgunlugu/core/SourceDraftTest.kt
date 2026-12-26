package org.bakimgunlugu.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceDraftTest {
    private val dexcom = DexcomLogin("ornek", "gizli", DexcomRegion.US)
    private fun libre(name: String) = LibreLogin("ornek@example.com", name, name, "https://api-eu.libreview.io", "anahtar", "ozet")
    private fun login(draft: SourceDraft) = (draft.request as SourceDraft.Request.Login).login

    @Test fun `yeni bağlantı şifre ister`() {
        val draft = SourceDraft.of(null).copy(account = " ornek ")
        assertFalse(draft.complete || draft.usesSavedSecret)
        val full = draft.copy(secret = "gizli")
        assertTrue(full.complete)
        assertEquals(DexcomLogin("ornek", "gizli", DexcomRegion.OUTSIDE_US), login(full))
        assertEquals("" to "", full.choose(Vendor.LIBRE).let { it.account to it.secret })
        assertEquals(SourceDraft.Request.InvalidSite, full.choose(Vendor.NIGHTSCOUT).copy(account = "http://ornek.example").request)
    }

    @Test fun `saklanan şifre yalnız aynı hesapta kullanılır`() {
        val draft = SourceDraft.of(SavedSource(dexcom, name = "Deniz"))
        assertEquals(listOf("ornek", "", "Deniz"), listOf(draft.account, draft.secret, draft.name))
        assertTrue(draft.complete)
        assertEquals(dexcom, login(draft))
        assertFalse(draft.copy(account = "baska").complete)
        val other = draft.choose(Vendor.NIGHTSCOUT)
        assertEquals("Deniz" to "", other.name to other.account)
        assertEquals(draft, other.choose(Vendor.DEXCOM))
        // Reddedilen şifre kendiliğinden yeniden gönderilmez.
        assertFalse(SourceDraft.of(SavedSource(dexcom, SourceError.BAD_LOGIN)).complete)

        val site = NightscoutLogin.parse("ornek.example", "anahtar")!!
        val night = SourceDraft.of(SavedSource(site))
        assertEquals(site, login(night))
        assertEquals<SourceLogin?>(NightscoutLogin.parse("baska.example", ""), login(night.copy(account = "https://baska.example")))
    }

    @Test fun `ad yazılan kişiye aittir`() {
        val draft = SourceDraft.of(SavedSource(libre("Ada"), name = "Kızım"))
        assertEquals(libre("Ada"), login(draft))
        assertEquals("Kızım", draft.chosenName(libre("Ada")))
        assertNull(draft.chosenName(libre("Deniz")))
        assertEquals("Oğlum", draft.copy(name = " Oğlum ").chosenName(libre("Deniz")))
        assertNull(draft.copy(name = " ").chosenName(libre("Ada")))
        assertEquals(listOf("Kızım", "Ada", null), listOf(SavedSource(libre("Ada"), name = "Kızım"), SavedSource(libre("Ada")), SavedSource(dexcom)).map { it.person })
    }

    @Test fun `deneme sonucu son ölçümü yazar`() {
        val now = Instant.ofEpochSecond(1_766_498_400)
        val last = GlucoseReading(now.minusSeconds(130), 123, null)
        assertEquals("Bağlantı çalışıyor. Son ölçüm: 123 mg/dL, 2 dakika önce.", connectionResult(listOf(last), Vendor.DEXCOM, now))
        assertTrue(connectionResult(emptyList(), Vendor.LIBRE, now).startsWith("Giriş kabul edildi, ama son 12 saatte ölçüm yok."))
    }
}
