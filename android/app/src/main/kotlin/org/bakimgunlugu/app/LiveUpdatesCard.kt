package org.bakimgunlugu.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.bakimgunlugu.core.tr

private data class Access(val on: Boolean, val alerts: Boolean, val notifications: Boolean, val battery: Boolean) {
    constructor(context: Context) : this(
        LiveUpdates.isOn(context), Alerts.isOn(context), NotificationManagerCompat.from(context).areNotificationsEnabled(),
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
    )
}

/** Bu izin olmadan uyuyan telefonda ölçüm gecikir; uygulamanın asıl işi 5 dakikada bir yenilenmektir. */
@SuppressLint("BatteryLife")
private fun askBattery(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()))
    } catch (e: ActivityNotFoundException) {
        runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

internal fun openNotificationSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
}

/** Değer veya uyarı istenmiş ama bildirim izni yok. */
internal fun notificationsBlocked(context: Context) = Access(context).run { (on || alerts) && !notifications }

/**
 * Kilit ekranı, bildirim, bileşen ve uyarılar için kendiliğinden yenilemeyi açar; eksik izni açıkça gösterir.
 * [brief] doğruysa uyarı sınırları gösterilmez.
 */
@Composable
internal fun LiveUpdatesCards(brief: Boolean = false) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(Access(context)) }
    // İzin ekranından dönünce durum yeniden okunur.
    LifecycleResumeEffect(Unit) {
        access = Access(context)
        onPauseOrDispose {}
    }
    fun turn(on: Boolean) {
        LiveUpdates.setOn(context, on)
        access = Access(context)
        if (on && !access.battery) askBattery(context)
    }
    fun turnAlerts(on: Boolean) {
        Alerts.setOn(context, on)
        // Uyarılar arka plan yenilemesinin aldığı ölçümle çalışır.
        if (on && !access.on) turn(true) else LiveUpdates.sync(context)
        access = Access(context)
    }
    var asked by remember { mutableStateOf<(Boolean) -> Unit>({}) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { asked(true) }
    fun askThen(action: (Boolean) -> Unit) {
        asked = action
        if (Build.VERSION.SDK_INT >= 33 && !access.notifications) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else action(true)
    }

    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Kilit ekranında göster"), style = Type.section)
            if (!access.on) {
                Small(tr("Son ölçüm kilit ekranında, bildirimde ve ana ekran bileşeninde görünür; uygulama kapalıyken de her ölçümde kendiliğinden yenilenir. Telefona bakan herkes değeri görebilir."))
                SecondButton(tr("Göstermeyi aç")) { askThen(::turn) }
            } else {
                Small(tr("Açık. Uygulama kapalıyken de her ölçümde yenilenir."))
                if (!access.notifications) Notice {
                    NoticeText(tr("Bildirim izni kapalı; değer kilit ekranında görünmez."))
                    TextButton({ openNotificationSettings(context) }, contentPadding = PaddingValues()) { Text(tr("İzin ver"), color = Tint.noticeText) }
                }
                if (!access.battery) Notice {
                    NoticeText(tr("Pil kısıtlaması açık; telefon uyurken ölçüm 9 dakika veya daha çok gecikebilir."))
                    TextButton({ askBattery(context) }, contentPadding = PaddingValues()) { Text(tr("Kısıtlamayı kaldır"), color = Tint.noticeText) }
                }
                if (access.alerts) Small(tr("Kapatırsanız düşük şeker uyarıları da kapanır."))
                SecondButton(tr("Göstermeyi kapat")) { turn(false) }
            }
        }
    }
    AlertsCard(access.alerts, access.notifications, { openNotificationSettings(context) }, brief) { on -> if (on) askThen(::turnAlerts) else turnAlerts(false) }
    if (access.alerts && !brief) AlertCheckCard()
    if (!brief) OtherScreensCard(access.on) { on, set ->
        // İkisi de arka plan yenilemesinin aldığı ölçümle çalışır.
        if (on && !access.on) askThen { turn(true); set(true) } else set(on)
    }
}

/** Saat ve araç: telefonun aldığı son ölçüm başka ekranlara gider. İkisi de kapalı başlar. */
@Composable
private fun OtherScreensCard(updates: Boolean, turn: (Boolean, (Boolean) -> Unit) -> Unit) {
    val context = LocalContext.current
    var watch by remember { mutableStateOf(WatchLink.isOn(context)) }
    var car by remember { mutableStateOf(CarDisplay.isOn(context)) }
    var ready by remember { mutableStateOf<Boolean?>(null) }
    LifecycleResumeEffect(watch) {
        if (watch) WatchLink.open(context).watchReady { ready = it }
        onPauseOrDispose {}
    }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Saatte göster"), style = Type.section)
            if (!watch) Small(tr("Wear OS saatinde kutucuk ve saat kadranı bileşeni. Yalnız son ölçüm ve varsa ad gönderilir; hesabınız ve şifreniz telefonda kalır."))
            else {
                Small(tr("Açık. Telefon her yeni ölçümü saate gönderir; 15 dakika yeni ölçüm gelmezse saat \"Güncel değil\" yazar."))
                if (!updates) Notice { NoticeText(tr("Kilit ekranında göster kapalı; saat yenilenmez.")) }
                if (ready == false) Notice { NoticeText(tr("Bağlı saatte Bakım Günlüğü kurulu değil veya saat uzakta.")) }
            }
            SecondButton(if (watch) tr("Saatte göstermeyi kapat") else tr("Saatte göstermeyi aç")) {
                turn(!watch) { on -> WatchLink.setOn(context, on); watch = on }
            }
        }
    }
    if (CarDisplay.available) Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Araçta göster (Android Auto)"), style = Type.section)
            if (!car) Small(tr("Telefon araca bağlıyken değer, yönü ve saati araç ekranında sessiz bir ileti olarak görünür. Araçtaki herkes görebilir."))
            else {
                Small(tr("Açık. Bildirim yalnız araca bağlanınca, şeker düşünce ve değer güncelliğini yitirince öne çıkar; bunun dışında sessizce yenilenir."))
                if (!updates) Notice { NoticeText(tr("Kilit ekranında göster kapalı; araçta değer görünmez.")) }
                Small(tr("Bir kez yapılacak: telefonda Android Auto ayarlarında \"Sürüm\" satırına 10 kez dokunun, sağ üstteki menüden Geliştirici ayarları'nı açıp \"Bilinmeyen kaynaklar\"ı işaretleyin. İleti bildirimleri de açık olmalı."))
            }
            SecondButton(if (car) tr("Araçta göstermeyi kapat") else tr("Araçta göstermeyi aç")) {
                turn(!car) { on -> CarDisplay.setOn(context, on); car = on }
            }
        }
    }
}
