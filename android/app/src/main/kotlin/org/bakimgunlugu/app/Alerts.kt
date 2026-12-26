package org.bakimgunlugu.app

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import java.time.Instant
import org.bakimgunlugu.core.Alert
import org.bakimgunlugu.core.AlertHistory
import org.bakimgunlugu.core.AlertKind
import org.bakimgunlugu.core.AlertSettings
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.currentAlert
import org.bakimgunlugu.core.dataIsBack
import org.bakimgunlugu.core.tr

internal const val GLUCOSE_ALERT_ID = 3
internal const val DATA_ALERT_ID = 4
/** Gerçek uyarının yerine geçmesin ve ölçüm gelince kalkmasın diye ayrı bildirimdir. */
internal const val TEST_ALERT_ID = 6
/** Yüksek uyarısı düşük uyarısının bildirimini örtmesin diye ayrıdır. */
internal const val HIGH_ALERT_ID = 9
private const val GLUCOSE_CHANNEL = "alert-glucose"
private const val DATA_CHANNEL = "alert-data"
private const val HIGH_CHANNEL = "alert-high"
internal const val KIND = "kind"

private val AlertKind.notificationId get() = when (this) {
    AlertKind.NO_DATA -> DATA_ALERT_ID
    AlertKind.HIGH -> HIGH_ALERT_ID
    else -> GLUCOSE_ALERT_ID
}
private val AlertKind.channel get() = when (this) {
    AlertKind.NO_DATA -> DATA_CHANNEL
    AlertKind.HIGH -> HIGH_CHANNEL
    else -> GLUCOSE_CHANNEL
}

/** Düşük, düşüyor, yüksek ve veri yok uyarıları. Ölçümü LiveService alır; ne zaman çalacağı core/Alert.kt dosyasındadır. */
object Alerts {
    private fun saved(context: Context) = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)

    fun isOn(context: Context) = saved(context).getBoolean("on", false)

    fun setOn(context: Context, on: Boolean) {
        saved(context).edit { putBoolean("on", on) }
        if (on) createChannels(context) else clear(context)
    }

    fun settings(context: Context) = saved(context).run {
        val usual = AlertSettings()
        AlertSettings(getInt("low", usual.low), getInt("noData", usual.noDataMinutes), getInt("high", usual.high), getInt("highMinutes", usual.highMinutes))
    }

    fun save(context: Context, settings: AlertSettings) =
        saved(context).edit { putInt("low", settings.low).putInt("noData", settings.noDataMinutes).putInt("high", settings.high).putInt("highMinutes", settings.highMinutes) }

    private fun history(context: Context) = saved(context).run {
        AlertHistory(AlertKind.entries.filter { contains(it.name) }.associateWith { Instant.ofEpochMilli(getLong(it.name, 0)) })
    }

    private fun save(context: Context, history: AlertHistory) =
        saved(context).edit { history.quietUntil.forEach { (kind, until) -> putLong(kind.name, until.toEpochMilli()) } }

    /** Uyarılar kapandı veya kaynak değişti: eski uyarı ve susturma yeni kaynağa taşınmaz. */
    fun clear(context: Context) {
        NotificationManagerCompat.from(context).run { cancel(GLUCOSE_ALERT_ID); cancel(HIGH_ALERT_ID); cancel(DATA_ALERT_ID) }
        saved(context).edit { AlertKind.entries.forEach { remove(it.name) } }
    }

    fun check(context: Context, source: SavedSource, recent: List<GlucoseReading>, now: Instant = Instant.now()) {
        if (!isOn(context)) return
        val account = source.login.run { "$vendor/$account/$person" }
        if (saved(context).getString("account", account) != account) clear(context)
        saved(context).edit { putString("account", account) }
        // Yeniden başlayan hizmet geçmişi henüz okumadıysa son bilinen ölçüm yeter; yön hesaplanmaz.
        val readings = recent.takeIf { source.last == null || sameTime(it.lastOrNull(), source.last) } ?: listOfNotNull(source.last)
        val alert = currentAlert(readings, source.rejected != null, now, settings(context))
        // Geçen durumun bildirimi ekranda kalmaz. Eski ölçümün yeniden gelmesi veri kesintisini bitirmez.
        val back = dataIsBack(readings, source.rejected != null, now)
        NotificationManagerCompat.from(context).run {
            listOf(GLUCOSE_ALERT_ID, HIGH_ALERT_ID).filter { it != alert?.kind?.notificationId }.forEach { cancel(it) }
            if (back) cancel(DATA_ALERT_ID)
        }
        if (back) saved(context).edit { remove(AlertKind.NO_DATA.name) }
        if (alert == null || !history(context).allows(alert.kind, now)) return
        save(context, history(context).raised(alert.kind, now))
        post(context, alert.kind.notificationId, notification(context, alert, source.person))
    }

    fun snooze(context: Context, kind: AlertKind, now: Instant = Instant.now()) {
        save(context, history(context).snoozed(kind, now))
        NotificationManagerCompat.from(context).cancel(kind.notificationId)
    }

    /** Şeker verildi: 15 dakika sayacı haber verene kadar aynı uyarı çalmaz. Daha önemlisi yine çalar. */
    internal fun treated(context: Context, kind: AlertKind, now: Instant) {
        save(context, history(context).treated(kind, now))
        NotificationManagerCompat.from(context).cancel(kind.notificationId)
    }

    /** Sesin ve izinlerin gerçekten çalıştığını kişinin kendisi duyabilsin. */
    fun test(context: Context) = post(context, TEST_ALERT_ID, notification(context, Alert(AlertKind.LOW, tr("Deneme uyarısı"), tr("Gerçek ölçüm değil. Nasıl fark ettiğinizi uygulamaya yazın.")), null, canSnooze = false))

    /** Düşük şeker uyarısının kanalı; kişi telefon ayarlarından değiştirmiş olabilir. */
    internal fun channel(context: Context): NotificationChannelCompat? {
        createChannels(context)
        return NotificationManagerCompat.from(context).getNotificationChannelCompat(GLUCOSE_CHANNEL)
    }

    internal fun glucoseChannel(context: Context): String {
        createChannels(context)
        return GLUCOSE_CHANNEL
    }

    private fun createChannels(context: Context) {
        fun channel(id: String, name: String, description: String, usage: Int, sound: Uri) =
            NotificationChannelCompat.Builder(id, NotificationManagerCompat.IMPORTANCE_HIGH).setName(name).setDescription(description)
                .setSound(sound, AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setVibrationEnabled(true).setVibrationPattern(longArrayOf(0, 500, 300, 500, 300, 500)).build()
        NotificationManagerCompat.from(context).createNotificationChannelsCompat(listOf(
            // Alarm sesi, telefon sessizdeyken de alarm düzeyinde çalar.
            channel(GLUCOSE_CHANNEL, tr("Düşük şeker uyarısı"), tr("Şeker düşükken veya düşerken çalar."), AudioAttributes.USAGE_ALARM, Settings.System.DEFAULT_ALARM_ALERT_URI),
            channel(HIGH_CHANNEL, tr("Yüksek şeker uyarısı"), tr("Şeker seçtiğiniz süre boyunca yüksek kalınca çalar."), AudioAttributes.USAGE_NOTIFICATION, Settings.System.DEFAULT_NOTIFICATION_URI),
            channel(DATA_CHANNEL, tr("Veri yok uyarısı"), tr("Yeni ölçüm gelmediğinde çalar."), AudioAttributes.USAGE_NOTIFICATION, Settings.System.DEFAULT_NOTIFICATION_URI),
        ))
    }

    private fun notification(context: Context, alert: Alert, person: String?, canSnooze: Boolean = true): Notification {
        createChannels(context)
        val snooze = PendingIntent.getBroadcast(
            context, alert.kind.ordinal, Intent(context, SnoozeReceiver::class.java).putExtra(KIND, alert.kind.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val minutes = alert.kind.snooze.toMinutes()
        return NotificationCompat.Builder(context, alert.kind.channel)
            .setSmallIcon(R.drawable.ic_drop).setContentTitle(alert.title).setContentText(alert.detail).setSubText(person)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.detail))
            .setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(context))
            .apply { if (canSnooze && alert.kind in listOf(AlertKind.LOW, AlertKind.VERY_LOW)) addAction(0, Recheck.TREATED, Recheck.treatedIntent(context, alert.kind)) }
            .apply { if (canSnooze) addAction(0, if (minutes < 60) tr("{0} dakika sustur", minutes) else tr("{0} saat sustur", minutes / 60), snooze) }
            .build()
    }
}

class SnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AlertKind.entries.firstOrNull { it.name == intent.getStringExtra(KIND) }?.let { Alerts.snooze(context, it) }
    }
}

/** Uyarıları açar ve ayarlar. */
@Composable
internal fun AlertsCard(on: Boolean, notifications: Boolean, openSettings: () -> Unit, onTurn: (Boolean) -> Unit) {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(Alerts.settings(context)) }
    fun change(next: AlertSettings) {
        settings = next
        Alerts.save(context, next)
    }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Şeker uyarıları"), style = Type.section)
            Small(tr("Şeker düşükken, 20 dakika içinde düşecek gibi görünürken ve veri kesilince telefon çalar. Sensörün kendi alarmını kapatmayın: telefon kapanırsa, internet yoksa veya uygulama durdurulursa bu uyarı gelmez."))
            if (!on) {
                SecondButton(tr("Uyarıları aç")) { onTurn(true) }
                return@Column
            }
            if (!notifications) Notice {
                NoticeText(tr("Bildirim izni kapalı; uyarı gelmez."))
                TextButton(openSettings, contentPadding = PaddingValues()) { Text(tr("İzin ver"), color = Tint.noticeText) }
            }
            Text(tr("Düşük sınırı (mg/dL)"), style = Type.label)
            Choice(AlertSettings.lows, settings.low, { "$it" }) { change(settings.copy(low = it)) }
            Text(tr("Yüksek sınırı (mg/dL)"), style = Type.label)
            Choice(AlertSettings.highs, settings.high, { if (it == 0) tr("Kapalı") else "$it" }) { change(settings.copy(high = it)) }
            if (settings.high > 0) {
                Text(tr("Ne kadar yüksek kalırsa uyarsın?"), style = Type.label)
                Choice(AlertSettings.highWaits, settings.highMinutes, { tr("{0} dk", it) }) { change(settings.copy(highMinutes = it)) }
                Small(tr("Yüksek uyarısı bildirim sesiyle çalar, sessizdeki telefonda duyulmaz. En çok iki saatte bir yinelenir; şeker hızla iniyorsa çalmaz."))
            }
            Text(tr("Veri kaç dakika gelmezse uyarsın?"), style = Type.label)
            Choice(AlertSettings.waits, settings.noDataMinutes, { tr("{0} dk", it) }) { change(settings.copy(noDataMinutes = it)) }
            Small(tr("54 altı her 5 dakikada, düşük her 15 dakikada yeniden çalar. Bildirimdeki düğmeyle bir süre susturabilirsiniz."))
            SecondButton(tr("Uyarıları kapat")) { onTurn(false) }
        }
    }
}
