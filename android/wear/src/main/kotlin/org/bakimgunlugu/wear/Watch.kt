package org.bakimgunlugu.wear

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.SharedDesigns
import org.bakimgunlugu.core.WatchState

/** Telefondaki WatchLink aynı adları kullanır. */
private const val PATH = "/sugar"
private const val KEY = "state"

/** Saatin elindeki son ölçüm. Telefonda kapatılınca silinir. */
object Watch {
    /** null: telefonda "Saatte göster" kapalı veya telefon henüz bir şey göndermedi. */
    var state by mutableStateOf<WatchState?>(null)
        private set

    private fun saved(context: Context) = context.getSharedPreferences("sugar", Context.MODE_PRIVATE)

    fun restore(context: Context) = use(saved(context).getString(KEY, null)?.let(WatchState::decode))

    /** Yazılar telefondaki dildedir. */
    private fun use(next: WatchState?) {
        next?.let { Language.use(it.language) }
        state = next
    }

    fun receive(context: Context, text: String?) {
        saved(context).edit { if (text == null) remove(KEY) else putString(KEY, text) }
        use(text?.let(WatchState::decode))
        ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, SugarComplication::class.java)).requestUpdateAll()
        TileService.getUpdater(context).requestUpdate(SugarTile::class.java)
    }

    /** Uygulama açılınca, kaçırılmış bir gönderi varsa telefondan gelen son kayıt okunur. */
    fun fetch(context: Context) {
        runCatching {
            Wearable.getDataClient(context).getDataItems("wear:$PATH".toUri()).addOnSuccessListener { items ->
                val text = items.firstOrNull()?.let { DataMapItem.fromDataItem(it).dataMap.getString(KEY) }
                items.release()
                if (text != saved(context).getString(KEY, null)) receive(context, text)
            }
        }
    }
}

class WatchApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Watch.restore(this)
    }
}

class PhoneListener : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.lastOrNull { it.dataItem.uri.path == PATH }?.let {
            Watch.receive(this, if (it.type == DataEvent.TYPE_DELETED) null else DataMapItem.fromDataItem(it.dataItem).dataMap.getString(KEY))
        }
    }
}

/** Saat hep siyah zeminlidir; koyu renkler kullanılır. 70 ve 180 genel sınırdır, kişinin hedefi saate gönderilmez. */
internal fun valueColor(reading: GlucoseReading): Int = color(
    when {
        reading.mgdl < 70 -> "curveUrgent"
        reading.mgdl > 180 -> "curveHigh"
        else -> "onSky"
    },
)

internal fun color(role: String) = SharedDesigns.color(SharedDesigns.names.first(), role, dark = true)
