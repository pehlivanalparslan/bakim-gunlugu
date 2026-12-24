package org.bakimgunlugu.app

import android.app.AlarmManager
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import org.bakimgunlugu.core.Heard
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.TestState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

/** "Uyarıyı alabildim mi?" denemesi. Sesin gerçekten duyulması yalnız gerçek telefonda sınanabilir. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h1600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlertCheckTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val realStore = LiveUpdates.openStore
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val shown get() = shadowOf(manager).getNotification(TEST_ALERT_ID)
    private fun lock(on: Boolean) = shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(on)
    private fun fact(name: String) = AlertCheck.facts(app).first { it.name == name }

    @Before fun setUp() {
        val store = CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        LiveUpdates.openStore = { store }
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        Alerts.setOn(app, true)
    }

    @After fun tearDown() { LiveUpdates.openStore = realStore }

    @Test fun `kilitli telefonda duyulan deneme geçer, sistem değişince bir kez hatırlatılır`() {
        assertEquals(TestState.NEVER, AlertCheck.result(app).state)
        AlertCheck.start(app)
        assertEquals(1, shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.size)
        assertEquals(TestState.WAITING, AlertCheck.result(app).state)
        assertNull(shown)
        lock(true)
        AlertTestReceiver().onReceive(app, Intent())
        assertNotNull(shown)
        assertEquals(TestState.ASK, AlertCheck.result(app).state)
        AlertCheck.answer(app, Heard.SOUND)
        assertEquals(TestState.PASSED, AlertCheck.result(app).state)
        assertNull(shown)

        AlertCheck.save(app, AlertCheck.load(app)!!.copy(system = "eski"))
        assertEquals(TestState.REPEAT, AlertCheck.result(app).state)
        repeat(2) { AlertCheck.remind(app) }
        assertEquals(1, manager.activeNotifications.count { it.id == 7 })
    }

    @Test fun `izin veya kanal kapalıysa deneme gösterilmiş sayılmaz`() {
        lock(true)
        AlertCheck.start(app)
        shadowOf(manager).setNotificationsEnabled(false)
        AlertCheck.show(app)
        assertNull(AlertCheck.load(app)!!.shownAt)
        assertEquals(TestState.FAILED, AlertCheck.result(app).state)
        assertTrue(fact("Bildirim izni").problem)
        shadowOf(manager).setNotificationsEnabled(true)
        assertEquals(TestState.FAILED, AlertCheck.result(app, Instant.now().plusSeconds(400)).state)
    }

    @Test fun `göremediği ayarı sorunsuz saymaz, sessizliği gösterir`() {
        assertEquals("Kontrol edilmedi", fact("Sensör uygulamasının kendi alarmı").value)
        assertEquals("Kontrol edilmedi", fact("Telefona ulaştığı an").value)
        assertTrue(fact("Son sensör ölçümü").problem)
        app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)
        assertTrue(fact("Alarm sesi düzeyi").problem)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        assertTrue(fact("Rahatsız Etmeyin").problem)
    }

    @Test fun `ekranda dener ve yanıtı sorar`() {
        compose.setContent { AppTheme { AlertCheckCard() } }
        compose.onNodeWithText("Denemeyi başlat").performClick()
        compose.waitForIdle()
        AlertCheck.show(app)
        compose.mainClock.advanceTimeBy(1_100)
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve("uyari-denemesi.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("Sesini duydum").performClick()
        // Ekran açıkken duyulan deneme kilitli telefonu kanıtlamaz.
        compose.onNodeWithText("Uyarı ekran açıkken fark edildi. Telefon kilitliyken de deneyin.").assertExists()
    }
}
