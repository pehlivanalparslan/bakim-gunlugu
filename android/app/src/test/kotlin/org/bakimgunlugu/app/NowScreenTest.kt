package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Duration
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.AiAnswer
import org.bakimgunlugu.core.AiView
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.DoseChanges
import org.bakimgunlugu.core.DoseEstimate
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

    private var estimate = DoseEstimate(
        30, null,
        listOf(
            DoseEstimate.Row("carbs-06:00", "K/İ, 06:00–11:00", "g", 12.0, 8.0, 11.0, "6 kayıttan.",
                listOf(DoseEstimate.Used("a", "2026-12-22T08:00:00+03:00", "Yulaf", 40.0, 4.0, 110, 150, 8.1))),
            DoseEstimate.Row("correction-all", "İDF, bütün gün", "mg/dL", 50.0, 40.0, 45.0, "7 kayıttan.", emptyList()),
        ),
        listOf(DoseEstimate.Skipped("Egzersizle çakışan kayıt", 3)), listOf("Klinik olarak doğrulanmamıştır."),
        previous = DoseEstimate.Previous("2026-12-20T09:00:00+03:00", listOf(DoseSettings.Period("00:00", 13.0, 55.0))),
    )
    private val applied = mutableListOf<DoseChanges>()
    private var rejects = false
    private var restored = 0

    private var ai = AiView("none", on = false, mayChange = true)
    private var comment: () -> AiAnswer = { AiAnswer("ai", summary = "Şeker durağan.", points = listOf("30 dakika sonra bakın.")) }
    private var comments = 0

    private val fake = object : FakeDiary() {
        override fun ai() = ai
        override fun saveAi(on: Boolean) = ai.copy(on = on).also { ai = it }
        override fun askAiNow(again: Boolean) = comment().also { comments++ }
        override fun askAiEstimate(again: Boolean) = comment().also { comments++ }
        override fun day(day: String) = expected("2026-12-23")
        override fun doseSettings() = saved
        override fun saveDoseSettings(settings: DoseSettings) { saved = settings }
        override fun doseEstimate() = estimate
        override fun applyEstimate(changes: DoseChanges): DoseSettings {
            applied += changes
            if (rejects) throw DiaryException(DiaryProblem.OTHER, "Uygulanmadı: Kayıtlar değişti")
            return settings
        }
        override fun restoreRatios(): DoseSettings = settings.also { restored++ }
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

    @Test fun `eski ölçüm büyük yazmaz ve yönü söylenmez`() {
        answer = { state.copy(level = "UNKNOWN", title = "Son ölçüm eski", glucose = state.glucose!!.copy(at = "2026-12-23T13:45:00+03:00")) }
        start()
        shows("Güncel değil")
        shows("Son: 200 mg/dL, 13:45")
        shows("15 dakika önce, Sensör")
        capture("simdi-eski.png")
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
        compose.onNode(isToggleable()).performClick()
        // Telefon uyuduysa bekleme ilerlemez; uyanınca rakam yine de kalkar.
        click("Hesapla")
        compose.mainClock.advanceTimeBy(1_000)
        shows("7 ünite")
        ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
        compose.mainClock.advanceTimeBy(2_000)
        hides("7 ünite")
    }

    @Test fun `bütün dozlar onayı her hesapta yeniden istenir`() {
        start()
        compose.onNode(isToggleable()).performClick()
        click("Hesapla")
        shows("7 ünite")
        compose.onNode(isToggleable()).assertIsOff()
        click("Hesapla")
        assertEquals(false, asked.last().dosesComplete)
        hides("7 ünite")
        compose.onNode(isToggleable()).performClick().assertIsOn()
        compose.onNodeWithContentDescription("Vazgeç").performClick()
        click("Şimdi ne yapmalı?")
        compose.onNode(isToggleable()).assertIsOff()
    }

    @Test fun `bütün dozlar onayı süre geçince ve günlükteki dozlar değişince düşer`() {
        // Sunucunun saati her yanıtta ilerler.
        var doses = emptyList<NowAdvice.ActiveDose>()
        answer = { state.copy(now = "2026-12-23T14:%02d:00+03:00".format(asked.size), activeDoses = doses) }
        start(personal = true)
        compose.onNode(isToggleable()).performClick()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(4 * 60_000)
        compose.onNode(isToggleable()).assertIsOn()
        compose.mainClock.advanceTimeBy(62_000)
        compose.onNode(isToggleable()).assertIsOff()
        compose.onNode(isToggleable()).performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNode(isToggleable()).assertIsOn()
        doses = listOf(NowAdvice.ActiveDose("2026-12-23T14:01:00+03:00", 1.0))
        compose.mainClock.advanceTimeBy(2 * 60_000)
        compose.onNode(isToggleable()).assertIsOff()
    }

    @Test fun `geciken yanıtın geçerliliği sorudan sayılır`() {
        val quick = answer
        start(personal = true)
        compose.onNode(isToggleable()).performClick()
        compose.mainClock.autoAdvance = false
        answer = { quick(it).also { ShadowSystemClock.advanceBy(Duration.ofSeconds(20)) } }
        click("Hesapla")
        answer = quick
        compose.mainClock.advanceTimeBy(1_000)
        shows("7 ünite")
        // Yanıt 20 saniye yolda kaldı; 7 dakikanın 6 dakika 40 saniyesi kaldı.
        compose.mainClock.advanceTimeBy(6 * 60_000 + 30_000)
        shows("7 ünite")
        compose.mainClock.advanceTimeBy(12_000)
        hides("7 ünite")
        compose.onNode(isToggleable()).performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        answer = { quick(it).also { ShadowSystemClock.advanceBy(Duration.ofSeconds(40)) } }
        click("Hesapla")
        answer = quick
        compose.mainClock.advanceTimeBy(1_000)
        hides("7 ünite")
        shows("Yanıt geç geldiği için")
    }

    @Test fun `kayıtlar değişince rakam kalkar`() {
        var basis = "a"
        val quick = answer
        answer = { quick(it).copy(basis = basis, activeUnits = 1.0 - asked.size / 100.0) }
        start(personal = true)
        compose.onNode(isToggleable()).performClick()
        compose.mainClock.autoAdvance = false
        click("Hesapla")
        compose.mainClock.advanceTimeBy(65_000)
        shows("7 ünite")
        assertEquals(true, asked.last().dosesComplete)
        basis = "b"
        compose.mainClock.advanceTimeBy(31_000)
        hides("7 ünite")
        shows("Yeniden hesaplayın")
    }

    @Test fun `kayıtlar denetlenemiyorsa rakam kalmaz`() {
        start(personal = true)
        compose.onNode(isToggleable()).performClick()
        compose.mainClock.autoAdvance = false
        click("Hesapla")
        compose.mainClock.advanceTimeBy(1_000)
        shows("7 ünite")
        answer = { throw DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.") }
        compose.mainClock.advanceTimeBy(31_000)
        hides("7 ünite")
        shows("Sunucuya ulaşılamadı.")
    }

    @Test fun `gizlenen keton seçimi gönderilmez`() {
        var mgDl = 300
        answer = { state.copy(glucose = state.glucose!!.copy(mgDl = mgDl)) }
        start()
        click("Yok")
        mgDl = 240
        click("Hesapla")
        assertEquals("none", asked.last().ketones)
        hides("Ölçmedim")
        click("Hesapla")
        assertEquals(null, asked.last().ketones)
        mgDl = 300
        click("Hesapla")
        click("Var")
        mgDl = 240
        click("Hesapla")
        // "Var" hesabı durdurur; kişi görüp değiştirebilmelidir.
        shows("Ölçmedim")
        click("Hesapla")
        assertEquals("present", asked.last().ketones)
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

    @Test fun `kayıtlardan çıkan değerlerden yalnız seçilen uygulanır`() {
        start()
        click("K/İ ve İDF'yi kayıtlardan hesapla")
        shows("Kayıtlardan çıkan: 8 g")
        compose.onNodeWithText("Uygulamak istediklerinizi seçin").assertIsNotEnabled()
        capture("oranlar.png")
        click("12 yerine 11 g kullan")
        click("Dayandığı kayıtlar (1)")
        shows("Yulaf, 40 g, 4 ünite, şeker 110 → 150; tek başına 8,1 g")
        assertEquals(emptyList<DoseChanges>(), applied)
        click("Seçilenleri uygula (1)")
        shows("doz ayarlarınıza yazıldı")
        assertEquals(listOf(DoseChanges(listOf(DoseChanges.Change("carbs-06:00", 12.0, 11.0)))), applied)
        click("Önceki değerlere dön")
        shows("Önceki değerlere dönüldü.")
        assertEquals(1, restored)
    }

    @Test fun `yapay zeka onaydan önce sorulmaz, kapatılınca yorum kalkar`() {
        ai = AiView("claude", on = false, mayChange = true, consent = listOf("Veriler Anthropic şirketine gider."))
        start()
        hides("Anthropic")
        assertEquals(0, comments)
        click("Yapay zeka yorumu ekle (isteğe bağlı)")
        shows("Veriler Anthropic şirketine gider.")
        click("Kabul ediyorum, aç")
        shows("Şeker durağan.")
        shows("Bunu yapay zeka yazdı")
        shows("Yapılacak")
        assertEquals(1, comments)
        capture("yapay-zeka.png")
        click("Ne gönderiliyor, nasıl kapatılır?")
        click("Yapay zekayı kapat")
        hides("Şeker durağan.")
    }

    @Test fun `yapay zeka bağlı değilse veya kişi açamıyorsa ekran bugünkü gibidir`() {
        ai = AiView("claude", on = false, mayChange = false)
        start()
        shows("Yapılacak")
        hides("Yapay zeka")
        assertEquals(0, comments)
    }

    @Test fun `yapay zekaya ulaşılamazsa uygulamanın kendi önerisi durur`() {
        ai = AiView("claude", on = true, mayChange = true)
        comment = { throw DiaryException(DiaryProblem.OTHER, "x") }
        start()
        shows("Yapay zekaya ulaşılamadı. Ekrandaki sonuç uygulamanın kendi hesabıdır.")
        shows("Yapılacak")
        comment = { AiAnswer("ai", test = true, summary = "Şeker durağan.") }
        click("Yeniden yorumla")
        shows("Şeker durağan.")
        shows("Test verisi")
    }

    @Test fun `kayıtlar değişince yorum kalkar, kendiliğinden yeniden sorulmaz`() {
        ai = AiView("claude", on = true, mayChange = true)
        var basis = "a"
        answer = { state.copy(basis = basis) }
        comment = { AiAnswer("ai", summary = "Şeker durağan.", basis = basis) }
        start(personal = true)
        shows("Şeker durağan.")
        basis = "b"
        compose.mainClock.advanceTimeBy(62_000)
        hides("Şeker durağan.")
        shows("önceki yorum kaldırıldı")
        assertEquals(1, comments)
        click("Yeniden yorumla")
        shows("Şeker durağan.")
    }

    @Test fun `sorulmayacak durumda önceki yorum kalkar, yeniden yorumlama önerilmez`() {
        ai = AiView("claude", on = true, mayChange = true)
        var rulesOnly = false
        answer = { state.copy(rulesOnly = rulesOnly) }
        start(personal = true)
        shows("Şeker durağan.")
        rulesOnly = true
        compose.mainClock.advanceTimeBy(62_000)
        hides("Şeker durağan.")
        shows("önceki yorum kaldırıldı")
        hides("Yeniden yorumla")
    }

    @Test fun `yapay zekanın değeri ayrı seçilir`() {
        ai = AiView("claude", on = true, mayChange = true)
        comment = { AiAnswer("ai", summary = "Sabah dağınık.", proposals = listOf(
            AiAnswer.Proposal("carbs-06:00", 12.0, 11.5, "Kayıtlar dağınık."), AiAnswer.Proposal("correction-all", 50.0, 45.0, "Kayıtlar tutarlı."))) }
        start()
        click("K/İ ve İDF'yi kayıtlardan hesapla")
        shows("Yapay zekanın önerisi 11,5 g: Kayıtlar dağınık.")
        shows("Yapay zeka da bu değeri öneriyor: Kayıtlar tutarlı.")
        compose.onAllNodes(isToggleable()).assertCountEquals(3)
        capture("yapay-zeka-oranlar.png")
        click("12 yerine 11 g kullan")
        click("12 yerine 11,5 g kullan (yapay zeka)")
        // Yeniden sorulunca yapay zekanın değeri yeniden seçilmelidir.
        val before = comments
        click("Yeniden yorumla")
        assertEquals(before + 1, comments)
        shows("Uygulamak istediklerinizi seçin")
        click("12 yerine 11,5 g kullan (yapay zeka)")
        click("Seçilenleri uygula (1)")
        assertEquals(listOf(DoseChanges(listOf(DoseChanges.Change("carbs-06:00", 12.0, 11.5, true)))), applied)
    }

    @Test fun `reddedilen değişiklik uygulanmış görünmez`() {
        rejects = true
        start()
        click("K/İ ve İDF'yi kayıtlardan hesapla")
        click("50 yerine 45 mg/dL kullan")
        click("Seçilenleri uygula (1)")
        shows("Uygulanmadı: Kayıtlar değişti")
        hides("doz ayarlarınıza yazıldı")
        shows("Uygulamak istediklerinizi seçin")
    }

    @Test fun `ayar yokken değerler forma taşınır, kendiliğinden kaydedilmez`() {
        saved = null
        estimate = estimate.copy(rows = estimate.rows.map { it.copy(current = null, offer = null) }, previous = null,
            draft = listOf(DoseEstimate.Draft("00:00"), DoseEstimate.Draft("06:00", 8.5, 40.0)))
        start()
        click("K/İ ve İDF'yi kayıtlardan hesapla")
        click("Bu değerlerle doz ayarlarımı doldur")
        shows("kaydetmeden kullanılmaz")
        shows("8,5")
        assertEquals(null, saved)
    }
}
