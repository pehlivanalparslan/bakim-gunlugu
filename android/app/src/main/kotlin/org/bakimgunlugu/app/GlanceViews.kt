package org.bakimgunlugu.app

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import java.time.Duration
import java.time.Instant
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

internal const val NOTIFICATION_ID = 1
internal const val SIGN_IN_ID = 2
private const val CHANNEL = "live"

private val Glance.reading: GlucoseReading?
    get() = when (this) {
        is Glance.Current -> reading
        is Glance.Stale -> reading
        else -> null
    }

internal fun openApp(context: Context) = PendingIntent.getActivity(
    context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE,
)

/** Durum çubuğunda ve her zaman açık ekranda simge yerine değerin kendisi görünür. */
private fun numberIcon(text: String): IconCompat {
    val size = 96
    val bitmap: Bitmap = createBitmap(size, size)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        textSize = 72f
    }
    paint.textSize = minOf(72f, 72f * size / paint.measureText(text))
    Canvas(bitmap).drawText(text, size / 2f, size / 2f - (paint.ascent() + paint.descent()) / 2, paint)
    return IconCompat.createWithBitmap(bitmap)
}

/** Süregelen, sessiz bildirim. Ölçümün yaşını sistem kendisi sayar; uygulama durdurulsa bile değer yeni görünmez. */
internal fun liveNotification(context: Context, glance: Glance, person: String?, loop: String? = null): Notification {
    NotificationManagerCompat.from(context).createNotificationChannel(
        // Sessiz önem düzeyi kilit ekranında gizlenebilir; bu yüzden olağan düzeyde ama sessizdir.
        NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(tr("Canlı şeker")).setDescription(tr("Son ölçümü gösterir. Sessizdir; uyarılar ayrı kanaldadır."))
            .setSound(null, null).setVibrationEnabled(false).setShowBadge(false).build(),
    )
    val builder = NotificationCompat.Builder(context, CHANNEL)
        .setContentTitle(glance.title).setContentText(if (glance is Glance.Current) listOfNotNull(loop, glance.detail).joinToString(" · ") else glance.detail).setSubText(person)
        .setContentIntent(openApp(context))
        .setOngoing(glance != Glance.NeedsApp).setOnlyAlertOnce(true)
        .setCategory(NotificationCompat.CATEGORY_STATUS)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        // Android 16 ve sonrası: kilit ekranının üstünde ve durum çubuğunda öne çıkar.
        .setRequestPromotedOngoing(glance != Glance.NeedsApp)
        .setShowWhen(false)
    if (glance is Glance.Current) {
        builder.setSmallIcon(numberIcon(glance.reading.compactText))
            .setShortCriticalText(glance.reading.compactText + glance.reading.trend?.arrow.orEmpty())
    } else {
        builder.setSmallIcon(R.drawable.ic_drop).setShortCriticalText("—")
    }
    glance.reading?.takeIf { it.time <= Instant.now() }?.let {
        builder.setWhen(it.time.toEpochMilli()).setShowWhen(true).setUsesChronometer(true)
    }
    return builder.build()
}

internal fun notify(context: Context, glance: Glance, person: String?, loop: String? = null) =
    post(context, if (glance == Glance.NeedsApp) SIGN_IN_ID else NOTIFICATION_ID, liveNotification(context, glance, person, loop))

/** İzin yoksa göndermez. */
internal fun post(context: Context, id: Int, notification: Notification, tag: String? = null) {
    val allowed = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    if (allowed) NotificationManagerCompat.from(context).notify(tag, id, notification)
}

