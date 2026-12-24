package org.bakimgunlugu.app

import android.content.Intent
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
import org.bakimgunlugu.core.NewsView
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.parseCare
import org.bakimgunlugu.core.parseHealth
import org.bakimgunlugu.core.parseNews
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
class NewsScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private var problem: DiaryException? = null
    private var view = parseNews(File("../../contract/expected/news.json").readText())

    private inner class Fake : FakeDiary() {
        override fun day(day: String) = expected("2026-12-23")
        override fun care() = parseCare(File("../../contract/expected/care.json").readText())
        override fun health() = parseHealth(File("../../contract/expected/health.json").readText())
        override fun news(): NewsView { problem?.let { throw it }; return view }
    }

    private fun start() {
        val diary = DayViewModel(CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { error("kullanılmaz") }, Fake(),
            clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)
        val live = LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") })
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        click("Bakım")
        click("Haberler ve hesaplar")
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        compose.onNode((hasText(text) or hasContentDescription(text)) and hasClickAction()).also { runCatching { it.performScrollTo() } }.performClick()
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        val out = File("build/ekran").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun lastOpened(): Intent? = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity

    @Test fun `haberler uyarıyla gösterilir, dile göre süzülür ve özgün sayfa açılır`() {
        start()
        shows("tıbbi öneri değildir")
        shows("başlıklar uydurmadır")
        shows("Örnek Gazete · 23 Aralık 11:00 · Türkçe")
        capture("haberler")
        click("Almanca")
        hides("Örnek Gazete")
        click("Beispiel: Neue Beratungsstelle für Typ-1-Diabetes eröffnet")
        click("Araştırmalar")
        shows("Sample Journal · 22 Aralık")
        shows("Tek bir çalışma kesin sonuç sayılmaz")
        click("Geri")
        shows("Yapılacaklar")
    }

    @Test fun `hesaplar uygulamayla bağı olmadığı notuyla gösterilir`() {
        start()
        click("Hesaplar")
        shows("uygulamayı önermezler")
        shows("Örnek video: Sensörü nasıl takıyorum?")
        compose.onNodeWithContentDescription("Selahattin Uz (Tip 1 Sohbetleri), YouTube").assertHasClickAction()
        hides("YouTube Hizmet Şartları")
        capture("hesaplar")
    }

    @Test fun `yanıt vermeyen kaynak boş liste gibi görünmez`() {
        view = view.copy(service = "live", items = emptyList(), failed = listOf("world"))
        start()
        shows("Haber siteleri şu anda yanıt vermiyor")
        hides("haber bulunamadı")
        hides("uydurmadır")
        click("Araştırmalar")
        shows("Yeni yayın bulunamadı.")
    }

    @Test fun `sunucuya ulaşılamazsa yeniden denenir`() {
        problem = DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
        start()
        shows("Haberler alınamadı.")
        problem = null
        click("Yeniden dene")
        hides("Haberler alınamadı.")
        shows("Örnek Gazete")
        assertEquals(null, lastOpened())
    }
}
