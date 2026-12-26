package org.bakimgunlugu.app

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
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
import org.bakimgunlugu.core.AlertKind
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.recheckAfter
import org.bakimgunlugu.core.recheckText
import org.bakimgunlugu.core.tr

internal const val RECHECK_ID = 8

/** Düşük için şeker verildikten 15 dakika sonra yeniden ölçmeyi hatırlatır. Şeker uyarıları kapalıyken de çalışır. */
object Recheck {
    private fun saved(context: Context) = context.getSharedPreferences("recheck", Context.MODE_PRIVATE)

    /** Sayacın dolacağı an; sayaç yoksa null. */
    fun at(context: Context): Instant? = saved(context).getLong("at", 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    /** [kind]: bildirimdeki düğmeyle başlatıldıysa susacak uyarı. */
    fun start(context: Context, kind: AlertKind? = null, now: Instant = Instant.now()) {
        NotificationManagerCompat.from(context).cancel(RECHECK_ID)
        Alerts.treated(context, kind ?: AlertKind.LOW, now)
        saved(context).edit { putLong("at", (now + recheckAfter).toEpochMilli()) }
        schedule(context)
    }

    fun stop(context: Context) {
        saved(context).edit { remove("at") }
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
        NotificationManagerCompat.from(context).cancel(RECHECK_ID)
    }

    /** Telefon yeniden başlayınca da çağrılır; geçmiş zaman için sistem hemen çalar. */
    fun schedule(context: Context) {
        val at = at(context)?.toEpochMilli() ?: return
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context))
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context))
    }

    internal fun show(context: Context, now: Instant = Instant.now()) {
        if (at(context) == null) return
        saved(context).edit { remove("at") }
        val text = recheckText(LiveUpdates.openStore(context).load()?.last, now, Alerts.settings(context).low)
        post(context, RECHECK_ID, NotificationCompat.Builder(context, Alerts.glucoseChannel(context)).setSmallIcon(R.drawable.ic_drop)
            .setContentTitle(tr("15 dakika doldu: yeniden ölçün")).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
            .setContentIntent(openApp(context)).addAction(0, TREATED, treatedIntent(context, AlertKind.LOW)).build())
    }

    internal val TREATED get() = tr("Şeker verdim, 15 dk say")

    internal fun treatedIntent(context: Context, kind: AlertKind): PendingIntent = PendingIntent.getBroadcast(
        context, kind.ordinal, Intent(context, TreatedReceiver::class.java).putExtra(KIND, kind.name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun alarm(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, RecheckReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class RecheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Recheck.show(context)
}

/** Bildirimdeki "Şeker verdim" düğmesi. */
class TreatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Recheck.start(context, AlertKind.entries.firstOrNull { it.name == intent.getStringExtra(KIND) })
}

/** Şeker düşükken "Şimdi ne yapmalı?" ekranında görünür. */
@Composable
internal fun RecheckCard() {
    val context = LocalContext.current
    var at by remember { mutableStateOf(Recheck.at(context)) }
    var allowed by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    fun refresh() {
        at = Recheck.at(context)
        allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose {}
    }
    fun start() {
        Recheck.start(context)
        refresh()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { start() }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("15 dakika sayacı"), style = Type.section)
            val until = at
            if (until == null) {
                Small(tr("Hızlı şekeri verince başlatın. 15 dakika sonra telefon yeniden ölçmenizi hatırlatır."))
                SecondButton(tr("Şeker verdim, sayacı başlat")) {
                    if (Build.VERSION.SDK_INT >= 33 && !allowed) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else start()
                }
            } else {
                Small(tr("Sayaç çalışıyor. Saat {0} olunca telefon haber verecek.", formatClock(until)))
                if (!allowed) Notice { NoticeText(tr("Bildirim izni kapalı; hatırlatma gelmez.")) }
                SecondButton(tr("Sayacı durdur")) { Recheck.stop(context); refresh() }
            }
        }
    }
}
