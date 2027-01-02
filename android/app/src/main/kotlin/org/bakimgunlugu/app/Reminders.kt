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
import org.bakimgunlugu.core.sameAccount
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

    /**
     * Bağlı günlüğün son durumu telefona alınır. Bağlantı yoksa ([address] null) eski günlüğün hatırlatmaları silinir.
     * Aynı hesabın öteki günlüklerinin hatırlatmaları durur; iki çocuğa bakan kişide ikisi de gelir.
     */
    fun update(context: Context, address: String?, view: CareView?, now: Instant = Instant.now(), person: String? = null) {
        if (!isOn(context)) return
        if (address != null) bring(context, address, person)
        val saved = openStore(context).load()
        if (saved != null && saved.address != address) clear(context)
        if (address == null || view == null) return
        // Çalar saat gecikmiş olabilir; zamanı gelmiş bildirim listeyle birlikte silinmesin.
        if (saved?.address == address) show(context, now)
        val manager = NotificationManagerCompat.from(context)
        // İş yapılıp yeni zamanı kurulduysa eski bildirimi kalkar.
        view.reminders.forEach { manager.cancel(tag(address, it.id), REMINDER_ID) }
        if (view.ketone?.remeasureDue != true) manager.cancel(tag(address, "ketone"), REMINDER_ID)
        runCatching { openStore(context).save(SavedReminders(address, view.reminders, person.orEmpty(), openStore(context).load()?.others.orEmpty())) }
        show(context, now)
    }

    /** Aynı hesabın açılan günlüğünü öne alır, öncekini saklar. */
    private fun bring(context: Context, address: String, person: String?) {
        val saved = openStore(context).load() ?: return
        if (saved.address == address || !sameAccount(saved.address, address)) return
        val all = saved.others + saved.copy(others = emptyList())
        val opened = all.find { it.address == address } ?: SavedReminders(address, emptyList(), person.orEmpty())
        runCatching { openStore(context).save(opened.copy(others = all.filter { it.address != address })) }
    }

    /** Erişimi biten, silinen veya bakım bölümü artık paylaşılmayan günlüklerin hatırlatmaları kalmaz. */
    fun keepOnly(context: Context, addresses: Set<String>, now: Instant = Instant.now()) {
        val saved = openStore(context).load() ?: return
        val all = saved.others + saved.copy(others = emptyList())
        val kept = all.filter { it.address in addresses }
        if (kept.size == all.size) return
        val gone = all.filter { it.address !in addresses }.map { tag(it.address, "") }
        val manager = NotificationManagerCompat.from(context)
        manager.activeNotifications.filter { n -> n.id == REMINDER_ID && gone.any { n.tag.orEmpty().startsWith(it) } }.forEach { manager.cancel(it.tag, it.id) }
        if (kept.isEmpty()) openStore(context).delete() else runCatching { openStore(context).save(kept.last().copy(others = kept.dropLast(1))) }
        show(context, now)
    }

    /** İki günlüğün aynı adlı işi birbirinin bildirimini kaldırmasın. */
    private fun tag(address: String, id: String) = if ('\n' in address) "${address.substringAfterLast('\n')} $id" else id

    /** Zamanı gelenleri gösterir ve sıradaki için telefonu uyandırır. */
    fun show(context: Context, now: Instant = Instant.now()) {
        if (!isOn(context)) return
        val saved = openStore(context).load() ?: return
        val parts = (listOf(saved.copy(others = emptyList())) + saved.others).map { it to it.due(now) }
        val due = parts.flatMap { (diary, split) -> split.first.map { diary to it } }
        val rest = parts.first().second.second.copy(others = parts.drop(1).map { it.second.second })
        if (due.isNotEmpty()) {
            createChannel(context)
            val hidden = isHidden(context)
            due.forEach { (diary, it) ->
                val title = if (hidden) tr("Bakım zamanı") else if (diary.person.isEmpty()) it.title else "${diary.person}: ${it.title}"
                val text = if (hidden) tr("Ayrıntı için uygulamayı açın.") else it.text
                post(context, REMINDER_ID, NotificationCompat.Builder(context, REMINDER_CHANNEL).setSmallIcon(R.drawable.ic_drop)
                    .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setCategory(NotificationCompat.CATEGORY_REMINDER).setAutoCancel(true).setContentIntent(openApp(context)).build(), tag = tag(diary.address, it.id))
            }
            runCatching { openStore(context).save(rest) }
        }
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = (rest.others + rest).mapNotNull { it.next }.minOrNull()?.toEpochMilli() ?: return alarms.cancel(alarm(context))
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
            .setDescription(tr("Set, sensör, keton, malzeme, kontrol ve rapor zamanı gelince gösterilir.")).build(),
    )
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Reminders.show(context)
}

/** Hatırlatmaları açar ve sıradakileri gösterir. */
@Composable
internal fun RemindersCard(address: String?, view: CareView, person: String? = null) {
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
        Reminders.update(context, address, view, person = person)
        on = next
        allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turn(true) }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Telefon hatırlatmaları"), style = Type.section)
            Small(tr("Set ve sensör değişimi, keton tekrarı, azalan malzeme, son kullanma, kontrol zamanı ve rapor bitişi yaklaşınca bildirim gelir."))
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
