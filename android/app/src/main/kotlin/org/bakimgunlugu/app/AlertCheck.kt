package org.bakimgunlugu.app

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import org.bakimgunlugu.core.AlertTrial
import org.bakimgunlugu.core.Heard
import org.bakimgunlugu.core.TestResult
import org.bakimgunlugu.core.TestState
import org.bakimgunlugu.core.alertTestResult
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatIso
import org.bakimgunlugu.core.tr

private const val WAIT_SECONDS = 15
private const val REPEAT_ID = 7
private val UNKNOWN get() = tr("Kontrol edilmedi")

/** Uygulamanın görebildiği tek ayar. Göremediğini "Kontrol edilmedi" diye yazar, sorunsuz saymaz. */
internal class Fact(val name: String, val value: String, val problem: Boolean = false)

/** "Uyarıyı alabildim mi?" denemesi. Yalnız bu uygulamanın bildirim yolunu dener; sonucu kişi onaylar. */
object AlertCheck {
    private fun saved(context: Context) = context.getSharedPreferences("alert-check", Context.MODE_PRIVATE)

    fun load(context: Context): AlertTrial? = runCatching { saved(context).getString("test", null)?.let { Json.decodeFromString(AlertTrial.serializer(), it) } }.getOrNull()
    internal fun save(context: Context, test: AlertTrial) = saved(context).edit { putString("test", Json.encodeToString(AlertTrial.serializer(), test)) }

    internal val system: String get() = Build.FINGERPRINT

    /** Alarm sesi kulaklığa da gidebilir; hangisinin takılı olduğu denemeyle birlikte saklanır. */
    internal fun output(context: Context): String {
        val types = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        return when {
            types.any { it in wireless } -> tr("Bluetooth")
            types.any { it in wired } -> tr("Kablolu kulaklık")
            else -> tr("Telefonun hoparlörü")
        }
    }

    fun canShow(context: Context) = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        Alerts.channel(context)?.importance != NotificationManagerCompat.IMPORTANCE_NONE

