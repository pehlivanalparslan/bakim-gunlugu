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
import org.bakimgunlugu.core.AccountLogin
import org.bakimgunlugu.core.Bolus
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseUpload
import org.bakimgunlugu.core.HealthLogin
import org.bakimgunlugu.core.HealthRecords
import org.bakimgunlugu.core.InsulinLog
import org.bakimgunlugu.core.InsulinSource
import org.bakimgunlugu.core.NightscoutLogin
import org.bakimgunlugu.core.PumpEvents
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Vendor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Sensörden ayrı bağlanan pompa; sahte kaynakla. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PumpTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val sent = mutableListOf<PumpEvents>()
    private val fake = object : FakeDiary() {
        override fun signIn(password: String) {}
        override fun day(day: String) = expected("2026-12-23")
        override fun saveGlucose(upload: GlucoseUpload) {}
        override fun savePumpEvents(events: PumpEvents) { sent += events }
    }
    private val asked = mutableListOf<SourceLogin>()
    private var failure: SourceError? = null
    /** Kaynağın kayıtları buraya kadar geldi. */
    private var until = Instant.now().minusSeconds(3600)

    private fun <T> store(name: String, type: kotlinx.serialization.KSerializer<T>) =
        CredentialStore(File(folder.root, name), type) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
    private val sources by lazy { store("source", SavedSource.serializer()) }
    private val pumps by lazy { store("pump", SavedSource.serializer()) }

    private fun source(login: SourceLogin) = object : InsulinSource {
        override fun readings(minutes: Int) = listOf(GlucoseReading(Instant.now().minusSeconds(60), 120, null))
        override fun insulin(from: Instant, to: Instant): InsulinLog {
            asked += login
            failure?.let { throw SourceException(it) }
            val end = minOf(to, until)
            val bolus = Bolus("b$from", from.plusSeconds(60), 2.5, null, false, false, null)
            return InsulinLog(listOf(bolus).filter { it.time < end }, emptyList(), incomplete = false, from, end)
        }
    }
    private val live by lazy { LiveViewModel(sources, makeSource = ::source, io = Dispatchers.Unconfined) }
    private fun newPump() = PumpViewModel(pumps, makeSource = ::source, io = Dispatchers.Unconfined)
    private val pump by lazy { newPump() }

    private fun start() {
        val diaries = store("diary", DiaryLogin.serializer())
        diaries.save(DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23"))
        val diary = DayViewModel(diaries, fake, makeDiary = { fake }, io = Dispatchers.Unconfined)
        compose.setContent { AppTheme { MainScreen(live, diary, pump = pump) } }
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun click(text: String) {
        val node = hasText(text) and hasClickAction()
        if (compose.onAllNodes(node and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) compose.onNode(node).performScrollTo()
        compose.onNode(node).performClick()
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `Health Connect'e yazan uygulama seçilir`() {
        val real = HealthRecords.phone
        val drip = HealthLogin("com.example.drip", "xDrip+")
        HealthRecords.phone = object : HealthRecords {
            override fun apps() = listOf(drip, HealthLogin("com.example.sensor", "Sensör uygulaması"))
            override fun glucose(packageName: String, from: Instant, to: Instant) = listOf(Instant.now().minusSeconds(60) to 131.0)
        }
        try {
            start()
            click("Canlı")
            click("Sensörü bağla")
            click("Health Connect")
            shows("Android izin sorunca")
            shows("Arka planda okuma izni vermezseniz")
            hides("Şifre")
            capture("health-connect.png")
            click("Bağlan")
            shows("Hangi uygulamanın kayıtları okunsun?")
            assertNull(sources.load())
            click("xDrip+")
            assertEquals(drip, sources.load()!!.login)
        } finally { HealthRecords.phone = real }
    }

    @Test fun `pompa sensörden ayrı bağlanır, denenir ve kesilir`() {
        start()
        click("Canlı")
        click("Pompa bağla")
        shows("Pompa kayıtları hangi sistemden gelsin?")
        hides("LibreLinkUp")
        capture("pompa-secimi.png")
        compose.onNode(hasText("Glooko") and hasClickAction()).performClick()
        shows("İlk kullanımda dozları ve saatlerini pompanın ekranıyla karşılaştırın")
        compose.onNodeWithContentDescription("Glooko e-postası").performTextReplacement("ornek@example.com")
        compose.onNodeWithContentDescription("Glooko şifresi").performTextReplacement("yanlis")
        failure = SourceError.BAD_LOGIN
        click("Bağlan")
        shows("Glooko girişi kabul etmedi")
        assertNull(pumps.load())

        failure = null
        click("Bağlantıyı dene")
        shows("Son 24 saatte 1 bolus var")
        capture("pompa-giris.png")
        click("Bağlan")
        assertEquals(Vendor.GLOOKO, pumps.load()!!.login.vendor)
        assertNull(sources.load())
        shows("Sonraki dozlar bilinmiyor; pompanın ekranına bakın.")
        capture("pompa-bagli.png")

        click("Son 24 saatin insülin kayıtları")
        shows("Bazallar")
        compose.onNodeWithContentDescription("Geri").performClick()
        click("Glooko")
        click("Bağlantıyı kes")
        click("Kes ve girişi sil")
        shows("Pompa bağla")
        assertNull(pumps.load())
    }

    @Test fun `pompa bağlıyken insülin yalnız ondan yazılır, gelmeyen gün gönderilmiş sayılmaz`() {
        val glooko = AccountLogin(Vendor.GLOOKO, "ornek@example.com", "x", false)
        sources.save(SavedSource(NightscoutLogin.parse("https://ornek.example", "")!!))
        val now = Instant.now()
        until = now.minus(Duration.ofHours(84))
        pumps.save(SavedSource(glooko, insulinSentTo = now.minus(Duration.ofDays(5)).epochSecond))
        start()
        compose.waitUntil(5_000) { sent.size == 2 }
        assertEquals(setOf("Glooko"), sent.map { it.source.name }.toSet())
        assertEquals(until.epochSecond, pumps.load()!!.insulinSentTo)
        shows("Glooko son 24 saat için insülin kaydı vermedi.")

        // Kayıtlar günler sonra yüklenince ara tamamlanır: son 24 saat, sonra 2,5 gün.
        until = now.minusSeconds(3600)
        compose.runOnIdle { pump.refreshNow() }
        compose.waitForIdle()
        assertEquals(6, sent.size)
        assertEquals(until.epochSecond, pumps.load()!!.insulinSentTo)
        click("Günlük")
        shows("Pompa dozları Glooko kaynağından geç gelir")

        // Seçim sensörünkinden ayrıdır.
        click("Canlı")
        click("Pompa dozlarını kişisel günlüğe kaydet")
        assertEquals(false to null, pumps.load()!!.toDiary to sources.load()!!.toDiary)
        compose.runOnIdle { pump.refreshNow() }
        compose.waitForIdle()
        assertEquals(6, sent.size)
    }

    @Test fun `reddedilen giriş kendiliğinden yeniden denenmez`() {
        failure = SourceError.LOCKED
        pumps.save(SavedSource(AccountLogin(Vendor.GLOOKO, "ornek@example.com", "x", false)))
        start()
        compose.waitUntil(5_000) { pumps.load()!!.rejected == SourceError.LOCKED }
        val before = asked.size
        val again = newPump()
        assertEquals(SourceError.LOCKED, again.error)
        kotlinx.coroutines.runBlocking { again.poll() }
        assertEquals(before, asked.size)
        failure = null
        compose.runOnIdle { pump.refreshNow() }
        compose.waitUntil(5_000) { pumps.load()!!.rejected == null }
        assertTrue(pump.insulin != null && pump.error == null)
    }
}
