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
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import java.time.Instant
import java.time.LocalTime
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.Alert
import org.bakimgunlugu.core.AlertHistory
import org.bakimgunlugu.core.AlertKind
import org.bakimgunlugu.core.AlertProfile
import org.bakimgunlugu.core.AlertProfiles
import org.bakimgunlugu.core.AlertSettings
import org.bakimgunlugu.core.AttentionKind
import org.bakimgunlugu.core.ChosenProfile
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.ProfileHours
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.currentAlert
import org.bakimgunlugu.core.dataIsBack
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

internal const val GLUCOSE_ALERT_ID = 3
internal const val DATA_ALERT_ID = 4
/** Gerçek uyarının yerine geçmesin ve ölçüm gelince kalkmasın diye ayrı bildirimdir. */
internal const val TEST_ALERT_ID = 6
/** Yüksek uyarısı düşük uyarısının bildirimini örtmesin diye ayrıdır. */
internal const val HIGH_ALERT_ID = 9
/** Hızlı yükselme ve düşme. */
internal const val CHANGE_ALERT_ID = 10
private const val GLUCOSE_CHANNEL = "alert-glucose"
private const val DATA_CHANNEL = "alert-data"
private const val HIGH_CHANNEL = "alert-high"
private const val CHANGE_CHANNEL = "alert-change"
internal const val KIND = "kind"

