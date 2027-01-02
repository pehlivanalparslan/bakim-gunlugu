package org.bakimgunlugu.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Observer
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.LoopStatus
import org.bakimgunlugu.core.LoopStatusSource
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.inOrder
import org.bakimgunlugu.core.line
import org.bakimgunlugu.core.nextBackgroundPoll

// Uygulama kapalıyken yenileme: ön plan hizmeti süreci yaşatır, çalar saat (AlarmManager) telefonu bir sonraki
// ölçüm anında uyandırır. Pil kısıtlaması kaldırılmazsa uyuyan telefonda çalar saat en sık 9 dakikada bir çalar.

/** Bildirim ve ana ekran bileşeninin ortak ayarı ve deposu. */
object LiveUpdates {
    // Testlerde değiştirilir.
    internal var openStore: (Context) -> CredentialStore<SavedSource> =
        { CredentialStore(File(it.applicationContext.noBackupFilesDir, "source"), SavedSource.serializer()) }
    internal var makeSource: (SourceLogin) -> GlucoseSource = { it.makeSource() }
    internal var io: CoroutineDispatcher = Dispatchers.IO

    private fun settings(context: Context) = context.getSharedPreferences("live", Context.MODE_PRIVATE)

    fun isOn(context: Context) = settings(context).getBoolean("on", false)

    fun setOn(context: Context, on: Boolean) {
        settings(context).edit { putBoolean("on", on) }
        // Uyarılar bu hizmetin aldığı ölçümle çalışır.
        if (!on) Alerts.setOn(context, false)
        sync(context)
    }

    /** Giriş, ayar veya son ölçüm değişince çağrılır. */
    fun sync(context: Context) {
        val saved = openStore(context).load()
        updateWidgets(context, saved)
        WatchLink.send(context, saved)
        // Hizmet durduysa araçtaki değer de kalkar.
        if (!isOn(context) || saved == null) CarDisplay.clear(context)
        val notifications = NotificationManagerCompat.from(context)
        notifications.cancel(SIGN_IN_ID)
        if (!Alerts.isOn(context) || saved == null) Alerts.clear(context)
        if (isOn(context) && saved != null && saved.rejected == null) {
            // Android arka plandan başlatmaya izin vermezse uygulama bir sonraki açılışında başlatır.
            runCatching { ContextCompat.startForegroundService(context, Intent(context, LiveService::class.java)) }
        } else {
            context.stopService(Intent(context, LiveService::class.java))
            alarms(context).cancel(alarmIntent(context))
            notifications.cancel(NOTIFICATION_ID)
            // Ayrı bildirimdir; duran hizmet kendi bildirimini kaldırırken bunu götürmez.
            if (isOn(context) && saved != null) {
                notify(context, Glance.NeedsApp, null)
                Alerts.check(context, saved, emptyList())
            }
        }
    }
}

private fun alarms(context: Context) = context.getSystemService(AlarmManager::class.java)

private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(
    context, 0, Intent(context, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

private fun setAlarm(context: Context, wait: Duration) {
    val alarms = alarms(context)
    val at = SystemClock.elapsedRealtime() + wait.toMillis()
    val exact = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent(context))
    else alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent(context))
}

/** Sorgu bitene kadar telefon yeniden uyumasın; takılan sorgu pili bitirmesin diye süre sınırlıdır. */
private object Awake {
    private var lock: PowerManager.WakeLock? = null

    fun hold(context: Context) {
        val held = lock ?: context.applicationContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bakimgunlugu:olcum").apply { setReferenceCounted(false) }.also { lock = it }
        held.acquire(90_000)
    }

    fun release() {
        lock?.takeIf { it.isHeld }?.release()
    }
}

/** Saklanan ölçümün saati milisaniyeye yuvarlanır. */
internal fun sameTime(a: GlucoseReading?, b: GlucoseReading?) = a?.time?.toEpochMilli() == b?.time?.toEpochMilli()

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Awake.hold(context)
        // Hizmet zaten çalışıyorsa yeniden başlatma izni gerekmez.
        LiveService.running?.let { return it.check() }
        // Sistem hizmeti durdurmuş; şimdi başlatılamazsa zincir kopmasın.
        setAlarm(context, Duration.ofMinutes(10))
        LiveUpdates.sync(context)
    }
}

