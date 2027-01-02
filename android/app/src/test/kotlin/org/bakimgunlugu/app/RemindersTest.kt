package org.bakimgunlugu.app

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.Me
import org.bakimgunlugu.core.Reminder
import org.bakimgunlugu.core.SavedReminders
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.parseCare
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val sample = parseCare(File("../../contract/expected/care.json").readText())
private const val HOME = "192.168.1.20:8443"

/** Bakım hatırlatmaları; veriler üretilmiştir. Uyuyan gerçek telefondaki gecikme burada sınanmaz. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemindersTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun <T> store(name: String, type: kotlinx.serialization.KSerializer<T>) = CredentialStore(File(folder.root, name), type) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
    private val reminders by lazy { store("reminders", SavedReminders.serializer()) }
    private val realStore = Reminders.openStore
    private val now = Instant.parse("2026-12-23T11:00:00Z")

    @Before fun setUp() {
        Reminders.openStore = { reminders }
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun tearDown() { Reminders.openStore = realStore }

    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.map { Instant.ofEpochMilli(it.triggerAtMs) }
    private val shown get() = app.getSystemService(NotificationManager::class.java).activeNotifications.map { it.tag }
    private fun view(vararg reminders: Reminder) = sample.copy(reminders = reminders.toList(), ketone = null)
    private val set = Reminder("device-set", "2026-12-23T15:00:00+03:00", "İnfüzyon seti değişim zamanı", "Kaydedin.")
    private val eye = Reminder("checkup-eye", "2026-12-25T10:00:00+03:00", "Göz kontrolü yaklaşıyor", "Randevu alın.")

    @Test fun `sıradaki için uyanır, zamanı gelince bir kez gösterir`() {
        Reminders.setOn(app, true)
        Reminders.update(app, HOME, view(set, eye), now)
        assertEquals(listOf(Instant.parse("2026-12-23T12:00:00Z")), alarms)
        assertTrue(shown.isEmpty())
        Reminders.show(app, Instant.parse("2026-12-23T12:00:05Z"))
        assertEquals(listOf("device-set"), shown)
        assertEquals(listOf(Instant.parse("2026-12-25T07:00:00Z")), alarms)
        assertEquals(listOf(eye), reminders.load()!!.reminders)
    }

    @Test fun `ayrıntısı gizlenen bildirim yalnız bakım zamanını yazar`() {
        Reminders.setOn(app, true)
        Reminders.setHidden(app, true)
        Reminders.update(app, HOME, view(set), now)
        Reminders.show(app, now.plusSeconds(4000))
        val extras = app.getSystemService(NotificationManager::class.java).activeNotifications.single().notification.extras
        assertEquals("Bakım zamanı", extras.getString("android.title"))
        assertTrue("set" !in extras.keySet().joinToString { extras.get(it).toString() }.lowercase())
    }

    @Test fun `iş yapılınca bildirim kalkar ve yeni zaman kurulur`() {
        Reminders.setOn(app, true)
        Reminders.update(app, HOME, view(set), now)
        Reminders.show(app, now.plusSeconds(4000))
        assertEquals(listOf("device-set"), shown)
        // Bekleyen iş sunucunun listesinden düşse de bildirim durur.
        Reminders.update(app, HOME, view(eye), now.plusSeconds(4100))
        assertEquals(listOf("device-set"), shown)
        Reminders.update(app, HOME, view(set.copy(at = "2026-12-26T15:00:00+03:00")), now.plusSeconds(5000))
        assertTrue(shown.isEmpty())
        assertEquals(listOf(Instant.parse("2026-12-26T12:00:00Z")), alarms)
    }

    @Test fun `geciken çalar saatin bildirimi yeni listeyle kaybolmaz`() {
        Reminders.setOn(app, true)
        Reminders.update(app, HOME, view(set), now)
        Reminders.update(app, HOME, view(eye), now.plusSeconds(4000))
        assertEquals(listOf("device-set"), shown)
    }

    @Test fun `kapatınca, bağlantı kalkınca ve başka günlükte eski hatırlatma kalmaz`() {
        Reminders.update(app, HOME, view(set), now)
        assertTrue("Kapalıyken kurulmaz", alarms.isEmpty())
        for (end in listOf({ Reminders.setOn(app, false) }, { Reminders.update(app, null, null, now) }, { Reminders.update(app, "192.168.1.30:8443", null, now) })) {
            Reminders.setOn(app, true)
            Reminders.update(app, HOME, view(set, eye), now)
            Reminders.show(app, now.plusSeconds(4000))
            end()
            assertTrue(alarms.isEmpty())
            assertTrue(shown.isEmpty())
            assertNull(reminders.load())
        }
    }

    @Test fun `iki çocuğun hatırlatması birlikte durur, erişimi biteninki silinir`() {
        Reminders.setOn(app, true)
        val (ece, can) = listOf("a", "b").map { DiaryLogin(HOME, "", name = "teyze", many = true, diary = it).who }
        Reminders.update(app, ece, view(set), now, "Ece")
        Reminders.update(app, can, view(set.copy(at = "2026-12-23T15:10:00+03:00"), eye), now, "Can")
        assertEquals(listOf(Instant.parse("2026-12-23T12:00:00Z")), alarms)
        Reminders.show(app, now.plusSeconds(7200))
        val titles = app.getSystemService(NotificationManager::class.java).activeNotifications.map { it.notification.extras.getString("android.title") }
        assertEquals(setOf("Ece: ${set.title}", "Can: ${set.title}"), titles.toSet())
        // Birinin işi yapılınca ötekinin bildirimi durur.
        Reminders.update(app, ece, view(set.copy(at = "2026-12-26T15:00:00+03:00")), now.plusSeconds(7300), "Ece")
        assertEquals(listOf("b device-set"), shown)
        Reminders.keepOnly(app, setOf(ece), now.plusSeconds(7400))
        assertTrue(shown.isEmpty())
        assertEquals(listOf(Instant.parse("2026-12-26T12:00:00Z")), alarms)
        Reminders.update(app, "baska:443 teyze\na", null, now, "Ece")
        assertNull(reminders.load())
    }

    @Test fun `telefon açılınca yeniden kurulur`() {
        Reminders.setOn(app, true)
        val later = Instant.now().plusSeconds(86_400)
        reminders.save(SavedReminders(HOME, listOf(set.copy(at = "2026-12-01T10:00:00+03:00"), eye.copy(at = later.toString()))))
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(listOf("device-set"), shown)
        assertEquals(listOf(later.toEpochMilli()), alarms.map { it.toEpochMilli() })
    }

    @Test fun `açılan kart hatırlatmaları kurar`() {
        val care = view(eye.copy(at = Instant.now().plusSeconds(86_400).toString()))
        compose.setContent { AppTheme { RemindersCard(HOME, care) } }
        compose.onNodeWithText("Hatırlatmaları aç").performClick()
        compose.waitForIdle()
        assertEquals(1, alarms.size)
        compose.onNodeWithText("Hatırlatmaları kapat").assertExists()
        File("build/screenshots").apply { mkdirs() }.resolve("hatirlatma-karti.png").outputStream()
            .use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("Hatırlatmaları kapat").performClick()
        compose.waitForIdle()
        assertTrue(alarms.isEmpty())
    }

    /** Başka cihazda yapılan değişiklik Bakım sekmesine girmeden de telefona ulaşır. */
    @Test fun `uygulama açılınca bakım bölümü okunur`() {
        val reads = AtomicInteger()
        val care = view(eye.copy(at = Instant.now().plusSeconds(86_400).toString()))
        val diary = object : FakeDiary() {
            override fun signIn(password: String) {}
            override fun day(day: String) = expected("2026-12-23")
            override fun care(): CareView = care.also { reads.incrementAndGet() }
        }
        fun open() {
            val logins = store("diary", DiaryLogin.serializer()).apply { save(DiaryLogin(HOME, "ABCDEFGHJKLMNP23")) }
            val live = LiveViewModel(store("source", SavedSource.serializer()))
            val day = DayViewModel(logins, diary, makeDiary = { diary }, io = Dispatchers.Unconfined)
            compose.setContent { AppTheme { MainScreen(live, day) } }
            compose.waitForIdle()
        }
        Reminders.setOn(app, true)
        open()
        assertEquals(1, reads.get())
        assertEquals(1, alarms.size)
    }

    /** Davetli kişinin bakım izni geri alınınca telefonunda eski hatırlatma kalmaz; izinler okunamadıysa silinmez. */
    @Test fun `izin kalkınca hatırlatmalar silinir, çevrimdışı açılışta kalır`() {
        var me: Me? = null
        val diary = object : FakeDiary() {
            override fun signIn(password: String) {}
            override fun me() = me ?: throw DiaryException(DiaryProblem.OTHER, "Sunucuya ulaşılamadı.")
            override fun day(day: String) = expected("2026-12-23")
        }
        val login = DiaryLogin(HOME, "ABCDEFGHJKLMNP23", name = "teyze")
        val model = DayViewModel(store("diary", DiaryLogin.serializer()).apply { save(login) }, diary, makeDiary = { diary }, io = Dispatchers.Unconfined)
        Reminders.setOn(app, true)
        Reminders.update(app, model.who, view(eye.copy(at = Instant.now().plusSeconds(86_400).toString())))
        val live = LiveViewModel(store("source", SavedSource.serializer()))
        compose.setContent { AppTheme { MainScreen(live, model) } }
        compose.waitForIdle()
        assertEquals(1, alarms.size)
        me = Me("x", "Teyze", "Refakatçi", false, listOf("glucose"))
        compose.runOnIdle { model.load("2026-12-23") }
        compose.waitForIdle()
        assertTrue(alarms.isEmpty())
        assertNull(reminders.load())
    }

    @Test fun `örnek veriler için bildirim kurulmaz`() {
        compose.setContent { AppTheme { RemindersCard(null, sample) } }
        compose.onNodeWithText("Örnek veriler için bildirim kurulmaz", substring = true).assertExists()
        compose.onNodeWithText("Hatırlatmaları aç").assertDoesNotExist()
    }
}
