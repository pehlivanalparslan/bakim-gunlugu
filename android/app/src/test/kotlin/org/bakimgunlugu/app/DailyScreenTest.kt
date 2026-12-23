package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.asAndroidBitmap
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
private fun sampleModel(diary: Diary) =
    DayViewModel(CredentialStore(File("yok"), DiaryLogin.serializer()) { error("kullanılmaz") }, diary, io = Dispatchers.Unconfined)

// Bütün satırlar oluşsun diye ekran yüksek tutulur.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h6000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DailyScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun start(model: DayViewModel = model()) {
        compose.setContent { MaterialTheme(colorScheme = lightColorScheme()) { DailyScreen(model) } }
        compose.waitForIdle()
    }

    private fun click(text: String) {
        compose.onNode(hasText(text, substring = true) and hasClickAction()).performClick()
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
        shows("Bugün · 23 Aralık")
        click("Önceki gün")
        shows("22 Aralık 2026, Salı")
        click("Sonraki gün")
        shows("Bugün · 23 Aralık")
        compose.onNode(hasText("Sonraki gün", substring = true) and hasClickAction()).assertIsNotEnabled()
    }

    @Test fun `dört filtre ve bekleyen bolus`() {
        start()
        shows("14,55 ünite")
        row("13:50, Pompa bolusu, 3 ünite istendi, Başlatıldı, teyit bekliyor. Toplama katılmadı").assertExists()
        assert(rows("") == 39)
        click("Glukoz"); assert(rows("") == 15 && rows("Sensör|Parmak ucu") == 15)
        click("Öğün"); assert(rows("") == 3 && rows("Öğün:") == 3)
        click("İnsülin"); assert(rows("") == 21 && rows("bolus|Bolus|Bazal") == 21)
        click("Tümü"); assert(rows("") == 39)
    }

    @Test fun `kayıt açılır ve kapanır`() {
        start()
        compose.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription("07:50, Pompa bolusu", substring = true)), useUnmergedTree = true)
            .performClick()
        shows("pump-3100")
        shows("Örnek Loop (loop-3100)")
        click("Kapat")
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
        compose.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription("19:06, Elle girilen bolus", substring = true)), useUnmergedTree = true)
            .performClick()
        shows("22 Aralık 19:05, Pompa bolusu, 4,8 ünite, Örnek pompa")
        click("Ayrı doz olarak onayla")
        shows("İşlem tamamlanamadı")
        fail = false
        click("Ayrı doz olarak onayla")
        shows("32,3 ünite")
        row("19:06, Elle girilen bolus, 2 ünite verildi, Tamamlandı · Ayrı doz olarak onaylandı").assertExists()
        assert(sent.all { it == Triple("elle-2001", "pump-2103", true) })
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h1000dp-xhdpi")
    fun `ekran görüntüsü`() = capture("android.png")

    @Test @Config(sdk = [36], qualifiers = "w400dp-h1000dp-xhdpi", fontScale = 2.0f)
    fun `büyük yazı görüntüsü`() = capture("android-buyuk-yazi.png")

    private fun capture(name: String) {
        start()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream()
            .use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
