package org.bakimgunlugu.app

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import java.io.File
import java.time.Instant
import kotlin.math.sin
import kotlinx.serialization.json.Json
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.Food
import org.bakimgunlugu.core.FoodPick
import org.bakimgunlugu.core.FoodTable
import org.bakimgunlugu.core.GlucoseLimits
import org.bakimgunlugu.core.Forecast
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.formatIso
import org.bakimgunlugu.core.LiveFact
import org.bakimgunlugu.core.PhotoService
import org.bakimgunlugu.core.Portion
import org.bakimgunlugu.core.Report
import org.bakimgunlugu.core.Target
import org.bakimgunlugu.core.Trend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Tasarım yalnız görünümü değiştirir: aynı ekranın yazıları üç tasarımda aynıdır. Resimler build/designs klasörüne yazılır. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h3600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesignTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context = RuntimeEnvironment.getApplication()

    @After fun usual() {
        AppDesign.choose(context, Design.UFUK)
        AppLimits.save(context, GlucoseLimits.GENERAL)
    }

    private fun texts(node: SemanticsNode): List<String> = (
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    ) + node.children.flatMap(::texts)

    /** Çizimin kendi açıklaması tasarıma özgüdür. */
    private val own = listOf("Noktalı çizgiler", "Kalın halka", "Açık renkli bant", "Tipik gün:", "Her halka", "Her damla")

    private fun compare(name: String, content: @Composable () -> Unit) {
        AppDesign.restore(context)
        compose.setContent { AppTheme { Surface(content = content) } }
        val seen = Design.entries.associateWith { design ->
            AppDesign.choose(context, design)
            compose.waitForIdle()
            val file = File("build/designs/$name-${design.key}.png").apply { parentFile!!.mkdirs() }
            file.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            texts(compose.onRoot().fetchSemanticsNode()).also { all -> if (name !in listOf("ayar", "yemek")) assertTrue("$design: $all", all.any { it.contains("kişisel hedef değildir") || it.contains("hedef") }) }
                .filter { text -> own.none { it in text } }.flatMap { it.split(": ") }.sorted()
        }
        assertEquals(seen[Design.UFUK], seen[Design.KADRAN])
        assertEquals(seen[Design.UFUK], seen[Design.DAMLA])
    }

    private val now = Instant.now()
    private fun live(name: String, lastValue: Int?, minutesAgo: Long = 2, trend: Trend? = Trend.SLIGHT_UP, add: Boolean = false, extra: @Composable () -> Unit = {}) {
        val readings = if (lastValue == null) emptyList() else (260 downTo 0).filter { it !in 20..26 }.map {
            GlucoseReading(now.minusSeconds(minutesAgo * 60 + it * 300L), if (it == 0) lastValue else (130 + 65 * sin(it / 11.0)).toInt(), trend)
        }
        val info = LiveInfo("Dexcom · Ada Örnek", readings, listOf(LiveFact(true, "Bugün karbonhidrat", "85 g"), LiveFact(false, "Bugün bolus", "7,5 ünite")),
            "Son 24 saatte ölçüm yok.", now, if (add) ({ }) else null, {}, {})
        if (add) {
            // Tek dokunuşluk kayıt yalnız Kadran'dadır; diğerlerinde aynı seçimler "+" menüsündedir.
            compose.setContent { AppTheme { Surface { Column { LiveHero(info) } } } }
            AppDesign.choose(context, Design.KADRAN)
            compose.waitForIdle()
            File("build/designs/$name-kadran.png").apply { parentFile!!.mkdirs() }.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            listOf("Öğün", "İnsülin", "Şeker", "Diğer").forEach { compose.onNode(hasText(it) and hasClickAction()).assertHeightIsAtLeast(androidx.compose.ui.unit.Dp(48f)) }
        } else compare(name) { Column { LiveHero(info); extra() } }
    }

    @Test fun `canlı değer`() = live("canli", 142)
    @Test @Config(qualifiers = "+night") fun `canlı değer, koyu`() = live("canli-koyu", 142)
    /** Kişinin aralığında sarı, kırmızı ve 70 altı birlikte görünür; altta canlı grafik ve gece ekranının çizimi. */
    @Test fun `kişinin aralığı`() {
        AppLimits.save(context, GlucoseLimits.of(Target(90, 150, 70)))
        val readings = (260 downTo 0).map { GlucoseReading(now.minusSeconds(it * 300L), (118 + 78 * sin(it / 6.0)).toInt(), null) }
        // Sunucunun bir saatlik tahmini gibi; aralık zamanla genişler.
        val forecast = Forecast("records", Forecast.Start(formatIso(now), readings.last().mgdl), (5..60 step 5).map { Forecast.Point(it, 118 + it / 2, 118 - it / 4, 118 + it * 5 / 4) }, listOf("son 20 dakikanın yönü"))
        live("aralik", 142) { LiveChart(readings, now, 24, forecast = forecast) }
        compose.onNodeWithText("Tahmin").assertExists()
        compose.onNodeWithText("90–150 mg/dL, belirlediğiniz hedef aralıktır.").assertExists()
        listOf("Aralığın üstü", "Aralığın altı", "70 mg/dL altı").forEach { compose.onNodeWithText(it).assertExists() }
    }
    @Test @Config(qualifiers = "+night") fun `kişinin aralığı, koyu`() {
        AppLimits.save(context, GlucoseLimits.of(Target(90, 150, 70)))
        live("aralik-koyu", 142) { LiveChart((260 downTo 0).map { GlucoseReading(now.minusSeconds(it * 300L), (118 + 78 * sin(it / 6.0)).toInt(), null) }, now, 24) }
    }

    @Test fun `düşük değer`() = live("dusuk", 58, trend = Trend.DOUBLE_DOWN)
    @Test fun `eski değer`() = live("eski", 142, 27)
    @Test fun `ölçüm yok`() = live("yok", null)
    @Test fun `ölçülemeyecek kadar düşük`() = live("disinda", 30)
    @Test fun `tek dokunuşluk kayıt`() = live("kayit", 142, add = true)
    @Test @Config(qualifiers = "+w320dp", fontScale = 2f) fun `büyük yazı`() = live("buyuk", 142)

    @Test fun `günlük`() {
        val model = sampleModel(object : FakeDiary() { override fun day(day: String) = expected("2026-12-23") })
        compare("gunluk") { DailyScreen(model) }
    }

    @Test @Config(qualifiers = "+night") fun `günlük, koyu`() {
        val model = sampleModel(object : FakeDiary() { override fun day(day: String) = expected("2026-12-22") })
        compare("gunluk-koyu") { DailyScreen(model) }
    }

    @Test fun `rapor`() {
        val report = Json { ignoreUnknownKeys = true }.decodeFromString(Report.serializer(), File("../../contract/expected/report-14.json").readText())
        val model = sampleModel(object : FakeDiary() {
            override fun day(day: String) = expected("2026-12-23")
            override fun report(days: Int) = report
        })
        compare("rapor") { ReportScreen(model) }
    }

    private val rice = Food("pirinc-pilavi", "Pirinç pilavı", 28.0, 0.15, listOf(Portion("kepçe", 100.0)), group = "Pilav ve makarna")
    private fun meal(vararg picks: FoodPick) = MealEstimate(FoodTable(PhotoService.TEST, 0.15, 0.35, listOf(rice, rice.copy(id = "elma", name = "Elma", group = "Meyve"))), picks.toList())

    @Test fun `yiyecek listesi`() {
        val model = sampleModel(object : FakeDiary() { override fun day(day: String) = expected("2026-12-23") })
        compare("yemek") { MealScreen(model, meal(FoodPick.of(rice)), Modifier) }
    }

    @Test fun `ayarda tasarım seçilir`() {
        AppDesign.choose(context, Design.UFUK)
        compose.setContent { AppTheme { Surface { Column { DesignSetting() } } } }
        File("build/designs/ayar.png").apply { parentFile!!.mkdirs() }.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNode(hasContentDescription("Ufuk", substring = true) and isSelectable()).assertIsSelected()
        compose.onNode(hasContentDescription("Damla.", substring = true) and isSelectable()).performClick()
        compose.waitForIdle()
        assertEquals(Design.DAMLA, AppDesign.current)
        compose.onNode(hasContentDescription("Damla.", substring = true) and isSelectable()).assertIsSelected()
    }
}
