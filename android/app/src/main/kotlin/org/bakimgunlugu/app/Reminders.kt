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
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.File
import java.time.Instant
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.SavedReminders
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.tr

internal const val REMINDER_ID = 5
internal const val REMINDER_CHANNEL = "reminders"

/** Bakım işlerinin bildirimleri. Zamanları sunucu hesaplar; telefon saklar ve sıradaki için çalar saat kurar. */
object Reminders {
    // Testlerde değiştirilir.
    internal var openStore: (Context) -> CredentialStore<SavedReminders> =
        { CredentialStore(File(it.applicationContext.noBackupFilesDir, "reminders"), SavedReminders.serializer()) }

    private fun settings(context: Context) = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)

    fun isOn(context: Context) = settings(context).getBoolean("on", false)

    fun setOn(context: Context, on: Boolean) {
        settings(context).edit { putBoolean("on", on) }
        if (!on) clear(context)
    }

    /** Bildirimde ne olduğu yazmaz; yalnız bakım zamanı olduğu yazar. */
    fun isHidden(context: Context) = settings(context).getBoolean("hidden", false)
    fun setHidden(context: Context, hidden: Boolean) = settings(context).edit { putBoolean("hidden", hidden) }

    /** Bağlı günlüğün son durumu telefona alınır. Bağlantı yoksa ([address] null) eski günlüğün hatırlatmaları silinir. */
    fun update(context: Context, address: String?, view: CareView?, now: Instant = Instant.now()) {
        if (!isOn(context)) return
        val saved = openStore(context).load()
        if (saved != null && saved.address != address) clear(context)
        if (address == null || view == null) return
        // Çalar saat gecikmiş olabilir; zamanı gelmiş bildirim listeyle birlikte silinmesin.
        if (saved?.address == address) show(context, now)
        val manager = NotificationManagerCompat.from(context)
        // İş yapılıp yeni zamanı kurulduysa eski bildirimi kalkar.
        view.reminders.forEach { manager.cancel(it.id, REMINDER_ID) }
        if (view.ketone?.remeasureDue != true) manager.cancel("ketone", REMINDER_ID)
        runCatching { openStore(context).save(SavedReminders(address, view.reminders)) }
        show(context, now)
    }

    /** Zamanı gelenleri gösterir ve sıradaki için telefonu uyandırır. */
    fun show(context: Context, now: Instant = Instant.now()) {
        if (!isOn(context)) return
        val (due, rest) = openStore(context).load()?.due(now) ?: return
        if (due.isNotEmpty()) {
            createChannel(context)
            val hidden = isHidden(context)
            due.forEach {
                val title = if (hidden) tr("Bakım zamanı") else it.title
                val text = if (hidden) tr("Ayrıntı için uygulamayı açın.") else it.text
                post(context, REMINDER_ID, NotificationCompat.Builder(context, REMINDER_CHANNEL).setSmallIcon(R.drawable.ic_drop)
                    .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setCategory(NotificationCompat.CATEGORY_REMINDER).setAutoCancel(true).setContentIntent(openApp(context)).build(), tag = it.id)
            }
            runCatching { openStore(context).save(rest) }
        }
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = rest.next?.toEpochMilli() ?: return alarms.cancel(alarm(context))
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context))
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context))
    }

    private fun clear(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
        openStore(context).delete()
        val manager = NotificationManagerCompat.from(context)
        manager.activeNotifications.filter { it.id == REMINDER_ID }.forEach { manager.cancel(it.tag, it.id) }
    }

    private fun alarm(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    internal fun createChannel(context: Context) = NotificationManagerCompat.from(context).createNotificationChannel(
        NotificationChannelCompat.Builder(REMINDER_CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName(tr("Bakım hatırlatmaları"))
            .setDescription(tr("Set, sensör, keton, malzeme ve kontrol zamanı gelince gösterilir.")).build(),
    )
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Reminders.show(context)
}

/** Hatırlatmaları açar ve sıradakileri gösterir. */
@Composable
internal fun RemindersCard(address: String?, view: CareView) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(Reminders.isOn(context)) }
    var hidden by remember { mutableStateOf(Reminders.isHidden(context)) }
    var allowed by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    LifecycleResumeEffect(Unit) {
        allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    fun turn(next: Boolean) {
        Reminders.setOn(context, next)
        Reminders.update(context, address, view)
        on = next
        allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turn(true) }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Telefon hatırlatmaları"), style = Type.section)
            Small(tr("Set ve sensör değişimi, keton tekrarı, azalan malzeme, son kullanma ve kontrol zamanı gelince bildirim gelir."))
            view.reminders.take(3).forEach { Text("${formatDateTime(it.at)}: ${it.title}") }
            when {
                address == null -> Small(tr("Örnek veriler için bildirim kurulmaz. Önce Günlük sekmesinden kişisel günlüğe bağlanın."))
                on -> {
                    if (!allowed) Notice {
                        NoticeText(tr("Bildirim izni kapalı; hatırlatma gelmez."))
                        TextButton({ openNotificationSettings(context) }, contentPadding = PaddingValues()) { Text(tr("İzin ver"), color = Tint.noticeText) }
                    }
                    Small(tr("Açık. Başka cihazda yapılan değişiklik, bu telefonda uygulama açılınca hatırlatmalara yansır."))
                    Tick(tr("Bildirimde ayrıntıyı gizle, yalnız \"Bakım zamanı\" yaz"), hidden, true) { hidden = it; Reminders.setHidden(context, it) }
                    SecondButton(tr("Hatırlatmaları kapat")) { turn(false) }
                }
                else -> SecondButton(tr("Hatırlatmaları aç")) {
                    if (Build.VERSION.SDK_INT >= 33 && !allowed) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else turn(true)
                }
            }
        }
    }
}