private val AlertKind.notificationId get() = when (this) {
    AlertKind.NO_DATA -> DATA_ALERT_ID
    AlertKind.HIGH -> HIGH_ALERT_ID
    AlertKind.DROPPING, AlertKind.RISING -> CHANGE_ALERT_ID
    else -> GLUCOSE_ALERT_ID
}
private val AlertKind.channel get() = when (this) {
    AlertKind.NO_DATA -> DATA_CHANNEL
    AlertKind.HIGH -> HIGH_CHANNEL
    AlertKind.DROPPING, AlertKind.RISING -> CHANGE_CHANNEL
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

    /** Olağan profilin anahtarları eksizdir: profiller gelmeden önce kaydedilen ayarlar onun olur. */
    private fun key(profile: AlertProfile, name: String) = if (profile == AlertProfile.DAY) name else "$name-${profile.name}"

    fun profiles(context: Context) = saved(context).run {
        val usual = AlertSettings()
        AlertProfiles(
            own = AlertProfile.entries.filter { contains(key(it, "low")) }.associateWith {
                AlertSettings(
                    getInt(key(it, "low"), usual.low), getInt(key(it, "noData"), usual.noDataMinutes),
                    getInt(key(it, "high"), usual.high), getInt(key(it, "highMinutes"), usual.highMinutes), getInt(key(it, "fast"), usual.fast),
                )
            },
            hours = AlertProfile.timed.filter { contains(key(it, "from")) && contains(key(it, "to")) }.associateWith {
                ProfileHours(LocalTime.ofSecondOfDay(getInt(key(it, "from"), 0) * 60L), LocalTime.ofSecondOfDay(getInt(key(it, "to"), 0) * 60L))
            },
            chosen = AlertProfile.entries.firstOrNull { it.name == getString("chosen", null) }?.let { ChosenProfile(it, Instant.ofEpochMilli(getLong("chosenUntil", 0))) },
        )
    }

    /** Şu an geçerli olan profilin ayarları. */
    fun settings(context: Context, now: Instant = Instant.now()) = profiles(context).run { settings(active(now).profile) }

    fun save(context: Context, profiles: AlertProfiles) = saved(context).edit {
        profiles.own.forEach { (profile, own) ->
            putInt(key(profile, "low"), own.low).putInt(key(profile, "noData"), own.noDataMinutes)
            putInt(key(profile, "high"), own.high).putInt(key(profile, "highMinutes"), own.highMinutes).putInt(key(profile, "fast"), own.fast)
        }
        AlertProfile.timed.forEach {
            val hours = profiles.hours[it]
            if (hours == null) remove(key(it, "from")).remove(key(it, "to"))
            else putInt(key(it, "from"), hours.from.toSecondOfDay() / 60).putInt(key(it, "to"), hours.to.toSecondOfDay() / 60)
        }
        val chosen = profiles.chosen
        if (chosen == null) remove("chosen").remove("chosenUntil")
        else putString("chosen", chosen.profile.name).putLong("chosenUntil", chosen.until.toEpochMilli())
    }

    private fun history(context: Context) = saved(context).run {
        AlertHistory(AlertKind.entries.filter { contains(it.name) }.associateWith { Instant.ofEpochMilli(getLong(it.name, 0)) })
    }

    private fun save(context: Context, history: AlertHistory) =
        saved(context).edit { history.quietUntil.forEach { (kind, until) -> putLong(kind.name, until.toEpochMilli()) } }

    /** Uyarılar kapandı veya kaynak değişti: eski uyarı ve susturma yeni kaynağa taşınmaz. */
    fun clear(context: Context) {
        NotificationManagerCompat.from(context).run { cancel(GLUCOSE_ALERT_ID); cancel(HIGH_ALERT_ID); cancel(CHANGE_ALERT_ID); cancel(DATA_ALERT_ID) }
        saved(context).edit { AlertKind.entries.forEach { remove(it.name) } }
    }

    fun check(context: Context, source: SavedSource, recent: List<GlucoseReading>, now: Instant = Instant.now()) {
        if (!isOn(context)) return
        val account = source.login.run { "$vendor/$account/$person" }
        if (saved(context).getString("account", account) != account) clear(context)
        saved(context).edit { putString("account", account) }
        // Yeniden başlayan hizmet geçmişi henüz okumadıysa son bilinen ölçüm yeter; yön hesaplanmaz.
        val readings = recent.takeIf { source.last == null || sameTime(it.lastOrNull(), source.last) } ?: listOfNotNull(source.last)
        val alert = currentAlert(readings, source.rejected != null, now, settings(context, now))
        // Geçen durumun bildirimi ekranda kalmaz. Eski ölçümün yeniden gelmesi veri kesintisini bitirmez.
        val back = dataIsBack(readings, source.rejected != null, now)
        NotificationManagerCompat.from(context).run {
            listOf(GLUCOSE_ALERT_ID, HIGH_ALERT_ID, CHANGE_ALERT_ID).filter { it != alert?.kind?.notificationId }.forEach { cancel(it) }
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
            channel(CHANGE_CHANNEL, tr("Hızlı değişim uyarısı"), tr("Şeker hızla yükselirken veya düşerken çalar."), AudioAttributes.USAGE_NOTIFICATION, Settings.System.DEFAULT_NOTIFICATION_URI),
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
            .apply { if (canSnooze && alert.kind in listOf(AlertKind.LOW, AlertKind.VERY_LOW, AlertKind.FALLING) && Attentions.canAnswer(context)) addAction(0, AttentionKind.HANDLING.label, Attentions.tellIntent(context, AttentionKind.HANDLING)) }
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
internal fun AlertsCard(on: Boolean, notifications: Boolean, openSettings: () -> Unit, brief: Boolean = false, onTurn: (Boolean) -> Unit) {
    val context = LocalContext.current
    var profiles by remember { mutableStateOf(Alerts.profiles(context)) }
    var edited by remember { mutableStateOf(AlertProfile.DAY) }
    var length by remember { mutableIntStateOf(2) }
    // Süresi dolan veya saati gelen profil ekran açıkken de görünsün.
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            now = Instant.now()
        }
    }
    fun change(next: AlertProfiles) {
        profiles = next
        now = Instant.now()
        Alerts.save(context, next)
        // Yeni sınır, sonraki ölçümü beklemeden uygulanır.
        LiveUpdates.sync(context)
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
            if (brief) {
                if (notifications) Text(tr("Uyarı açık. Sınırları Canlı sekmesinden değiştirebilirsiniz."))
                return@Column
            }
            val active = profiles.active(now)
            val inUse = profiles.settings(active.profile)
            Text(active.until?.let { tr("Geçerli profil: {0}, saat {1} olunca biter", active.profile.title, formatClock(it)) } ?: tr("Geçerli profil: {0}", active.profile.title), style = Type.bodyStrong)
            Small(if (inUse.high == 0) tr("Düşük sınırı {0} mg/dL, yüksek uyarısı kapalı", inUse.low) else tr("Düşük sınırı {0}, yüksek sınırı {1} mg/dL", inUse.low, inUse.high))
            Text(tr("Şimdi başka profile geç"), style = Type.label)
            Choice(AlertProfile.entries, active.profile, { it.title }, perRow = 2) { change(profiles.choose(it, length, Instant.now())) }
            Text(tr("Ne kadar sürsün?"), style = Type.label)
            Choice(AlertProfiles.lengths, length, { tr("{0} saat", it) }) {
                length = it
                if (active.until != null) change(profiles.choose(active.profile, it, Instant.now()))
            }
            if (active.until != null) SecondButton(tr("Süreyi beklemeden bitir")) { change(profiles.copy(chosen = null)) }

            Text(tr("Hangi profili ayarlıyorsunuz?"), style = Type.label)
            Choice(AlertProfile.entries, edited, { tr("{0} ayarları", it.title) }, perRow = 2) { edited = it }
            if (edited in AlertProfile.timed) ProfileTimes(edited, profiles.hours[edited]) {
                change(profiles.copy(hours = if (it == null) profiles.hours - edited else profiles.hours + (edited to it)))
            }
            val settings = profiles.settings(edited)
            fun set(next: AlertSettings) = change(profiles.copy(own = profiles.own + (edited to next)))
            if (edited != AlertProfile.DAY && edited !in profiles.own) Small(tr("Bu profili henüz değiştirmediniz; Olağan profilin sınırlarını kullanıyor."))
            Text(tr("Düşük sınırı (mg/dL)"), style = Type.label)
            Choice(AlertSettings.lows, settings.low, { "$it" }) { set(settings.copy(low = it)) }
            Text(tr("Yüksek sınırı (mg/dL)"), style = Type.label)
            Choice(AlertSettings.highs, settings.high, { if (it == 0) tr("Kapalı") else "$it" }) { set(settings.copy(high = it)) }
            if (settings.high > 0) {
                Text(tr("Ne kadar yüksek kalırsa uyarsın?"), style = Type.label)
                Choice(AlertSettings.highWaits, settings.highMinutes, { if (it == 0) tr("Hemen") else tr("{0} dk", it) }) { set(settings.copy(highMinutes = it)) }
                Small(tr("Yüksek uyarısı bildirim sesiyle çalar, sessizdeki telefonda duyulmaz. En çok iki saatte bir yinelenir; şeker hızla iniyorsa çalmaz."))
            }
            Text(tr("Hızlı değişim (dakikada mg/dL)"), style = Type.label)
            Choice(AlertSettings.fasts, settings.fast, { if (it == 0) tr("Kapalı") else "$it" }) { set(settings.copy(fast = it)) }
            if (settings.fast > 0) Small(tr("Bu hızla düşerken, 140 üstündeyken de bu hızla yükselirken bildirim sesiyle çalar. En çok saatte bir yinelenir."))
            Text(tr("Veri kaç dakika gelmezse uyarsın?"), style = Type.label)
            Choice(AlertSettings.waits, settings.noDataMinutes, { tr("{0} dk", it) }) { set(settings.copy(noDataMinutes = it)) }
            Small(tr("54 altı her 5 dakikada, düşük her 15 dakikada yeniden çalar; hiçbir profilde kapatılamaz. Bildirimdeki düğmeyle bir süre susturabilirsiniz."))
            SecondButton(tr("Uyarıları kapat")) { onTurn(false) }
        }
    }
}

