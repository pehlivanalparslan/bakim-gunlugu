package org.bakimgunlugu.wear

import android.app.Application
import android.graphics.Bitmap
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.tiles.renderer.TileRenderer
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.Trend
import org.bakimgunlugu.core.WatchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun state(minutesAgo: Long, mgdl: Int = 142, trend: Trend? = Trend.SLIGHT_UP) = WatchState(GlucoseReading(Instant.now().minusSeconds(minutesAgo * 60), mgdl, trend))

/** Ekran görüntüleri wear/build/ekranlar içine yazılır. Gerçek saat burada sınanmaz. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w227dp-h227dp-round-watch-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatchTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun save(bitmap: Bitmap, name: String) =
        File("build/ekranlar").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun tileTexts(state: WatchState?): List<List<String>> = tile(app, state, Instant.now()).tileTimeline!!.timelineEntries.map { entry ->
        ((entry.layout!!.root as LayoutElementBuilders.Box).contents.single() as LayoutElementBuilders.Column).contents
            .map { (it as LayoutElementBuilders.Text).text!!.value }
    }

    @Test fun `kutucukta eskiyen değer kendiliğinden kalkar`() {
        val state = state(3)
        val entries = tile(app, state, Instant.now()).tileTimeline!!.timelineEntries
        assertEquals(state.last!!.staleAt.toEpochMilli(), entries[0].validity!!.endMillis)
        assertEquals(entries[0].validity!!.endMillis, entries[1].validity!!.startMillis)
        val (current, stale) = tileTexts(state)
        assertEquals("142 ↗", current[0])
        assertEquals("Güncel değil", stale[0])
        assertTrue(current[2].startsWith("Ölçüm "))
        assertEquals(listOf("Güncel değil"), tileTexts(state(16)).map { it[0] })
        assertEquals("Bağlantı gerekli", tileTexts(null).single()[0])
    }

    @Test fun `kadranda değer yalnız 15 dakika geçerlidir`() {
        val state = state(3, trend = Trend.DOUBLE_DOWN)
        val now = Instant.now()
        val shown = timeline(app, ComplicationType.SHORT_TEXT, state, now)!!
        val entry = shown.timelineEntries.single()
        assertEquals(state.last!!.staleAt, entry.validity.end)
        fun text(data: Any?) = (data as ShortTextComplicationData).text.getTextAt(app.resources, now).toString()
        assertEquals("142↓↓", text(entry.complicationData))
        assertEquals("—", text(shown.defaultComplicationData))
        assertTrue(text(entry.complicationData).length <= ShortTextComplicationData.MAX_TEXT_LENGTH)
        assertEquals("—", text(timeline(app, ComplicationType.SHORT_TEXT, state(16), now)!!.defaultComplicationData))
        val long = timeline(app, ComplicationType.LONG_TEXT, state, now)!!.timelineEntries.single().complicationData as LongTextComplicationData
        assertTrue(long.text.getTextAt(app.resources, now).toString().startsWith("142 mg/dL ↓↓ · 3"))
        assertNull(timeline(app, ComplicationType.RANGED_VALUE, state, now))
    }

    @Test fun `telefondan gelen kayıt saklanır, silinince kalkar`() {
        Watch.receive(app, state(1).encode())
        Watch.restore(app)
        assertEquals(142, Watch.state!!.last!!.mgdl)
        Watch.receive(app, null)
        Watch.restore(app)
        assertNull(Watch.state)
    }

    @Test fun `kutucuk çizilir`() {
        val parent = FrameLayout(app)
        val entry = tile(app, state(3).copy(person = "Deniz"), Instant.now()).tileTimeline!!.timelineEntries[0]
        TileRenderer(app, { it.run() }) {}.inflateAsync(entry.layout!!, ResourceBuilders.Resources.Builder().build(), parent).get(10, TimeUnit.SECONDS)
        val size = 454
        parent.measure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, size, size)
        save(Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).apply { drawColor(android.graphics.Color.BLACK) }.let(parent::draw) }, "kutucuk")
    }

    @Test fun `ekranda güncel değer`() {
        compose.setContent { WatchScreen(state(3)) }
        compose.onNodeWithContentDescription("142 mg/dL, yükseliyor", substring = true).assertExists()
        save(compose.onRoot().captureToImage().asAndroidBitmap(), "saat-guncel")
    }

    @Test fun `ekranda eski değer büyük yazmaz`() {
        compose.setContent { WatchScreen(state(20).copy(person = "Deniz")) }
        compose.onNodeWithContentDescription("Deniz, Güncel değil. Son: 142 mg/dL", substring = true).assertExists()
        save(compose.onRoot().captureToImage().asAndroidBitmap(), "saat-eski")
    }

    @Test fun `telefonda kapalıyken nereden açılacağını söyler`() {
        compose.setContent { WatchScreen(null) }
        compose.onNodeWithText("Telefonda açın").assertExists()
        save(compose.onRoot().captureToImage().asAndroidBitmap(), "saat-kapali")
    }
}
