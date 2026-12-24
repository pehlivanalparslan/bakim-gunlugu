package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.CareAdvice
import org.bakimgunlugu.core.CareCard
import org.bakimgunlugu.core.CareRecord
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.ExerciseCheck
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.parseCare
import org.bakimgunlugu.core.parseHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val sampleCare = parseCare(File("../../contract/expected/care.json").readText())

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h6400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CareScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val saved = linkedMapOf<String, CareRecord>()
    private val cards = mutableListOf<CareCard>()
    private val checks = mutableListOf<ExerciseCheck>()
    private var problem: DiaryException? = null
    private var view = sampleCare

    private open inner class Fake : FakeDiary() {
        override fun day(day: String) = expected("2026-12-23")
        override fun care(): CareView { problem?.let { throw it }; return view }
        override fun health() = parseHealth(File("../../contract/expected/health.json").readText())
        override fun saveCare(id: String, record: CareRecord) { problem?.let { throw it }; saved[id] = record }
        override fun deleteCare(id: String) { saved -= id }
        override fun saveCard(card: CareCard) { cards += card }
        override fun checkExercise(check: ExerciseCheck): CareAdvice { checks += check; return CareAdvice("caution", "Önce karbonhidrat", listOf("10 gram verin.")) }
    }

    private val store by lazy { CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") } }

    private fun start(login: DiaryLogin? = null, personal: FakeDiary = Fake()) {
        login?.let(store::save)
        val diary = DayViewModel(store, Fake(), makeDiary = { personal }, clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)
        val live = LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") })
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        click("Bakım")
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onNode((hasText(text) or hasContentDescription(text)) and hasClickAction() and hasSetTextAction().not()).performClick()
        compose.waitForIdle()
    }
    private fun type(label: String, text: String) {
        compose.onNode(hasContentDescription(label, substring = true) and hasSetTextAction()).performTextReplacement(text)
        compose.waitForIdle()
    }

    private fun overview(name: String) {
        start()
        shows("İnfüzyon seti değişim zamanı geçti")
        shows("En uzun süredir dinlenen: Kol sağ")
        shows("Keton yükselmeye başlamış")
        shows("Örnek Çocuk, Tip 1 diyabetli.")
        shows("Acil çağrı: 112")
        capture(name)
    }

    @Test fun `bakım bölümünü gösterir`() = overview("bakim.png")
    @Test @Config(qualifiers = "w400dp-h6400dp-night-xhdpi") fun `bakım bölümünü koyu temada gösterir`() = overview("bakim-koyu.png")

    @Test fun `set değişimini kaydeder`() {
        start()
        click("Değişim kaydet")
        capture("bakim-degisim.png")
        click("Kol sağ")
        type("Kaç gün", "2")
        click("Kaydet")
        // Örnek kipte saat sunucunun örnek saatidir.
        assertEquals(CareRecord("change", "2026-12-23T14:00:00+03:00", item = "set", lastsDays = 2, site = "armRight"), saved.values.single())
        shows("Kaydedildi.")
        shows("Yapılacaklar")
    }

    @Test fun `yarım kalan kaydetme aynı kimlikle yinelenir`() {
        start()
        click("Keton ekle")
        type("Kandaki keton", "çok")
        click("Kaydet")
        shows("Ketonu sayı olarak yazın")
        type("Kandaki keton", "1,7")
        click("Kusma var")
        problem = DiaryException(DiaryProblem.OTHER, "Kaydedildiği doğrulanamadı.")
        click("Kaydet")
        shows("Kaydedildiği doğrulanamadı.")
        problem = null
        click("Kaydet")
        assertEquals(1, saved.size)
        assertEquals(true, saved.values.single().vomiting)
    }

    @Test fun `kendi kaydını düzeltir ve siler`() {
        view = sampleCare.copy(records = sampleCare.records.map { if (it.kind == "exercise") it.copy(editable = true) else it })
        start()
        val id = sampleCare.records.first { it.kind == "exercise" }.id!!
        compose.onNode(hasText("Yüzme") and hasClickAction()).performClick()
        shows("Kaydı düzelt")
        type("Süre", "50")
        click("Kaydet")
        assertEquals(50, saved[id]?.minutes)
        compose.onNode(hasText("Yüzme") and hasClickAction()).performClick()
        click("Kaydı sil")
        click("Evet, sil")
        assertTrue(saved.isEmpty())
        shows("Kayıt silindi.")
    }

    @Test fun `egzersiz öncesi kontrolün yanıtı değer değişince kalkar`() {
        start()
        click("Başlamadan önce kontrol et")
        type("Şu anki şeker", "85")
        click("Şeker düşüyor (ok aşağı)")
        click("Kontrol et")
        assertEquals(ExerciseCheck(85, null, falling = true, severeLow = false, loop = false), checks.single())
        shows("10 gram verin.")
        capture("bakim-egzersiz.png")
        type("Şu anki şeker", "130")
        hides("10 gram verin.")
    }

    @Test fun `acil durum kartını kaydeder`() {
        start()
        click("Düzenle")
        type("Kilo", "31,5")
        type("3. aranacak kişi", "Okul")
        click("Kaydet")
        shows("hem ad hem telefon")
        type("3. kişinin telefonu", "0500 000 00 03")
        click("Kaydet")
        assertEquals(31.5, cards.single().weightKg!!, 0.0)
        assertEquals(sampleCare.card.card!!.contacts.size + 1, cards.single().contacts.size)
    }

    @Test fun `alınamayan veri bayat olarak işaretlenir`() {
        problem = DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
        start()
        shows("Veri alınamadı.")
        hides("Yapılacaklar")
        problem = null
        click("Yeniden dene")
        shows("Yapılacaklar")
        hides("Veri alınamadı.")
    }

    @Test fun `oturum kapanınca giriş ister, örnek veriyi kişisel gibi göstermez`() {
        start(DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23"), object : Fake() {
            override fun care() = throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.")
        })
        shows("Günlüğün şifresi")
        hides("Örnek Çocuk")
    }

    @Test fun `yarım form yeniden girişten sonra durur, bağlantı kalkınca kapanır`() {
        var signedIn = true
        start(DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23"), object : Fake() {
            private fun check() { if (!signedIn) throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.") }
            override fun signIn(password: String) { signedIn = true }
            override fun signOut() { signedIn = false }
            override fun day(day: String) = expected("2026-12-23").also { check() }
            override fun care(): CareView { check(); return sampleCare }
            override fun saveCare(id: String, record: CareRecord) { check(); saved[id] = record }
            override fun saveCard(card: CareCard) = check()
        })
        click("Keton ekle")
        type("Kandaki keton", "0,4")
        signedIn = false
        click("Kaydet")
        type("Günlüğün şifresi", "sifre")
        click("Giriş yap")
        click("Kaydet")
        assertEquals(0.4, saved.values.single().ketoneMmolL!!, 0.0)

        // Kişisel form örnek kipe taşınmaz.
        click("Düzenle")
        type("Çocuğun adı", "Gizli")
        signedIn = false
        click("Kaydet")
        click("Bağlantıyı kaldır")
        click("Kaldır")
        shows("Örnek veri. Gerçek sağlık verisi girmeyin.")
        shows("Yapılacaklar")
        assertTrue(cards.isEmpty())
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
