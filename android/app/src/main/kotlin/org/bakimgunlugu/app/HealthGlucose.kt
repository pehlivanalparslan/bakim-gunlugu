package org.bakimgunlugu.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.RemoteException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.bakimgunlugu.core.HealthLogin
import org.bakimgunlugu.core.HealthRecords
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.SourceException

/** Başka uygulamaların Health Connect'e yazdığı şeker. Yalnız kişinin seçtiği uygulamanın kayıtları okunur; hiçbir şey yazılmaz. */
internal class PhoneHealthRecords(private val context: Context) : HealthRecords {
    override fun apps(): List<HealthLogin> {
        val now = Instant.now()
        return read(emptySet(), now - Duration.ofDays(3), now).map { it.metadata.dataOrigin.packageName }.distinct().map { HealthLogin(it, label(it)) }
    }

    override fun glucose(packageName: String, from: Instant, to: Instant) = read(setOf(DataOrigin(packageName)), from, to)
        // Elle yazılan veya parmaktan ölçülen değer sensör ölçümü değildir.
        .filter { it.metadata.recordingMethod != Metadata.RECORDING_METHOD_MANUAL_ENTRY && it.specimenSource != BloodGlucoseRecord.SPECIMEN_SOURCE_CAPILLARY_BLOOD }
        .map { it.time to it.level.inMilligramsPerDeciliter }

    private fun read(origins: Set<DataOrigin>, from: Instant, to: Instant): List<BloodGlucoseRecord> = try {
        runBlocking {
            val client = HealthConnectClient.getOrCreate(context)
            val found = mutableListOf<BloodGlucoseRecord>()
            var page: String? = null
            do {
                val reply = client.readRecords(ReadRecordsRequest(BloodGlucoseRecord::class, TimeRangeFilter.between(from, to), origins, pageToken = page))
                found += reply.records
                page = reply.pageToken
            } while (page != null)
            found
        }
    } catch (_: IOException) { unreadable() } catch (_: RemoteException) { unreadable() } catch (_: IllegalStateException) { unreadable() }
    // İzin kapatılmış veya arka planda okuma izni verilmemiş; uygulama açılınca yeniden denenir.
    catch (_: SecurityException) { unreadable() }

    private fun unreadable(): Nothing = throw SourceException(SourceError.OFFLINE)

    private fun label(packageName: String) = try {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
    } catch (_: PackageManager.NameNotFoundException) { packageName }
}

/** Şeker okuma iznini sorar, sonra [then] çalışır; izin verilmediyse okuma hatası formda yazar. */
@Composable
internal fun askGlucosePermission(then: () -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    if (!HealthConnect.available(context)) return then
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { then() }
    return { launcher.launch(glucosePermissions(HealthConnectClient.getOrCreate(context))) }
}

private fun glucosePermissions(client: HealthConnectClient) = buildSet {
    add(HealthPermission.getReadPermission(BloodGlucoseRecord::class))
    // Bildirim, bileşen ve düşük şeker uyarısı uygulama kapalıyken de okur.
    if (client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE)
        add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
}
