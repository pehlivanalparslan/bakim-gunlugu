package org.bakimgunlugu.app

import android.content.Context
import androidx.core.content.edit
import androidx.core.net.toUri
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.WatchState

/** Wear OS saatine son ölçümü verir. Kaynağın girişi telefonda kalır; saat uygulaması bu yüzden hesap sormaz. */
object WatchLink {
    /** Saat uygulamasındaki PhoneListener aynı adları kullanır. */
    private const val PATH = "/sugar"
    private const val KEY = "state"
    private const val APP = "bakim_gunlugu_saat"

    interface Link {
        fun put(state: String)
        fun clear()
        /** Saat uygulaması kurulu en az bir saat bağlı mı; öğrenilemezse null. */
        fun watchReady(answer: (Boolean?) -> Unit)
    }

    // Testlerde değiştirilir.
    internal var open: (Context) -> Link = ::GoogleLink

    private fun settings(context: Context) = context.getSharedPreferences("watch", Context.MODE_PRIVATE)

    fun isOn(context: Context) = settings(context).getBoolean("on", false)

    fun setOn(context: Context, on: Boolean) {
        settings(context).edit { putBoolean("on", on) }
        // Kapatınca saatteki değer de silinir.
        if (!on) open(context).clear()
        LiveUpdates.sync(context)
    }

    /** Yenileme durduysa saatteki son değer de kalkar; donmuş değer 15 dakika daha güncel görünmez. */
    fun send(context: Context, saved: SavedSource?) {
        if (!isOn(context)) return
        if (LiveUpdates.isOn(context)) open(context).put(WatchState.of(saved).encode()) else open(context).clear()
    }

    /** Google Play Hizmetleri olmayan telefonda çağrılar sessizce başarısız olur; değer telefonda görünmeyi sürdürür. */
    private class GoogleLink(private val context: Context) : Link {
        override fun put(state: String) {
            runCatching {
                Wearable.getDataClient(context).putDataItem(PutDataMapRequest.create(PATH).apply { dataMap.putString(KEY, state) }.asPutDataRequest().setUrgent())
            }
        }

        override fun clear() {
            runCatching { Wearable.getDataClient(context).deleteDataItems("wear:$PATH".toUri()) }
        }

        override fun watchReady(answer: (Boolean?) -> Unit) {
            runCatching {
                Wearable.getCapabilityClient(context).getCapability(APP, CapabilityClient.FILTER_REACHABLE)
                    .addOnSuccessListener { answer(it.nodes.isNotEmpty()) }.addOnFailureListener { answer(null) }
            }.onFailure { answer(null) }
        }
    }
}