/** Profilin kendiliğinden başladığı saatler. */
@Composable
private fun ProfileTimes(profile: AlertProfile, hours: ProfileHours?, onChange: (ProfileHours?) -> Unit) {
    val context = LocalContext.current
    val school = profile == AlertProfile.SCHOOL
    if (hours == null) {
        Small(if (school) tr("Hafta içi okul saatlerinde kendiliğinden başlatabilirsiniz.") else tr("Her gece uyku saatinde kendiliğinden başlatabilirsiniz."))
        SecondButton(if (school) tr("Okul saatlerini ekle") else tr("Uyku saatlerini ekle")) {
            onChange(if (school) ProfileHours(LocalTime.of(8, 30), LocalTime.of(15, 30)) else ProfileHours(LocalTime.of(23, 0), LocalTime.of(7, 0)))
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PickField(tr("Başlangıç"), "${hours.from}", true, Modifier.weight(1f)) { pickTime(context, "${hours.from}") { onChange(hours.copy(from = LocalTime.parse(it))) } }
        PickField(tr("Bitiş"), "${hours.to}", true, Modifier.weight(1f)) { pickTime(context, "${hours.to}") { onChange(hours.copy(to = LocalTime.parse(it))) } }
    }
    Small(when {
        hours.from == hours.to -> tr("Başlangıç ve bitiş aynı; bu profil kendiliğinden başlamaz.")
        school -> tr("Hafta içi her gün bu saatlerde kendiliğinden geçerli olur. Tatil günlerinde saatleri silin.")
        else -> tr("Her gün bu saatlerde kendiliğinden geçerli olur.")
    })
    SecondButton(tr("Saatleri sil")) { onChange(null) }
}
