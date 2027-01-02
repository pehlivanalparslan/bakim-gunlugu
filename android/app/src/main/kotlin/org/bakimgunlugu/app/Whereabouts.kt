package org.bakimgunlugu.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.bakimgunlugu.core.Position

/** Google Play Hizmetleri olmayan telefonda da çalışır. Konum hiçbir yere yazılmaz. */
internal object Whereabouts {
    val permissions = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)

    fun allowed(context: Context) = permissions.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** İzin istemeden, telefonun bağlı olduğu şebekenin ülkesi; uçak kipinde null. */
    fun networkCountry(context: Context): String? =
        context.getSystemService(TelephonyManager::class.java)?.networkCountryIso?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 }

    /** Önce hızlı kaynaklar, sonra uydu denenir. Konum kapalıysa veya bulunamazsa null. */
    suspend fun find(context: Context): Position? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val fused = if (Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER) else emptyList()
        val on = (fused + LocationManager.NETWORK_PROVIDER + LocationManager.GPS_PROVIDER).filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        return on.firstNotNullOfOrNull { provider ->
            withTimeoutOrNull(if (provider == LocationManager.GPS_PROVIDER) 20_000 else 8_000) { current(context, manager, provider) }
        }?.let { Position.rounded(it.latitude, it.longitude) }
    }

    // İzin çağırandan önce sorulur; yalnız yaklaşık izin varsa bazı kaynaklar reddeder ve sıradaki denenir.
    @SuppressLint("MissingPermission")
    private suspend fun current(context: Context, manager: LocationManager, provider: String): Location? = suspendCancellableCoroutine { waiting ->
        val cancel = CancellationSignal()
        waiting.invokeOnCancellation { cancel.cancel() }
        try {
            LocationManagerCompat.getCurrentLocation(manager, provider, cancel, ContextCompat.getMainExecutor(context)) { if (waiting.isActive) waiting.resume(it) }
        } catch (_: SecurityException) {
            waiting.resume(null)
        }
    }
}
