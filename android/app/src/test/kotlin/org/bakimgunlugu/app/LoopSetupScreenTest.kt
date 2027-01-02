package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.LoopSetup
import org.bakimgunlugu.core.LoopSetupInput
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.parseCare
import org.bakimgunlugu.core.parseHealth
import org.bakimgunlugu.core.parseLoopSetup
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h6400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoopSetupScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val sample = parseLoopSetup(File("../../contract/expected/loop-setup.json").readText())
    private val fresh = sample.copy(accepted = false, app = null, github = null, done = emptyList(), steps = emptyList(), checkedAt = null, build = null)
    private var view = sample
    private var problem: DiaryException? = null
    private val sent = mutableListOf<Any>()

    private inner class Fake : FakeDiary() {
        override fun day(day: String) = expected("2026-12-23")
        override fun care() = parseCare(File("../../contract/expected/care.json").readText())
        override fun health() = parseHealth(File("../../contract/expected/health.json").readText())
        override fun loopSetup(): LoopSetup { problem?.let { throw it }; return view }
        override fun saveLoopSetup(input: LoopSetupInput): LoopSetup { sent += input; view = view.copy(accepted = input.accepted, done = input.done); return view }
        override fun checkLoopSetup(): LoopSetup { sent += "check"; problem?.let { throw it }; return view }
        override fun deleteLoopSetup() { sent += "delete"; view = fresh }
    }

    private fun start() {
        val diary = DayViewModel(CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { error("kullanılmaz") }, Fake(),
            clock = { Instant.parse("2026-12-28T09:00:00Z") }, io = Dispatchers.Unconfined)
        val live = LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") })
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        click("Bakım")
        click("Loop veya Trio kurulumu")
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).also { runCatching { it.performScrollTo() } }.performClick()
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        val out = File("build/ekran").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `uyarı onaylanmadan adımlar görünmez`() {
        view = fresh
        start()
        shows("onaylı tıbbi cihaz değildir")
        hides("Hangisini kuracaksınız?")
        compose.onNodeWithText("Devam et").assertIsNotEnabled()
        capture("loop-uyari")
        click("Okudum. Kurulumun ve kullanımın sorumluluğu bende.")
        click("Devam et")
        assertEquals(listOf<Any>(LoopSetupInput(accepted = true)), sent)
        shows("Hangisini kuracaksınız?")
        shows("Omnipod DASH")
    }

    @Test fun `sonuçlar ve bitiş günü görünür, resmî sayfa açılır`() {
        start()
        shows("8 Ocak gününe kadar açılır, 11 gün kaldı")
        shows("9/14 adım tamam")
        shows("bilgisayar ayıramadı")
        capture("loop-adimlar")
        click(sample.steps.first { it.code == "testflight" }.links.first().name)
        assertEquals(sample.steps.first { it.code == "testflight" }.links.first().url, shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.dataString)
    }

    @Test fun `işaret öncekileri korur, ad saklanıp denetlenir, hata adımları silmez`() {
        start()
        compose.onAllNodes(hasText("Bu adımı tamamladım") and isToggleable()).onFirst().performClick()
        compose.waitForIdle()
        assertEquals(sample.done + "testflight", (sent.single() as LoopSetupInput).done)
        sent.clear()
        problem = DiaryException(DiaryProblem.OTHER, "GitHub yanıt vermiyor.")
        compose.onNodeWithContentDescription("GitHub adınız").performTextReplacement(" baska-ad ")
        click("Denetle")
        assertEquals("baska-ad", (sent[0] as LoopSetupInput).github)
        assertEquals("check", sent[1])
        shows("GitHub yanıt vermiyor.")
        shows("adım tamam")
    }

    @Test fun `silme onay ister`() {
        start()
        click("Kurulum kaydını sil")
        assertEquals(emptyList<Any>(), sent)
        click("Evet, sil")
        assertEquals(listOf<Any>("delete"), sent)
        shows("Başlamadan önce")
    }
}
