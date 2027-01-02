package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Duration
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import org.bakimgunlugu.core.Bolus
import org.bakimgunlugu.core.DexcomLogin
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.GlucoseUpload
import org.bakimgunlugu.core.InsulinLog
import org.bakimgunlugu.core.InsulinSource
import org.bakimgunlugu.core.MealOutcomes
import org.bakimgunlugu.core.Me
import org.bakimgunlugu.core.NightscoutLogin
import org.bakimgunlugu.core.PumpEvents
import org.bakimgunlugu.core.Report
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val sampleReport = Json { ignoreUnknownKeys = true }
    .decodeFromString(Report.serializer(), File("../../contract/expected/report-14.json").readText())

private val sampleMeals = Json.decodeFromString(MealOutcomes.serializer(), File("../../contract/expected/meals-7.json").readText())

/** Rapor ekranı ve canlı ölçümlerin kişisel günlüğe kaydedilmesi. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h3200dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReportScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val uploads = mutableListOf<GlucoseUpload>()
    private val targets = mutableListOf<Target>()
    private val periods = mutableListOf<Int>()
    private val mealPeriods = mutableListOf<Int>()
    private var outcomes = sampleMeals
    private var problem: DiaryException? = null
    private var member: Me? = null
    private var days = 0
    private var report = sampleReport
    private val dexcom = DexcomLogin("ornek", "dogru", DexcomRegion.OUTSIDE_US)
    private val start = Instant.now().minusSeconds(600)
    private var readings = listOf(GlucoseReading(start, 120, null), GlucoseReading(start.plusSeconds(300), 5, null))
    private val asked = mutableListOf<Int>()
    private val pumps = mutableListOf<PumpEvents>()
    private var insulinLog: (Instant, Instant) -> InsulinLog = { from, to -> InsulinLog(emptyList(), emptyList(), incomplete = true, from, to) }

    private val fake = object : FakeDiary() {
        override fun signIn(password: String) {}
        override fun day(day: String) = expected("2026-12-23").also { days++ }
        override fun me() = member
        override fun report(days: Int): Report {
            problem?.let { throw it }
            periods += days
            return report.copy(days = days)
        }
        override fun meals(days: Int): MealOutcomes {
            problem?.let { throw it }
            mealPeriods += days
            return outcomes.copy(days = days)
        }
        override fun sleep(days: Int) = Json.decodeFromString(org.bakimgunlugu.core.SleepReport.serializer(), File("../../contract/expected/sleep-report-7.json").readText())
        override fun sensitivity() = Json.decodeFromString(org.bakimgunlugu.core.Sensitivity.serializer(), """{"from":"2026-10-01","to":"2026-12-23","records":8,
            "hours":[{"title":"06:00–11:00","records":1,"lows":0,"text":"1 uygun düzeltme var"},
                {"title":"17:00–24:00","records":8,"lows":0,"lowMgDl":39,"highMgDl":41,"currentMgDl":60,"text":"8 düzeltmeden."}],
            "periods":[],"links":[{"title":"Egzersiz","text":"Karşılaştırılmadı.","groups":[]}],"skipped":[{"text":"Neden","count":2}],"notes":["Not"]}""")
        override fun visit(days: Int) = Json.decodeFromString(org.bakimgunlugu.core.VisitSummary.serializer(), File("../../contract/expected/visit-summary-14.json").readText())
        override fun saveTarget(target: Target) { targets += target }
        override fun saveGlucose(upload: GlucoseUpload) {
            problem?.let { throw it }
            uploads += upload
        }
        override fun savePumpEvents(events: PumpEvents) {
            problem?.let { throw it }
            pumps += events
        }
    }

    private fun <T> store(name: String, type: kotlinx.serialization.KSerializer<T>) =
        CredentialStore(File(folder.root, name), type) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
    private val sources by lazy { store("source", SavedSource.serializer()) }
    private val live by lazy {
        LiveViewModel(sources, makeSource = {
            if (it is NightscoutLogin) object : InsulinSource {
                override fun readings(minutes: Int) = readings.also { asked += minutes }
                override fun insulin(from: Instant, to: Instant) = insulinLog(from, to)
            } else object : GlucoseSource {
                override fun readings(minutes: Int) = readings.also { asked += minutes }
            }
        }, io = Dispatchers.Unconfined)
    }

    private fun start(personal: Boolean = true, login: SourceLogin? = null) {
        val diaries = store("diary", DiaryLogin.serializer())
        if (personal) diaries.save(DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23", name = member?.name.orEmpty()))
        login?.let { sources.save(SavedSource(it)) }
        val diary = DayViewModel(diaries, fake, makeDiary = { fake }, io = Dispatchers.Unconfined)
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onNode(hasText(text, substring = true) and hasClickAction()).performClick()
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `rapor aralıkları, önerileri ve dönemi gösterir`() {
        start(personal = false)
        click("Rapor")
        shows("%88")
        shows("Örnek veri.")
        shows("Gece düşükleri: önce bunu çözün")
        shows("250 mg/dL üstü")
        capture("rapor.png")
        click("3 ay")
        assertEquals(listOf(14, 90), periods)
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h3200dp-night-xhdpi")
    fun `koyu tema görüntüsü`() {
        start()
        click("Rapor")
        shows("%88")
        hides("Örnek veri.")
        capture("rapor-koyu.png")
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h5200dp-xhdpi", fontScale = 2.0f)
    fun `büyük yazı görüntüsü`() {
        start()
        click("Rapor")
        shows("%88")
        capture("rapor-buyuk-yazi.png")
    }

    @Test fun `uyku raporu ve randevu özeti`() {
        start()
        click("Rapor")
        click("Uyku")
        shows("Hedefte %100, altında %0, üstünde %0")
        shows("Uykusu bilinmeyen 6 gün")
        capture("rapor-uyku.png")
        click("Randevu")
        shows("1. Yüzme günlerinde bazalı azaltalım mı?")
        shows("Veri boşlukları")
        capture("rapor-randevu.png")
    }

    @Test fun `insülin duyarlılığı aralığı, dayandığı kaydı ve eksik olanı gösterir`() {
        start()
        click("Rapor")
        click("İnsülin")
        shows("39–41 mg/dL")
        shows("1 uygun düzeltme var")
        shows("Dikey çizgi, girdiğiniz İDF.")
        shows("Karşılaştırılmadı.")
        hides("30 gün")
        capture("rapor-insulin.png")
    }

    @Test fun `doz izni olmayana duyarlılık görünmez`() {
        member = Me("x", "Teyze", "Refakatçi", false, listOf("glucose", "insulin", "meals", "history"))
        start()
        click("Rapor")
        shows("Öğünler")
        compose.onAllNodes(hasText("İnsülin") and hasClickAction()).assertCountEquals(0)
    }

    private fun meals(name: String) {
        start(personal = false)
        click("Rapor")
        click("Öğünler")
        shows("Bolusu ne zaman yaptınız?")
        shows("+25 mg/dL")
        shows("91 → 116, tepe 100. dakikada")
        shows("yemekten 10 dakika önce")
        shows("Başlangıç 174 mg/dL")
        capture(name)
    }

    @Test fun `öğün sonuçları dönemle ve en çok yükseltenle gösterilir`() {
        meals("ogunler.png")
        click("30 gün")
        assertEquals(listOf(14, 30), mealPeriods)
        click("En çok yükselten")
        shows("+89 mg/dL")
        hides("Başlangıç 174 mg/dL")
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h3200dp-night-xhdpi")
    fun `öğün sonuçları koyu temada`() = meals("ogunler-koyu.png")

    @Test @Config(sdk = [36], qualifiers = "w400dp-h5200dp-xhdpi", fontScale = 2.0f)
    fun `öğün sonuçları büyük yazıda`() = meals("ogunler-buyuk-yazi.png")

    @Test fun `öğün yoksa ne yapılacağı söylenir, hata rapora karışmaz`() {
        outcomes = sampleMeals.copy(meals = emptyList())
        start()
        click("Rapor")
        click("Öğünler")
        shows("Bu dönemde öğün kaydı yok")
        problem = DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
        click("Şeker")
        shows("Rapor alınamadı. Sunucuya ulaşılamadı.")
        hides("Bolusu ne zaman")
    }

    @Test fun `veri yoksa ve hata varsa sıfır gösterilmez`() {
        report = sampleReport.copy(bands = emptyList(), hours = emptyList(), averageMgDl = null, coveragePercent = 0.0, sources = emptyList())
        start()
        click("Rapor")
        shows("Veri yok")
        problem = DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
        click("7 gün")
        shows("Rapor alınamadı. Sunucuya ulaşılamadı.")
        hides("Veri yok")
        problem = null
        click("Yeniden dene")
        shows("Veri yok")
    }

    @Test fun `hedef kaydedilir ve rapor yenilenir`() {
        start()
        click("Rapor")
        click("Hedefi değiştir")
        compose.onNode(hasContentDescription("Üst sınır", substring = true) and hasSetTextAction()).performTextReplacement("160")
        click("Hedefi kaydet")
        assertEquals(listOf(Target(70, 160, 70)), targets)
        assertEquals(listOf(14, 14), periods)
    }

    @Test fun `oturum kapanınca raporda giriş istenir`() {
        problem = DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı. Yeniden giriş yapın.")
        start()
        click("Rapor")
        shows("Oturum kapandı")
        problem = null
        compose.onNode(hasContentDescription("Günlüğün şifresi", substring = true) and hasSetTextAction()).performTextReplacement("uzun deneme sifresi")
        click("Giriş yap")
        shows("%88")
    }

    @Test fun `ölçümler kendiliğinden ve bir kez kaydedilir, kişi kapatabilir`() {
        start(login = dexcom)
        // Ölçüm sayılmayan değer (5) gönderilmez.
        assertEquals(listOf(GlucoseUpload.of("Dexcom", readings.take(1))), uploads)
        // Bildirim ve bileşenin gösterdiği son ölçüm silinmez.
        assertEquals(readings.last().mgdl, sources.load()!!.last?.mgdl)
        shows("Son kayıt")
        capture("gunluge-kaydet.png")

        // Günlük sekmesi açıkken de okunur, yazılır ve gün hemen yenilenir.
        click("Günlük")
        shows("Şeker otomatik kaydediliyor. Son ölçüm")
        shows("Bu kaynaktan insülin gelmez")
        capture("gunluk-otomatik.png")
        val before = days
        readings = readings + GlucoseReading(start.plusSeconds(590), 130, null)
        compose.runOnIdle { live.refreshNow() }
        compose.waitForIdle()
        assertEquals(listOf(130), uploads.last().readings.map { it.mgDl })
        assertEquals(2, uploads.size)
        assertEquals(before + 1, days)

        compose.onNode(hasText("Şeker otomatik", substring = true) and hasClickAction()).performClick()
        click("Verileri kişisel günlüğe kaydet")
        shows("Yalnız ölçümler günlüğün sahibine aitse açın")
        assertEquals(false, sources.load()!!.toDiary)
        readings = readings + GlucoseReading(start.plusSeconds(599), 140, null)
        compose.runOnIdle { live.refreshNow() }
        compose.waitForIdle()
        assertEquals(2, uploads.size)
        click("Verileri kişisel günlüğe kaydet")
        assertEquals(listOf(140), uploads.last().readings.map { it.mgDl })

        // Başka hesaba geçince aktarım kendiliğinden sürmez.
        compose.runOnIdle {
            live.openSignIn()
            live.edit(live.draft.copy(account = "baskasi", secret = "dogru"))
            live.save()
        }
        compose.waitForIdle()
        assertEquals(false, live.toDiary)
        assertEquals(3, uploads.size)
    }

    @Test fun `davetli kişinin sensörü günlüğe kendiliğinden yazılmaz`() {
        member = Me("x", "Teyze", "Refakatçi", false, listOf("glucose", "write"))
        start(login = dexcom)
        assertEquals(0, uploads.size)
        shows("Yalnız ölçümler günlüğün sahibine aitse açın")
        click("Verileri kişisel günlüğe kaydet")
        assertEquals(1, uploads.size)
    }

    @Test fun `sensör yoksa günlük elle eklemeyi söyler`() {
        start()
        shows("Sensör bağlı değil. Bağlarsanız")
        click("Otomatik kayıt")
        shows("Sensörü bağla")
    }

    @Test fun `ulaşılamayan günlüğe sonra yeniden gönderilir`() {
        problem = DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
        start(login = dexcom)
        shows("Sunucuya ulaşılamadı.")
        problem = null
        readings = readings + GlucoseReading(start.plusSeconds(590), 130, null)
        compose.onNodeWithContentDescription("Yenile").performClick()
        compose.waitForIdle()
        assertEquals(listOf(120, 130), uploads.single().readings.map { it.mgDl })
    }

    @Test fun `Nightscout geçmişi bir kez ve parça parça aktarılır`() {
        val site = NightscoutLogin.parse("https://ornek.example", "")!!
        readings = (0 until 4500).map { GlucoseReading(start.minusSeconds((4500L - it) * 300), 120, null) }
        start(login = site)
        compose.waitUntil(5_000) { live.historySent }
        assertEquals(listOf(2000, 2000, 500), uploads.map { it.readings.size })
        assertEquals(1, asked.count { it == 90 * 1440 })
        assertTrue(sources.load()!!.historySent)
    }

    @Test fun `insülin son 24 saatten başlayıp açık kalan günlerle aktarılır`() {
        val site = NightscoutLogin.parse("https://ornek.example", "")!!
        insulinLog = { from, to ->
            // Eksik okunan gün gönderilmez.
            val broken = Duration.between(from, Instant.now()).toDays() == 5L
            InsulinLog(listOf(Bolus("b$from", from, 1.0, null, false, false, null)), emptyList(), incomplete = broken, from, to)
        }
        start(login = site)
        compose.waitUntil(10_000) { live.insulinSentTo?.let { it > Instant.now().minusSeconds(60) } == true }
        // İlk aktarım: son gün, sonra 89 eski gün; eksik olan bir gün hariç.
        assertEquals(89, pumps.size)
        assertEquals(PumpEvents.Source("loop", "Nightscout"), pumps[0].source)
        assertEquals(1, pumps[0].events.size)
        assertTrue(Instant.parse(pumps[1].from) < Instant.now().minus(Duration.ofDays(89)))
        assertEquals(live.insulinSentTo!!.epochSecond, sources.load()!!.insulinSentTo)

        // Yeniden okunan son 24 saat yine gönderilir, eski günler gönderilmez.
        compose.onNodeWithContentDescription("Yenile").performClick()
        compose.waitForIdle()
        assertEquals(90, pumps.size)

        insulinLog = { from, to -> InsulinLog(emptyList(), emptyList(), incomplete = true, from, to) }
        compose.onNodeWithContentDescription("Yenile").performClick()
        compose.waitForIdle()
        shows("bazı kayıtları eksik gönderdi")
        assertEquals(90, pumps.size)
    }

    @Test fun `örnek günlüğe ölçüm kaydedilemez`() {
        start(personal = false, login = dexcom)
        shows("Önce Günlük sekmesinden kişisel günlüğe bağlanın")
        compose.onNodeWithText("Verileri kişisel günlüğe kaydet").assertIsNotEnabled()
        assertEquals(0, uploads.size)
    }
}
