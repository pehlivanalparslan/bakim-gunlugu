package org.bakimgunlugu.desktop

import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bakimgunlugu.core.DexcomLogin
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.ScreenLogin
import org.bakimgunlugu.core.SourceDraft
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.Target
import org.bakimgunlugu.core.Trend

/** Veriler üretilmiştir. Resimler desktop/build/ekranlar içine yazılır. Mac Anahtar Zinciri ve Windows DPAPI burada sınanmaz. */
class DesktopTest {
    private val folder: Path = Files.createTempDirectory("gosterge")
    private val store = Store(folder)
    private var now = Instant.now()
    private val login = DexcomLogin("ornek", "cok-gizli", DexcomRegion.OUTSIDE_US)
    private fun reading(minutesAgo: Long, mgdl: Int = 142, trend: Trend? = Trend.SLIGHT_UP) = GlucoseReading(now.minusSeconds(minutesAgo * 60), mgdl, trend)
    private val day get() = (36 downTo 0).filter { it !in 20..23 }.map { reading(it * 5L + 2, (135 + 75 * sin(it / 5.0)).roundToInt(), if (it == 0) Trend.SLIGHT_UP else null) }

    @AfterTest fun clean() { folder.toFile().deleteRecursively() }

    private fun feed(answer: () -> List<GlucoseReading>) = Feed(store, { object : GlucoseSource { override fun readings(minutes: Int) = answer() } }, clock = { now })

    @Test fun `giriş diskte açık durmaz ve yalnız aynı anahtarla açılır`() {
        store.save(Saved(SavedSource(login)))
        assertEquals(login, Store(folder).load().source!!.login)
        Files.list(folder).forEach { assertFalse("cok-gizli" in Files.readAllBytes(it).decodeToString()) }
        Files.write(folder.resolve("anahtar"), ByteArray(32))
        assertNull(Store(folder).load().source)
    }

    @Test fun `bağlanmadan değer göstermez ve kaynağa sormaz`() {
        val feed = feed { error("sorulmamalı") }
        assertFalse(feed.due)
        feed.poll()
        assertEquals(Glance.NeedsApp, feed.shown().glance)
        assertEquals("—", trayText(feed.shown()))
    }

    @Test fun `yeni ölçüm gelir, gelmezse 15 dakikada eskir`() {
        store.save(Saved(SavedSource(login)))
        var answer = { listOf(reading(1)) }
        val feed = feed { answer() }
        assertTrue(feed.due)
        feed.poll()
        assertEquals("142 ↗", trayText(feed.shown()))
        assertFalse(feed.due)
        now = now.plusSeconds(5 * 60)
        assertTrue(feed.due)
        answer = { throw SourceException(SourceError.OFFLINE) }
        feed.poll()
        assertNotNull(feed.shown().problem)
        assertEquals("142 ↗", trayText(feed.shown()))
        now = now.plusSeconds(10 * 60)
        assertEquals("—", trayText(feed.shown()))
        assertTrue(tip(feed.shown(), now).startsWith("Güncel değil. Son: 142 mg/dL"))
    }

    @Test fun `reddedilen giriş bir daha denenmez`() {
        store.save(Saved(SavedSource(login, last = reading(1))))
        val feed = feed { throw SourceException(SourceError.BAD_LOGIN) }
        feed.poll()
        now = now.plusSeconds(3600)
        assertFalse(feed.due)
        assertEquals(Glance.NeedsApp, feed.shown().glance)
        assertFalse(Feed(Store(folder), clock = { now }).due)
    }

    @Test fun `kaynak kabul etmezse giriş saklanmaz`() {
        val draft = SourceDraft.of(null).copy(account = "ornek", secret = "yanlis")
        assertFailsWith<SourceException> { feed { throw SourceException(SourceError.BAD_LOGIN) }.connect(draft) { null } }
        assertNull(Store(folder).load().source)
        val feed = feed { day }
        assertTrue(feed.connect(draft) { null })
        assertEquals("ornek", Store(folder).load().source!!.login.account)
        feed.disconnect()
        assertEquals(Saved(), Store(folder).load())
        assertEquals(Glance.NeedsApp, feed.shown().glance)
    }

    @Test fun `günlük ekranı kaldırılınca değer kalkar`() {
        store.save(Saved(screen = ScreenLogin("ev:8443", "", "anahtar")))
        var removed = false
        val feed = Feed(store, readScreen = { if (removed) throw DiaryException(DiaryProblem.SIGNED_OUT, "") else ScreenLogin.Seen(day, Target(80, 160, 70)) }, clock = { now })
        feed.poll()
        assertNotNull(feed.shown().current)
        assertEquals(80..160, feed.shown().range)
        removed = true
        feed.poll()
        assertNull(feed.shown().current)
        assertTrue("Yeni kodla" in feed.shown().problem!!)
    }

    @Test fun `gizlenen değer hiçbir yerde yazmaz`() {
        store.save(Saved(SavedSource(login, last = reading(1)), hidden = true))
        val feed = feed { day }
        feed.poll()
        val shown = feed.shown()
        assertEquals("•••", trayText(shown))
        assertEquals("Değer gizli", tip(shown, now))
        assertTrue(shown.readings.isEmpty())
        assertFalse(Regex("\\d") in shown.spoken, shown.spoken)
    }

    private fun draw(view: GlanceView, shown: Shown, design: String, name: String) {
        view.look = Look(design)
        view.shown = shown
        view.size = view.preferredSize
        val image = BufferedImage(view.width * 2, view.height * 2, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply { scale(2.0, 2.0) }.let(view::paint)
        save(image, name)
    }

    private fun save(image: BufferedImage, name: String) = ImageIO.write(image, "png", File("build/ekranlar").apply { mkdirs() }.resolve("$name.png"))

    @Test fun `pencereler ve simgeler çizilir`() {
        val good = Shown(Glance.ofReading(day.last(), now), day, "Deniz")
        for (design in listOf("ufuk", "kadran", "damla")) draw(GlanceView(true), good, design, "buyuk-$design")
        draw(GlanceView(false), good, "", "kucuk")
        draw(GlanceView(false), good.copy(hidden = true, readings = emptyList()), "", "kucuk-gizli")
        draw(GlanceView(true), Shown(Glance.ofReading(reading(20), now), day, problem = "Dexcom sunucusuna ulaşılamıyor. İnternet bağlantısını kontrol edin."), "", "buyuk-eski")
        save(trayImage(good, Look(""), 32), "simge-windows")
        val low = good.copy(glance = Glance.ofReading(reading(1, 58), now))
        save(trayImage(low, Look(""), 32), "simge-windows-dusuk")
        val bar = menuBarImage(good)
        assertEquals(22, bar.getHeight(null))
        assertTrue(bar.getWidth(null) in 30..80)
        save(bar.resolutionVariants[1] as BufferedImage, "menu-cubugu")
    }

    @Test fun `dil değişince bağlantı yazısı da değişir`() {
        try {
            Language.use("en")
            assertFalse("Menüden" in Shown(Glance.NeedsApp).detail)
        } finally { Language.use("tr") }
    }
}
