package org.bakimgunlugu.app

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationCompat
import androidx.lifecycle.MutableLiveData
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.DexcomLogin
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.Trend
import org.bakimgunlugu.core.WatchState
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private val login = DexcomLogin("ornek", "dogru", DexcomRegion.OUTSIDE_US)
private fun reading(minutesAgo: Long, mgdl: Int = 142) = GlucoseReading(Instant.now().minusSeconds(minutesAgo * 60), mgdl, Trend.SLIGHT_UP)

/** Saate ve araca giden değer. Gerçek saat ve Android Auto burada sınanmaz. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OtherScreensTest {
    @get:Rule val folder = TemporaryFolder()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val store by lazy { CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") } }
    private val car = MutableLiveData(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
    private val sent = mutableListOf<String?>()
    private var next = reading(0)

    private val realStore = LiveUpdates.openStore
    private val realSource = LiveUpdates.makeSource
    private val realCar = CarDisplay.connection
    private val realWatch = WatchLink.open

    @Before fun setUp() {
        LiveUpdates.openStore = { store }
        LiveUpdates.makeSource = { object : GlucoseSource { override fun readings(minutes: Int) = listOf(next) } }
        LiveUpdates.io = Dispatchers.Unconfined
        CarDisplay.connection = { car }
        WatchLink.open = {
            object : WatchLink.Link {
                override fun put(state: String) { sent += state }
                override fun clear() { sent += null }
                override fun watchReady(answer: (Boolean?) -> Unit) = answer(true)
            }
        }
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        store.save(SavedSource(login, last = reading(1)))
        LiveUpdates.setOn(app, true)
    }

    @After fun tearDown() {
        LiveUpdates.openStore = realStore
        LiveUpdates.makeSource = realSource
        LiveUpdates.io = Dispatchers.IO
        CarDisplay.connection = realCar
        WatchLink.open = realWatch
    }

    private fun run() = Robolectric.buildService(LiveService::class.java).create().startCommand(0, 1)
    private val shown: Notification? get() = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(CAR_ID)
    private val Notification.messages get() = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(this)!!.messages
    private val Notification.sender get() = messages.single().person!!.name.toString()
    private val Notification.silent get() = flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
    private fun arrives(reading: GlucoseReading) {
        store.save(SavedSource(login, last = reading(6)))
        next = reading
        AlarmReceiver().onReceive(app, Intent())
    }

    @Test fun `araç ve saat açılmadan hiçbir yere değer gitmez`() {
        car.value = CarConnection.CONNECTION_TYPE_PROJECTION
        val service = run()
        assertNull(shown)
        assertTrue(sent.isEmpty())
        service.destroy()
    }

    @Test fun `araca bağlanınca değer görünür, ayrılınca kalkar`() {
        CarDisplay.setOn(app, true)
        val service = run()
        assertNull(shown)
        car.value = CarConnection.CONNECTION_TYPE_PROJECTION
        val first = shown!!
        assertEquals("142 mg/dL ↗", first.sender)
        assertTrue(first.messages.single().text!!.startsWith("142 mg/dL, yükseliyor, saat "))
        assertTrue(!first.silent)
        // Uygulama durdurulsa bile Android bildirimi ölçüm eskiyince kaldırır.
        assertTrue(first.timeoutAfter in 13 * 60_000L..14 * 60_000L)
        // Android Auto'nun istediği iki eylem.
        val actions = (0 until NotificationCompat.getInvisibleActions(first).size).map { NotificationCompat.getInvisibleActions(first)[it] }
        assertEquals(setOf(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ, NotificationCompat.Action.SEMANTIC_ACTION_REPLY), actions.map { it.semanticAction }.toSet())
        assertTrue(actions.none { it.showsUserInterface })
        assertNull(app.getSystemService(NotificationManager::class.java).getNotificationChannel(first.channelId).sound)
        car.value = CarConnection.CONNECTION_TYPE_NOT_CONNECTED
        assertNull(shown)
        service.destroy()
    }

    @Test fun `yeni ölçüm sessiz yenilenir, düşük öne çıkar`() {
        CarDisplay.setOn(app, true)
        car.value = CarConnection.CONNECTION_TYPE_PROJECTION
        val service = run()
        arrives(reading(0, 150))
        assertEquals("150 mg/dL ↗", shown!!.sender)
        assertTrue(shown!!.silent)
        arrives(reading(0, 62))
        assertTrue(!shown!!.silent)
        arrives(reading(0, 60))
        assertTrue(shown!!.silent)
        LiveUpdates.setOn(app, false)
        assertNull(shown)
        service.destroy()
    }

    @Test fun `eski değer araçta yazmaz`() {
        CarDisplay.setOn(app, true)
        car.value = CarConnection.CONNECTION_TYPE_PROJECTION
        val service = run()
        next = reading(20)
        store.save(SavedSource(login, last = reading(20)))
        AlarmReceiver().onReceive(app, Intent())
        assertEquals("Güncel değil", shown!!.sender)
        service.destroy()
    }

    @Test fun `saate her ölçüm gider, kapatınca silinir`() {
        WatchLink.setOn(app, true)
        val service = run()
        arrives(reading(0, 155))
        val state = WatchState.decode(sent.last()!!)!!
        assertEquals(155, state.last!!.mgdl)
        assertTrue(sent.none { it != null && "dogru" in it })
        LiveUpdates.setOn(app, false)
        assertNull(sent.last())
        LiveUpdates.setOn(app, true)
        assertNotNull(sent.last())
        WatchLink.setOn(app, false)
        assertNull(sent.last())
        service.destroy()
    }
}
