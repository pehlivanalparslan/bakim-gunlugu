package org.bakimgunlugu.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.edit
import androidx.lifecycle.LiveData
import java.time.Duration
import java.time.Instant
import org.bakimgunlugu.core.CarMessage
import org.bakimgunlugu.core.Glance
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.tr

internal const val CAR_ID = 11
private const val CAR_CHANNEL = "car"
private const val REPLY = "reply"

/**
 * Android Auto'da son ölçüm. Google, araç ekranında sağlık uygulamasına yer vermiyor; mağaza dışından kurulan uygulamanın
 * gösterebildiği tek şey ileti biçimindeki bildirimdir ve kişi Android Auto'da "Bilinmeyen kaynaklar"ı açmalıdır.
 * Google Play bu kullanımı kabul etmediği için mağaza derlemesinde (-Pmagaza) bölümün tamamı kapalıdır.
 */
object CarDisplay {
    val available = BuildConfig.CAR

    // Testlerde değiştirilir.
    internal var connection: (Context) -> LiveData<Int> = { CarConnection(it).type }

    private fun settings(context: Context) = context.getSharedPreferences("car", Context.MODE_PRIVATE)

    fun isOn(context: Context) = available && settings(context).getBoolean("on", false)

    fun setOn(context: Context, on: Boolean) {
        settings(context).edit { putBoolean("on", on) }
        if (!on) clear(context)
        LiveUpdates.sync(context)
    }

    /** Araçtan ayrılınca veya kapatınca bildirim kalkar; sonraki bağlantıda yeniden öne çıkar. */
    fun clear(context: Context) {
        NotificationManagerCompat.from(context).cancel(CAR_ID)
        settings(context).edit { remove("zone") }
    }

    fun show(context: Context, saved: SavedSource?, connected: Boolean, now: Instant = Instant.now()) {
        if (!isOn(context)) return
        if (!connected || !LiveUpdates.isOn(context)) return clear(context)
        val glance = Glance.of(saved, now)
        val message = CarMessage.of(glance, Alerts.settings(context, now).low)
        val previous = settings(context).getString("zone", null)?.let { name -> CarMessage.Zone.entries.firstOrNull { it.name == name } }
        post(context, CAR_ID, notification(context, glance, message, message.popsAfter(previous), now))
        settings(context).edit { putString("zone", message.zone.name) }
    }

    private fun notification(context: Context, glance: Glance, message: CarMessage, pops: Boolean, now: Instant) = run {
        NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CAR_CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(tr("Araç ekranı")).setDescription(tr("Araca bağlıyken son ölçümü gösterir. Sessizdir; uyarılar ayrı kanaldadır."))
                .setSound(null, null).setVibrationEnabled(false).setShowBadge(false).build(),
        )
        // Araç ekranı göndereni büyük yazar; ileti metnini kişi dokununca sesli okur.
        val sender = Person.Builder().setName(message.title).setKey("sugar").setImportant(true).build()
        val reading = (glance as? Glance.Current)?.reading
        NotificationCompat.Builder(context, CAR_CHANNEL)
            .setSmallIcon(R.drawable.ic_drop)
            .setStyle(
                NotificationCompat.MessagingStyle(Person.Builder().setName(tr("Ben")).build())
                    .addMessage(message.spoken, (reading?.time ?: now).toEpochMilli(), sender),
            )
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openApp(context))
            .setOnlyAlertOnce(!pops).setSilent(!pops)
            // Saate ve başka cihazlara yinelenmesin.
            .setLocalOnly(true)
            // Uygulama durdurulsa bile değer 15 dakikadan uzun süre ekranda kalmaz.
            .apply { reading?.let { setTimeoutAfter(maxOf(1_000, Duration.between(now, it.staleAt).toMillis())) } }
            // Android Auto bu iki eylem olmadan bildirimi göstermez; ikisi de bir yere ileti göndermez.
            .addInvisibleAction(action(context, tr("Okundu"), NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ, null))
            .addInvisibleAction(action(context, tr("Yanıtla (gönderilmez)"), NotificationCompat.Action.SEMANTIC_ACTION_REPLY, RemoteInput.Builder(REPLY).setLabel(tr("Yanıt gönderilmez")).build()))
            .build()
    }

    private fun action(context: Context, title: String, meaning: Int, input: RemoteInput?): NotificationCompat.Action {
        // Yanıt metnini sistem ekler; bu yüzden o niyet değiştirilebilir olmalıdır.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (input == null) PendingIntent.FLAG_IMMUTABLE else PendingIntent.FLAG_MUTABLE
        val intent = PendingIntent.getBroadcast(context, meaning, Intent(context, CarReceiver::class.java), flags)
        return NotificationCompat.Action.Builder(R.drawable.ic_drop, title, intent)
            .setSemanticAction(meaning).setShowsUserInterface(false).apply { input?.let(::addRemoteInput) }.build()
    }
}

/** "Okundu" ve yanıt: yalnız bildirim kalkar; sonraki ölçümde sessizce geri gelir. */
class CarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = NotificationManagerCompat.from(context).cancel(CAR_ID)
}
