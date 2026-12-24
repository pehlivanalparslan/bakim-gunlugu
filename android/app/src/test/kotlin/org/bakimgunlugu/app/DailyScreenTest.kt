package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.background
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Arka ucun yerine sözleşmenin beklenen çıktıları kullanılır. */
private fun model() = sampleModel(object : FakeDiary() {
    override fun day(day: String) = expected(if (day == "today") "2026-12-23" else day)
})

/** Bağlantı kurulmamış, yani örnek kipteki uygulama. */
internal fun sampleModel(diary: Diary) =
    DayViewModel(CredentialStore(File("yok"), DiaryLogin.serializer()) { error("kullanılmaz") }, diary, io = Dispatchers.Unconfined)

// Bütün satırlar oluşsun diye ekran yüksek tutulur.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h6000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DailyScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun start(model: DayViewModel = model()) {
        compose.setContent { AppTheme { DailyScreen(model) } }
        compose.waitForIdle()
    }

    private fun click(text: String) {
        compose.onNode((hasText(text, substring = true) or hasContentDescription(text)) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun open(spoken: String) {
        compose.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription(spoken, substring = true)), useUnmergedTree = true).performClick()
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onNodeWithText(text, substring = true).assertExists()
    private fun row(spoken: String) = compose.onNode(hasContentDescription(spoken, substring = true), useUnmergedTree = true)
    private fun rows(pattern: String) =
        compose.onAllNodes(SemanticsMatcher("satır") { node ->
            node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }
                ?.any { Regex("^\\d\\d:\\d\\d, .*(?:$pattern)").containsMatchIn(it) } == true
        }, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun `önceki güne gidip geri döner`() {
        start()
        shows("23 Aralık Çarşamba")
        click("Önceki gün")
        shows("Dün")
        shows("22 Aralık Salı")
        click("Önceki gün")
        shows("21 Aralık Pazartesi")
        click("Sonraki gün")
        click("Sonraki gün")
        shows("23 Aralık Çarşamba")
        compose.onNode(hasContentDescription("Sonraki gün") and hasClickAction()).assertIsNotEnabled()
    }

    @Test fun `dört filtre ve bekleyen bolus`() {
        start()
        shows("14,55")
        shows("Toplam kısmi, üç eksik var")
        shows("Örnek veri. Gerçek sağlık verisi girmeyin.")
        shows("70–180 mg/dL genel aralıktır, kişisel hedef değildir.")
        row("13:50, Pompa bolusu, 3 ünite istendi, Başlatıldı, teyit bekliyor. Toplama katılmadı").assertExists()
        val folds = { listOf("Sensör ölçümleri, 90–176", "Bazal, 9 ünite").map { row(it).isDisplayed() } }
        fun choose(filter: String) = compose.onNode(hasText(filter) and isSelectable()).performClick()
        assert(rows("") == 11 && folds() == listOf(true, true))
        choose("Şeker"); assert(rows("") == 1 && rows("Parmak ucu") == 1 && folds() == listOf(true, false))
        choose("Öğün"); assert(rows("") == 3 && rows("Öğün:") == 3 && folds() == listOf(false, false))
        choose("İnsülin"); assert(rows("") == 7 && rows("bolus|Bolus") == 7 && folds() == listOf(false, true))
        choose("Tümü"); assert(rows("") == 11)
    }

    @Test fun `sensör satırı saatlere, saat tek tek ölçümlere açılır`() {
        start()
        open("Sensör ölçümleri")
        assert(rows("Sensör") == 14)
        open("13:00, Sensör")
        shows("23 Aralık 13:55")
        click("Geri")
        assert(rows("Sensör") == 14)
        click("Geri")
        shows("Teyitli insülin")
        open("Bazal, 9 ünite")
        assert(rows("Bazal") == 14)
    }

    @Test fun `öğün ve doz işaretleri bilinmeyen miktarı ayırır, öneri ve iptali göstermez`() {
        val events = expected("2026-12-23").events
        assert(mealMarks(events).map { it.label to it.known } == listOf("45 g" to true, "? g" to false, "60 g" to true))
        val (small, doses) = doseMarks(events).partition { it.small }
        assert(small.size == 2 && doses.map { it.label to it.known } == listOf("4,5" to true, "0,8" to true, "3?" to false))
        assert(chartRange(listOf(90, 176)) == 50..250 && chartRange(listOf(39, 262)) == 30..300 && chartRange(emptyList()) == 50..250)
    }

    @Test fun `kayıt açılır ve kapanır`() {
        start()
        open("07:50, Pompa bolusu")
        shows("pump-3100")
        shows("Örnek Loop (loop-3100)")
        click("Geri")
        compose.onNodeWithText("pump-3100").assertDoesNotExist()
    }

    @Test fun `bağlantı hatasında veri gösterilmez`() {
        start(sampleModel(object : FakeDiary() {
            override fun day(day: String) = throw DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
        }))
        shows("Veri alınamadı")
        compose.onNodeWithText("Teyitli insülin").assertDoesNotExist()
    }

    @Test fun `olası kopya ayrı doz olarak onaylanır`() {
        val sent = mutableListOf<Triple<String, String, Boolean>>()
        var fail = true
        start(sampleModel(object : FakeDiary() {
            override fun setSeparate(id: String, otherId: String, separate: Boolean) {
                sent += Triple(id, otherId, separate)
                if (fail) throw DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
            }
            override fun day(day: String): DayView {
                val view = expected("2026-12-22")
                return if (sent.isEmpty() || fail) view else view.copy(
                    summary = view.summary.copy(total = 32.3, gaps = emptyList()),
                    events = view.events.map {
                        if (it.id != "elle-2001") it
                        else it.copy(possibleDuplicateOf = null, separateConfirmable = null, separateFrom = "pump-2103", countedUnits = 2.0)
                    },
                )
            }
        }))
        click("1 kayıt başka bir kaydın kopyası olabilir")
        shows("19:05 · Pompa bolusu")
        shows("19:06 · Elle girilen bolus")
        shows("1 dakika arayla, 22 Aralık")
        shows("32,3")
        capture("kopya.png")
        click("Ayrı doz olarak onayla")
        shows("İşlem tamamlanamadı")
        fail = false
        click("Ayrı doz olarak onayla")
        shows("Teyitli insülin")
        shows("32,3")
        row("19:06, Elle girilen bolus, 2 ünite verildi, Tamamlandı · Ayrı doz olarak onaylandı").assertExists()
        assert(sent.all { it == Triple("elle-2001", "pump-2103", true) })
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h2200dp-xhdpi")
    fun `ekran görüntüsü`() { start(); capture("android.png") }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h2200dp-night-xhdpi")
    fun `koyu tema görüntüsü`() { start(); capture("android-koyu.png") }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h2600dp-xhdpi", fontScale = 2.0f)
    fun `büyük yazı görüntüsü`() { start(); capture("android-buyuk-yazi.png") }

    /** Alt sayfanın kendisi ayrı pencerede çizilir; görüntüsü için yalnız içeriği açılır. */
    private fun menu(name: String) {
        compose.setContent { AppTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(Tint.background)) { AddChoices(Adding.entries) {} } } }
        listOf("Öğün", "Set veya sensör", "Not").forEach(::shows)
        capture(name)
    }
    @Test @Config(sdk = [36], qualifiers = "w400dp-h700dp-xhdpi") fun `ekleme menüsü`() = menu("ekle-menusu.png")
    @Test @Config(sdk = [36], qualifiers = "w400dp-h1300dp-night-xhdpi", fontScale = 2.0f) fun `ekleme menüsü büyük yazı ve koyu tema`() = menu("ekle-menusu-buyuk-yazi.png")

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream()
            .use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