/** Ana ekran bileşeni; destekleyen telefonlarda kilit ekranına da eklenir. */
class GlucoseWidget : AppWidgetProvider() {
    /** Sistem yarım saatte bir çağırır: hizmet durdurulmuşsa eski değer burada işaretlenir ve hizmet yeniden denenir. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = LiveUpdates.sync(context)
}

internal fun updateWidgets(context: Context, saved: SavedSource?, now: Instant = Instant.now()) {
    val manager = AppWidgetManager.getInstance(context) ?: return
    val ids = manager.getAppWidgetIds(ComponentName(context, GlucoseWidget::class.java))
    if (ids.isNotEmpty()) manager.updateAppWidget(ids, widgetViews(context, saved, LiveUpdates.isOn(context), now))
}

/** Seçili tasarımın zemini ve yazı renkleri; Android 12 ve sonrasında açık ve koyu temayı kendisi izler. */
private fun dress(context: Context, views: RemoteViews) {
    val (back, front, muted) = when (AppDesign.current) {
        Design.UFUK -> Triple(R.drawable.widget_ufuk, R.color.ufuk_on_sky, R.color.ufuk_on_sky_muted)
        Design.KADRAN -> Triple(R.drawable.widget_kadran, R.color.kadran_on_sky, R.color.kadran_on_sky_muted)
        Design.DAMLA -> Triple(R.drawable.widget_damla, R.color.damla_on_sky, R.color.damla_on_sky_muted)
    }
    views.setInt(R.id.root, "setBackgroundResource", back)
    for ((id, color) in listOf(R.id.value to front, R.id.trend to front, R.id.person to muted, R.id.detail to muted, R.id.age to muted)) {
        if (Build.VERSION.SDK_INT >= 31) views.setColor(id, "setTextColor", color) else views.setTextColor(id, context.getColor(color))
    }
}

internal fun widgetViews(context: Context, saved: SavedSource?, on: Boolean, now: Instant): RemoteViews {
    val glance = Glance.of(saved, now)
    val views = RemoteViews(context.packageName, R.layout.widget_glucose)
    dress(context, views)
    // Yenileme kapalıyken değer gösterilmez; donmuş bir sayı güncel sanılabilir.
    val off = !on && glance != Glance.NeedsApp
    val current = (glance as? Glance.Current)?.reading.takeIf { !off }
    val title = if (off) tr("Yenileme kapalı") else current?.shortText ?: glance.title
    // Dar bileşende satır kesilmesin diye bildirimden kısadır; eski ölçümün yaşını yandaki sayaç gösterir.
    val detail = when {
        off -> tr("Uygulamada açın")
        glance is Glance.Current -> tr("Ölçüm {0}", formatClock(glance.reading.time))
        glance is Glance.Stale -> tr("Son: {0}", glance.reading.valueText)
        glance == Glance.NoData -> tr("Yeni ölçüm bekleniyor")
        else -> glance.detail
    }
    views.setTextViewText(R.id.value, title)
    views.setTextViewTextSize(R.id.value, TypedValue.COMPLEX_UNIT_SP, when {
        current == null -> 20f
        // "DÜŞÜK" ve "YÜKSEK" sayıdan uzundur.
        title.length > 3 -> 26f
        else -> 38f
    })
    views.setTextViewText(R.id.trend, listOfNotNull(current?.trend?.arrow, current?.rangeText).joinToString(" "))
    views.setTextViewText(R.id.detail, detail)
    views.setTextViewText(R.id.person, saved?.person)
    views.setViewVisibility(R.id.person, if (saved?.person == null) View.GONE else View.VISIBLE)
    val time = glance.reading?.time?.takeIf { !off && it <= now }
    views.setViewVisibility(R.id.age, if (time == null) View.GONE else View.VISIBLE)
    // Yaşı bileşenin kendisi sayar; uygulama durdurulsa bile ilerler.
    if (time != null) views.setChronometer(R.id.age, SystemClock.elapsedRealtime() - Duration.between(time, now).toMillis(), tr("%s önce"), true)
    views.setContentDescription(R.id.root, if (off) "$title. $detail" else listOfNotNull(saved?.person, glance.spoken).joinToString(", "))
    views.setOnClickPendingIntent(R.id.root, openApp(context))
    return views
}