/** Telefon açılınca ve uygulama güncellenince yenileme ve hatırlatmalar kendiliğinden sürer. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        LiveUpdates.sync(context)
        Reminders.show(context)
        Recheck.schedule(context)
        AlertCheck.remind(context)
    }
}

class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store by lazy { LiveUpdates.openStore(this) }
    private var source: Pair<SourceLogin, GlucoseSource>? = null
    /** Son ölçümler; şekerin yönü ve yüksek kaldığı süre buradan hesaplanır. */
    private var recent = emptyList<GlucoseReading>()
    /** Loop'un son yazdığı durum; telefona yazılmaz. */
    private var loop: LoopStatus? = null
    private var failures = 0
    private var checking = false
    private var askedAt = 0L
    /** Android Auto bağlı mı. Bağlantı kurulunca yeni ölçüm beklenmeden gösterilir. */
    private var inCar = false
    private val car by lazy { CarDisplay.connection(this) }
    private val carChanged = Observer<Int> {
        inCar = it == CarConnection.CONNECTION_TYPE_PROJECTION
        CarDisplay.show(this, store.load(), inCar)
    }

    /** Ekran açılınca veya internet gelince, beklenen ölçüm gecikmişse çalar saat beklenmez. */
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkSoon()
    }
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch { if (failures > 0) checkSoon() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = this
        ContextCompat.registerReceiver(this, screen, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        if (CarDisplay.available) car.observeForever(carChanged)
    }

    override fun onDestroy() {
        running = null
        if (CarDisplay.available) car.removeObserver(carChanged)
        CarDisplay.clear(this)
        unregisterReceiver(screen)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        scope.cancel()
        Awake.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val saved = store.load()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, liveNotification(this, Glance.of(saved, Instant.now()), saved?.person), type)
        }.isSuccess
        if (!started || saved == null || !LiveUpdates.isOn(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        check()
        return START_STICKY
    }

    private fun checkSoon() {
        if (SystemClock.elapsedRealtime() - askedAt > 20_000) check()
    }

    /** Ölçüm zamanı geldiyse kaynağa sorar, ekranları yeniler ve bir sonraki uyanmayı kurar. */
    fun check() {
        if (checking) return
        checking = true
        Awake.hold(this)
        scope.launch {
            try {
                val saved = store.load()
                if (saved != null && saved.rejected == null) {
                    // Açık uygulama ölçümü zaten almış olabilir.
                    val fresh = saved.last?.let { Duration.between(it.time, Instant.now()).seconds in 0..314 } == true
                    // Uyarılar yönü de ister; açık uygulamanın aldığı tek ölçüm yetmez.
                    val enough = !Alerts.isOn(this@LiveService) || sameTime(recent.lastOrNull(), saved.last)
                    if (fresh && enough) failures = 0 else ask(saved)
                }
                show()
                // Uyarı önce gelir; günlük bilgisayarı kapalıysa beklenmez.
                Attentions.check(this@LiveService)
            } finally {
                checking = false
                Awake.release()
            }
        }
    }

    private suspend fun ask(saved: SavedSource) {
        askedAt = SystemClock.elapsedRealtime()
        val login = saved.login
        // Aynı oturum sürer; her ölçümde yeniden giriş yapılmaz.
        val current = source?.takeIf { it.first == login }?.second ?: LiveUpdates.makeSource(login).also {
            source = login to it
            recent = emptyList()
            loop = null
        }
        // Yüksek uyarısı seçilen sürenin tamamını görmek ister.
        val minutes = if (Alerts.isOn(this)) Alerts.settings(this).historyMinutes else 60
        try {
            val readings = inOrder(withContext(LiveUpdates.io) { current.readings(minutes) })
            val latest = readings.lastOrNull()
            failures = 0
            if (latest != null) recent = readings
            if (latest != null) store.update(login) { it.received(latest, Instant.now()) }
            // Okunamazsa eskisi, süresi dolana kadar kalır.
            if (current is LoopStatusSource) loop = runCatching { withContext(LiveUpdates.io) { current.loopStatus(Instant.now()) } }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: loop
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures += 1
            val error = (e as? SourceException)?.error
            if (error?.needsSignIn == true) store.update(login) { it.copy(rejected = error) }
        }
    }

    private fun show() {
        val now = Instant.now()
        val saved = store.load()
        updateWidgets(this, saved, now)
        WatchLink.send(this, saved)
        CarDisplay.show(this, saved, inCar, now)
        if (saved == null || saved.rejected != null) {
            // Reddedilen giriş yeniden denenmez; hesap kilitlenmesin.
            LiveUpdates.sync(this)
            return
        }
        notify(this, Glance.of(saved, now), saved.person, loop?.line(now))
        Alerts.check(this, saved, recent, now)
        setAlarm(this, nextBackgroundPoll(saved.last?.time, now, failures))
    }

    companion object {
        /** Yalnız ana iş parçacığında kullanılır. */
        internal var running: LiveService? = null
            private set
    }
}
