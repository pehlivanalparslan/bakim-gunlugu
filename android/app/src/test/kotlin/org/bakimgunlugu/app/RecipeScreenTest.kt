package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Food
import org.bakimgunlugu.core.FoodTable
import org.bakimgunlugu.core.PhotoService
import org.bakimgunlugu.core.Recipe
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.parseCare
import org.bakimgunlugu.core.parseHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h2600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipeScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }
    private val recipes = json.decodeFromString<List<Recipe>>(File("../../contract/expected/recipes.json").readText())
    private var problem: DiaryException? = null
    private lateinit var diary: DayViewModel

    private inner class Fake : FakeDiary() {
        override fun day(day: String) = expected("2026-12-23")
        override fun care() = parseCare(File("../../contract/expected/care.json").readText())
        override fun health() = parseHealth(File("../../contract/expected/health.json").readText())
        override fun foods() = FoodTable(PhotoService.NONE, 0.15, 0.35, json.decodeFromString<List<Food>>(File("../../contract/foods.json").readText()))
        override fun recipes(): List<Recipe> { problem?.let { throw it }; return recipes }
    }

    private fun start() {
        diary = DayViewModel(CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { error("kullanılmaz") }, Fake(),
            clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)
        val live = LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") })
        compose.setContent { AppTheme { MainScreen(live, diary) } }
        click("Bakım")
        click("Tarifler")
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun click(text: String) {
        compose.onAllNodes((hasText(text) or hasContentDescription(text)) and hasClickAction()).onFirst().also { runCatching { it.performScrollTo() } }.performClick()
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        // Resimler arka planda açılır.
        Thread.sleep(600)
        compose.waitForIdle()
        val out = File("build/ekran").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `her tarifin resmi uygulamadadır`() {
        val files = RuntimeEnvironment.getApplication().assets.list("")!!.toSet()
        assertEquals(emptyList<String>(), recipes.map { it.picture }.filterNot { it in files })
    }

    @Test fun `tarif miktarı onaylanınca öğüne girer`() {
        start()
        shows("Sıradaki öğün için")
        capture("tarifler")
        click("Kahvaltı, Tümünü gör (7)")
        click("Lorlu menemen")
        shows("karbonhidrat, 1 porsiyonda")
        click("Porsiyonu artır")
        shows("3 porsiyon")
        capture("tarif")
        click("Besin değerleri")
        shows("Karbonhidrat (lif hariç)")
        shows("düşük şekeri düzeltmek için uygun değildir")
        capture("tarif-besin")
        click("Tariflere dön")
        shows("Daha az göster")
        click("Lorlu menemen")
        click("Öğüne ekle")
        shows("Miktar: porsiyon")
        // Kişi onaylamadan öğüne bir şey yazılmaz.
        assertEquals(0, diary.meal!!.picks.size)
        compose.onAllNodesWithText("gram, tartıldı").assertCountEquals(0)
        capture("tarif-miktar")
        click("Artır")
        click("Öğüne ekle")
        assertEquals(listOf("1,5"), diary.meal!!.picks.map { it.amount })
        // Öğünün içinden de seçilir.
        click("Tariflerden seç")
        click("Öğle yemeği, Tümünü gör (7)")
        click("Kinoalı nohut salatası")
        click("Öğüne ekle")
        click("Öğüne ekle")
        click("Tahmini forma yaz")
        assertEquals("Lorlu menemen, Kinoalı nohut salatası", diary.draft!!.mealName)
        assertNull(diary.meal)
    }

    @Test fun `vazgeçilen tarif yeniden sorulmaz`() {
        start()
        click("Kahvaltı, Tümünü gör (7)")
        click("Lorlu menemen")
        click("Öğüne ekle")
        click("Vazgeç")
        shows("Karbonhidrat tahmini")
        assertNull(diary.meal!!.asked)
        assertEquals(0, diary.meal!!.picks.size)
    }

    @Test fun `gluten süzgeci uyarıyla çalışır`() {
        start()
        click("Gluten içeren malzemesi yok")
        shows("gluten bulaşmış olabilir")
        compose.onAllNodesWithText("Avokadolu yumurtalı ekmek").assertCountEquals(0)
        click("Gluten içeren malzemesi yok")
        shows("Sıradaki öğün için")
    }

    @Test fun `tarifler alınamazsa yeniden denenir`() {
        problem = DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
        start()
        shows("Tarifler alınamadı.")
        problem = null
        click("Yeniden dene")
        shows("Sıradaki öğün için")
    }
}
