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
import org.bakimgunlugu.core.Country
import org.bakimgunlugu.core.CountryZone
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.ExerciseCheck
import org.bakimgunlugu.core.OfflineCard
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SupplyMove
import org.bakimgunlugu.core.TripPlan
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
    private val moves = mutableListOf<Pair<String, SupplyMove>>()
    private val checks = mutableListOf<ExerciseCheck>()
    private var problem: DiaryException? = null
    private var view = sampleCare

    private open inner class Fake : FakeDiary() {
        override fun day(day: String) = expected("2026-12-23")
        override fun care(): CareView { problem?.let { throw it }; return view }
        override fun health() = parseHealth(File("../../contract/expected/health.json").readText())
        override fun saveCare(id: String, record: CareRecord) { problem?.let { throw it }; saved[id] = record }
        override fun countries() = listOf(Country("DE", "Almanya", listOf(CountryZone("Europe/Berlin", "Berlin"))),
            Country("US", "Amerika Birleşik Devletleri", listOf(CountryZone("America/New_York", "New York"), CountryZone("America/Chicago", "Chicago"))))
        override fun deleteCare(id: String) { saved -= id }
        override fun saveCard(card: CareCard) { cards += card }
        override fun moveSupply(id: String, move: SupplyMove) { moves += id to move; problem?.let { throw it } }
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
        // Uzun bölüm ekrana sığmaz; dokunmadan önce kaydırılır.
        compose.onNode((hasText(text) or hasContentDescription(text)) and hasClickAction() and hasSetTextAction().not()).also { runCatching { it.performScrollTo() } }.performClick()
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

    @Test fun `düşük şeker belirtisi ve ilaç menüden kaydedilir`() {
        start()
        click("Günlük")
        shows("Günün özeti")
        shows("en az 105 g")
        compose.onNodeWithContentDescription("Kayıt ekle").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Düşük şeker belirtisi") and hasClickAction()).performClick()
        compose.waitForIdle()
        shows("önce düşüğü düzeltin")
        click("Bilinç kaybı veya nöbet oldu ya da başkasının yardımı gerekti")
        type("Belirtiler", "Titreme")
        click("5 dakika geri")
        capture("bakim-dusuk.png")
        click("Kaydet")
        assertEquals(CareRecord("hypo", "2026-12-23T13:55:00+03:00", text = "Titreme", severe = true), saved.values.single())
        shows("Kaydedildi.")
        compose.add("İlaç")
        click("Örnek vitamin")
        capture("bakim-ilac.png")
        click("Kaydet")
        assertEquals(CareRecord("medicine", "2026-12-23T14:00:00+03:00", name = "Örnek vitamin"), saved.values.last())
        compose.add("Tansiyon")
        shows("Büyük tansiyon")
    }

    @Test fun `bölüm okunamazsa istenen form sonradan kendiliğinden açılmaz`() {
        problem = DiaryException(DiaryProblem.OTHER, "Bağlantı yok.")
        start()
        compose.add("Keton")
        shows("Bağlantı yok.")
        problem = null
        click("Yeniden dene")
        shows("Yapılacaklar")
        compose.onNode(hasContentDescription("Kandaki keton", substring = true)).assertDoesNotExist()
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
        type("4. aranacak kişi", "Okul")
        click("Kaydet")
        shows("hem ad hem telefon")
        type("4. kişinin telefonu", "0500 000 00 04")
        click("Kaydet")
        assertEquals(31.5, cards.single().weightKg!!, 0.0)
        assertEquals(sampleCare.card.card!!.contacts.size + 1, cards.single().contacts.size)
        assertEquals("trained", cards.single().contacts[2].role)
        assertEquals("2027-06-30", cards.single().validUntil)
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

    private fun editable(id: String) { view = sampleCare.copy(records = sampleCare.records.map { if (it.id == id) it.copy(editable = true) else it }) }

    @Test fun `taşıma doğrulanamazsa aynı kimlikle yinelenir`() {
        editable("care-supply-set")
        start()
        compose.onNode(hasText("10 adet") and hasClickAction()).performClick()
        click("Başka yere taşı")
        type("Kaç adet", "11")
        click("Taşı")
        shows("1 ile 10 arasında")
        type("Kaç adet", "3")
        problem = DiaryException(DiaryProblem.OTHER, "Taşındığı doğrulanamadı.")
        click("Taşı")
        problem = null
        click("Taşı")
        shows("3 adet taşındı: Ev → Okul.")
        assertEquals(2, moves.size)
        assertEquals(moves[0], moves[1])
        assertEquals("care-supply-set", moves[0].first)
    }

    @Test fun `seyahat maddesini işaretler, notu özete eklemeden kaydeder`() {
        editable("care-trip-1")
        start()
        click("Hızlı şeker ve atıştırmalık")
        assertEquals(listOf("letter", "sugar"), saved.getValue("care-trip-1").done)
        assertEquals("AT", saved.getValue("care-trip-1").plan?.country)
        shows("Günü geldi, 12 Aralık: Diyabet ekibinizle görüşün")
        hides("mililitrede")
        click("Saat farkı")
        shows("Orada saat Türkiye'den 2 saat geri.")
        shows("CDC Yellow Book")
        click("Acil yardım: Avusturya")
        shows("Acil çağrı: 144")
        compose.runOnIdle { org.robolectric.shadows.ShadowDialog.getLatestDialog().cancel() }
        click("Not ekle")
        type("Bugün beni zorlayan", "Uykusuz kaldık")
        click("Kaydet")
        assertEquals(null, saved.values.last().share)
    }

    @Test fun `seyahat ülkesi listeden seçilir, seçilmeyen ülke kaydedilmez`() {
        start()
        click("Seyahat ekle")
        type("Seyahatin adı", "Gezi")
        click("Gidiş")
        (org.robolectric.shadows.ShadowDatePickerDialog.getLatestDialog() as android.app.DatePickerDialog).let { it.updateDate(2027, 0, 5); it.getButton(-1).performClick() }
        click("Dönüş")
        (org.robolectric.shadows.ShadowDatePickerDialog.getLatestDialog() as android.app.DatePickerDialog).let { it.updateDate(2027, 0, 9); it.getButton(-1).performClick() }
        type("Hangi ülkeye", "ameri")
        click("Kaydet")
        shows("Ülkeyi çıkan listeden seçin")
        click("Amerika Birleşik Devletleri")
        click("Chicago")
        click("Uçakla gidiyoruz")
        type("Günde toplam", "40")
        click("Kaydet")
        assertEquals(TripPlan("US", "America/Chicago", true, 40), saved.values.last().plan)
    }

    @Test fun `kart internetsizken girişsiz açılır, süresi dolunca ve bağlantı kalkınca silinir`() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val cardStore = CredentialStore(File(folder.root, "card"), OfflineCard.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        val real = OfflineCards.openStore
        OfflineCards.openStore = { cardStore }
        try {
            var signedIn = true
            start(DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23"), object : Fake() {
                override fun day(day: String) = if (signedIn) expected("2026-12-23") else throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.")
                override fun care() = if (signedIn) sampleCare else throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.")
                override fun saveCare(id: String, record: CareRecord) = throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.")
            })
            assertEquals(null, OfflineCards.load(app))
            click("İnternetsiz de açılsın")
            shows("Yenilenmezse kopya 6 Ocak 14:00 saatinde silinir.")
            assertTrue("Örnek Çocuk" !in File(folder.root, "card").readBytes().decodeToString())
            signedIn = false
            click("Keton ekle")
            type("Kandaki keton", "0,4")
            click("Kaydet")
            click("Acil durum kartını aç")
            shows("Son eşitleme 23 Aralık 14:00")
            shows("Örnek Anne (Sorumlu): 0500 000 00 01")
            shows("Acil çağrı: 112")
            hides("ÇÖZGER")
            capture("bakim-internetsiz-kart.png")
            click("Geri")
            assertEquals(null, OfflineCards.load(app, Instant.parse("2027-01-06T11:00:00Z")))
            assertEquals(null, cardStore.load())
            OfflineCards.turnOn(app, "a", sampleCare)
            OfflineCards.update(app, "b", sampleCare)
            assertEquals(null, cardStore.load())
            assertEquals(false, OfflineCards.isOn(app))
        } finally {
            OfflineCards.openStore = real
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
