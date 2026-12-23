package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Duration
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.DoseSettings
import org.bakimgunlugu.core.NowAdvice
import org.bakimgunlugu.core.NowQuestion
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** Şu anki durum önerisi ve doz hesabı ekranı. Değerler yalnız sınama içindir. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h1800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val settings = DoseSettings(listOf(DoseSettings.Period("00:00", 10.0, 50.0)), 100, 5.0, 0.5, 10.0, false)
    private val state = NowAdvice(
        "2026-12-23T14:00:00+03:00", NowAdvice.Current(200, "2026-12-23T13:57:00+03:00", "Sensör", 0.0), "HIGH", "Yüksek", "Yapılacak",
        1.0, null, listOf("Neden"), emptyList(),
    )
    private val dose = NowAdvice.Dose(7.0, listOf("Öğün: 60 g ÷ 10 = 6 ünite"), "2026-12-23T14:07:00+03:00")
    private var saved: DoseSettings? = settings
    private var answer: (NowQuestion) -> NowAdvice = { if (it.dosesComplete == true) state.copy(dose = dose, noDose = emptyList()) else state }
    private val asked = mutableListOf<NowQuestion>()

    private val fake = object : FakeDiary() {
        override fun day(day: String) = expected("2026-12-23")
        override fun doseSettings() = saved
        override fun saveDoseSettings(settings: DoseSettings) { saved = settings }
        override fun now(question: NowQuestion): NowAdvice {
            asked += question
            return answer(question)
        }
    }

    private fun start(personal: Boolean = false) {
        val store = CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        if (personal) store.save(DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23"))
        val model = DayViewModel(store, fake, makeDiary = { fake }, io = Dispatchers.Unconfined)
        compose.setContent { AppTheme { DailyScreen(model) } }
        click("Şimdi ne yapmalı?")
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performScrollToIfNeeded().performClick()
        compose.mainClock.advanceTimeByFrame()
    }
    private fun SemanticsNodeInteraction.performScrollToIfNeeded() = apply { runCatching { performScrollTo() } }
    private fun type(label: String, value: String) = compose.onNode(hasContentDescription(label, substring = true) and hasSetTextAction()).performTextReplacement(value)
    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `hesap adımlarıyla gösterilir, girdi değişince kalkar`() {
        start()
        type("Şimdi yiyeceğim", "60")
        compose.onNode(isToggleable()).performClick()
        click("Hesapla")
        shows("7 ünite")
        shows("Öğün: 60 g ÷ 10 = 6 ünite")
        assertEquals(NowQuestion(60.0, true), asked.last())
        capture("doz.png")
        type("Şimdi yiyeceğim", "6")
        hides("7 ünite")
    }

    @Test fun `rakam verilmiyorsa nedeni yazılır`() {
        answer = { state.copy(activeUnits = null) }
        start()
        shows("bilinmiyor, belirsiz kayıt var")
        hides("Neden")
        click("Hesapla")
        shows("Neden")
        shows("Doz rakamı verilmiyor")
    }

    @Test fun `düşükte doz alanı açılmaz`() {
        answer = { state.copy(level = "LOW", title = "Düşük: şimdi karbonhidrat alın") }
        start()
        shows("Düşük: şimdi karbonhidrat alın")
        hides("Hesapla")
        hides("Şimdi yiyeceğim karbonhidrat")
    }

    @Test fun `çok yüksekte keton sorulur`() {
        answer = { state.copy(level = "VERY_HIGH", glucose = state.glucose!!.copy(mgDl = 300)) }
        start()
        click("Var")
        click("Hesapla")
        assertEquals(NowQuestion(null, false, "present"), asked.last())
    }

    @Test fun `ayarlar varsayılan değer olmadan girilir`() {
        saved = null
        start()
        hides("Hesapla")
        click("Doz ayarlarımı gir")
        click("Ayarları kaydet")
        shows("Bütün değerleri sayı olarak yazın")
        type("kaç g", "10"); type("kaç mg/dL", "50"); type("Hedef şeker", "100"); type("etki süresi", "5"); type("en yüksek doz", "10")
        click("Ayarları kaydet")
        shows("doz adımını seçin")
        click("0,5")
        click("Ayarları kaydet")
        shows("kullanıp kullanmadığınızı seçin")
        click("Hayır")
        capture("doz-ayar.png")
        click("Ayarları kaydet")
        shows("Hesapla")
        assertEquals(settings, saved)
    }

    @Test fun `ölçüm eskiyince rakam kendiliğinden kalkar`() {
        start(personal = true)
        compose.onNode(isToggleable()).performClick()
        compose.mainClock.autoAdvance = false
        click("Hesapla")
        compose.mainClock.advanceTimeBy(1_000)
        shows("7 ünite")
        compose.mainClock.advanceTimeBy(6 * 60_000)
        shows("7 ünite")
        compose.mainClock.advanceTimeBy(61_000)
        hides("7 ünite")
        // Telefon uyuduysa bekleme ilerlemez; uyanınca rakam yine de kalkar.
        click("Hesapla")
        compose.mainClock.advanceTimeBy(1_000)
        shows("7 ünite")
        ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
        compose.mainClock.advanceTimeBy(2_000)
        hides("7 ünite")
    }

    @Test fun `bağlantı hatasında öneri gösterilmez`() {
        answer = { throw DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.") }
        start()
        shows("Sunucuya ulaşılamadı.")
        hides("Yapılacak")
        answer = { state }
        click("Yeniden dene")
        shows("Yapılacak")
    }
}