    fun start(context: Context, now: Instant = Instant.now()) {
        NotificationManagerCompat.from(context).cancel(TEST_ALERT_ID)
        save(context, AlertTrial(now.toEpochMilli(), system, output(context)))
        // Gerçek uyarı gibi telefonu uykudan uyandırarak gelir.
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = SystemClock.elapsedRealtime() + WAIT_SECONDS * 1000
        val intent = PendingIntent.getBroadcast(context, 0, Intent(context, AlertTestReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent)
    }

    /** Gösterilemeyen deneme "gösterildi" diye yazılmaz. */
    internal fun show(context: Context, now: Instant = Instant.now()) {
        val test = load(context)?.takeIf { it.shownAt == null } ?: return
        if (!canShow(context)) return
        val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked || !context.getSystemService(PowerManager::class.java).isInteractive
        Alerts.test(context)
        save(context, test.copy(shownAt = now.toEpochMilli(), locked = locked))
    }

    fun answer(context: Context, heard: Heard) {
        load(context)?.let { save(context, it.copy(heard = heard)) }
        NotificationManagerCompat.from(context).cancel(TEST_ALERT_ID)
    }

    fun result(context: Context, now: Instant = Instant.now()): TestResult {
        if (!canShow(context)) return TestResult(TestState.FAILED, tr("Bildirimler kapalı; uyarı gelmez ve deneme yapılamaz."))
        return alertTestResult(load(context), system, output(context), now)
    }

    /** Sistem güncellemesinden sonraki ilk açılışta denemenin yinelenmesini bir kez hatırlatır. */
    fun remind(context: Context) {
        val test = load(context) ?: return
        if (!Alerts.isOn(context) || test.system == system || saved(context).getString("reminded", null) == system) return
        saved(context).edit { putString("reminded", system) }
        Reminders.createChannel(context)
        post(context, REPEAT_ID, NotificationCompat.Builder(context, REMINDER_CHANNEL).setSmallIcon(R.drawable.ic_drop)
            .setContentTitle(tr("Uyarı denemesini yineleyin")).setContentText(tr("Telefonun yazılımı güncellendi. Canlı sekmesinden uyarının hâlâ duyulduğunu deneyin."))
            .setAutoCancel(true).setContentIntent(openApp(context)).build())
    }

    internal fun facts(context: Context): List<Fact> {
        val source = LiveUpdates.openStore(context).load()
        val channel = Alerts.channel(context)
        val audio = context.getSystemService(AudioManager::class.java)
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM) * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        val allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        return listOf(
            Fact(tr("Bildirim izni"), if (allowed) tr("Açık") else tr("Kapalı"), !allowed),
            when {
                channel == null -> Fact(tr("Düşük şeker bildirimi"), UNKNOWN)
                channel.importance == NotificationManagerCompat.IMPORTANCE_NONE -> Fact(tr("Düşük şeker bildirimi"), tr("Kapatılmış"), true)
                channel.importance < NotificationManagerCompat.IMPORTANCE_DEFAULT || channel.sound == null -> Fact(tr("Düşük şeker bildirimi"), tr("Sessize alınmış"), true)
                else -> Fact(tr("Düşük şeker bildirimi"), if (channel.shouldVibrate()) tr("Sesli, titreşimli") else tr("Sesli, titreşimsiz"))
            },
            Fact(tr("Alarm sesi düzeyi"), tr("%{0}", volume), volume == 0),
            when (context.getSystemService(NotificationManager::class.java).currentInterruptionFilter) {
                NotificationManager.INTERRUPTION_FILTER_ALL -> Fact(tr("Rahatsız Etmeyin"), tr("Kapalı"))
                NotificationManager.INTERRUPTION_FILTER_NONE -> Fact(tr("Rahatsız Etmeyin"), tr("Tam sessizlik; uyarı duyulmaz"), true)
                NotificationManager.INTERRUPTION_FILTER_ALARMS -> Fact(tr("Rahatsız Etmeyin"), tr("Yalnız alarmlar çalar; deneyerek doğrulayın"), true)
                NotificationManager.INTERRUPTION_FILTER_PRIORITY -> Fact(tr("Rahatsız Etmeyin"), tr("Açık; alarmlara izin verildiği kontrol edilmedi"), true)
                else -> Fact(tr("Rahatsız Etmeyin"), UNKNOWN)
            },
            Fact(tr("Ses çıkışı"), output(context)),
            Fact(tr("Pil kısıtlaması"), if (battery) tr("Kapalı") else tr("Açık; uyarı gecikebilir"), !battery),
            Fact(tr("Son sensör ölçümü"), source?.last?.let { formatDateTime(formatIso(it.time)) } ?: tr("Yok"), source?.last?.isStale(Instant.now()) != false),
            Fact(tr("Telefona ulaştığı an"), source?.arrivedAt?.let { formatDateTime(formatIso(Instant.ofEpochMilli(it))) } ?: UNKNOWN),
            Fact(tr("Sensör uygulamasının kendi alarmı"), UNKNOWN),
            Fact(tr("Telefon üreticisinin ek pil ve odak ayarları"), UNKNOWN),
        )
    }

    private val wireless = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID)
    private val wired = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
}

class AlertTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = AlertCheck.show(context)
}

@Composable
internal fun AlertCheckCard() {
    val context = LocalContext.current
    var result by remember { mutableStateOf(AlertCheck.result(context)) }
    var facts by remember { mutableStateOf(AlertCheck.facts(context)) }
    fun refresh() {
        result = AlertCheck.result(context)
        facts = AlertCheck.facts(context)
    }
    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose {}
    }
    LaunchedEffect(result.state) {
        while (result.state == TestState.WAITING) {
            delay(1_000)
            refresh()
        }
    }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Uyarıyı alabildim mi?"), style = Type.section)
            if (result.state == TestState.PASSED) Text(result.text) else Notice { NoticeText(result.text, strong = result.state == TestState.WAITING) }
            if (result.state == TestState.ASK) Heard.entries.forEach { heard ->
                SecondButton(heard.label) { AlertCheck.answer(context, heard); refresh() }
            }
            AlertCheck.load(context)?.let { Small(tr("Son deneme: {0}", formatDateTime(formatIso(Instant.ofEpochMilli(it.startedAt))))) }
            Lines(facts.map { Line(it.name, null, null, it.value, it.problem) })
            if (!AlertCheck.canShow(context)) SecondButton(tr("Bildirim ayarlarını aç")) { openNotificationSettings(context) }
            else if (result.state != TestState.WAITING) SecondButton(if (result.state == TestState.NEVER) tr("Denemeyi başlat") else tr("Yeniden dene")) { AlertCheck.start(context); refresh() }
            Small(tr("Düğmeye basınca telefonu kilitleyin; {0} saniye sonra örnek uyarı gelir. Deneme yalnız bu uygulamanın bildirim yolunu kapsar. Sensörün kendi alarmını açık bırakın. En az ayda bir, yazılım güncellemesinden ve kulaklık bağladıktan sonra yineleyin.", WAIT_SECONDS))
        }
    }
}
