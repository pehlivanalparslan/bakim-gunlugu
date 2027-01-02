package org.bakimgunlugu.app

import android.content.Context
import android.os.Bundle
import android.os.RemoteException
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.io.IOException
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Period
import kotlin.reflect.KClass
import org.bakimgunlugu.core.DailyValue
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.tr

/** Sunucudaki bir ölçünün Health Connect karşılığı; günlük ortalama veya toplam okunur. */
internal class PhoneMeasure(val type: String, record: KClass<out Record>, val metrics: Set<AggregateMetric<*>>, val read: (AggregationResult) -> Pair<Double, Double?>?) {
    val permission = HealthPermission.getReadPermission(record)
}

/**
 * Android'in ortak sağlık deposu. Yalnız okunur. Şeker, insülin ve karbonhidrat bilerek alınmaz: günlüğe sensör ve pompa
 * bağlantısından gelirler, buradan da gelseler iki kez sayılırlardı. Kaynak olarak seçilen şeker ayrıdır: HealthGlucose.kt.
 */
internal object HealthConnect {
    const val NAME = "Health Connect"
    /** Ek izin olmadan Health Connect'in verdiği en eski süre. */
    private const val DAYS = 30L

    private val byDay = listOf(
        PhoneMeasure("weight", WeightRecord::class, setOf(WeightRecord.WEIGHT_AVG)) { it[WeightRecord.WEIGHT_AVG]?.let { m -> m.inKilograms to null } },
        PhoneMeasure("height", HeightRecord::class, setOf(HeightRecord.HEIGHT_AVG)) { it[HeightRecord.HEIGHT_AVG]?.let { m -> m.inMeters * 100 to null } },
        PhoneMeasure("bloodPressure", BloodPressureRecord::class, setOf(BloodPressureRecord.SYSTOLIC_AVG, BloodPressureRecord.DIASTOLIC_AVG)) {
            val high = it[BloodPressureRecord.SYSTOLIC_AVG]
            val low = it[BloodPressureRecord.DIASTOLIC_AVG]
            if (high == null || low == null) null else high.inMillimetersOfMercury to low.inMillimetersOfMercury
        },
        PhoneMeasure("restingHeartRate", RestingHeartRateRecord::class, setOf(RestingHeartRateRecord.BPM_AVG)) { it[RestingHeartRateRecord.BPM_AVG]?.let { n -> n.toDouble() to null } },
        PhoneMeasure("steps", StepsRecord::class, setOf(StepsRecord.COUNT_TOTAL)) { it[StepsRecord.COUNT_TOTAL]?.let { n -> n.toDouble() to null } },
        PhoneMeasure("activeMinutes", ExerciseSessionRecord::class, setOf(ExerciseSessionRecord.EXERCISE_DURATION_TOTAL)) {
            it[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.let { d -> d.toMinutes().toDouble() to null }
        },
    )
    private val sleep = PhoneMeasure("sleepHours", SleepSessionRecord::class, setOf(SleepSessionRecord.SLEEP_DURATION_TOTAL)) {
        it[SleepSessionRecord.SLEEP_DURATION_TOTAL]?.let { d -> d.toMinutes() / 60.0 to null }
    }
    val permissions = (byDay + sleep).map { it.permission }.toSet()

    fun available(context: Context) = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    fun needsInstall(context: Context) = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED

    suspend fun read(context: Context, now: LocalDateTime = LocalDateTime.now()): List<DailyValue> = try {
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        val firstDay = now.toLocalDate().minusDays(DAYS - 1)
        // Gece uykusu, uyanılan güne yazılsın diye gün 18.00'de başlatılır.
        read(client, byDay.filter { it.permission in granted }, firstDay.atStartOfDay(), now, 0) +
            read(client, listOf(sleep).filter { it.permission in granted }, firstDay.minusDays(1).atTime(LocalTime.of(18, 0)), now, 1)
    } catch (_: IOException) {
        throw InvalidEntry(tr("{0} okunamadı. Yeniden deneyin.", NAME))
    } catch (_: SecurityException) {
        throw InvalidEntry(tr("{0} izni kapatılmış. Yeniden izin verin.", NAME))
    } catch (_: IllegalStateException) {
        throw InvalidEntry(tr("{0} şu an kullanılamıyor.", NAME))
    } catch (_: RemoteException) {
        throw InvalidEntry(tr("{0} okunamadı. Yeniden deneyin.", NAME))
    }

    private suspend fun read(client: HealthConnectClient, measures: List<PhoneMeasure>, from: LocalDateTime, to: LocalDateTime, shift: Long): List<DailyValue> {
        if (measures.isEmpty()) return emptyList()
        val days = client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(measures.flatMap { it.metrics }.toSet(), TimeRangeFilter.between(from, to), Period.ofDays(1)))
        return days.flatMap { bucket ->
            val day = bucket.startTime.toLocalDate().plusDays(shift).toString()
            measures.mapNotNull { m -> m.read(bucket.result)?.let { (value, second) -> DailyValue(m.type, day, value, second) } }
        }
    }
}

/** Health Connect'in izin ekranından açılan açıklama. */
class HealthPrivacyActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        applyOverrideConfiguration(AppLanguage.configuration(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                Scaffold { insets ->
                    Column(Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState())) {
                        TopBar(tr("Sağlık verileriniz"), onClose = ::finish)
                        Column(Modifier.padding(20.dp), gap) {
                            Text(tr("Bakım Günlüğü; kilo, boy, tansiyon, dinlenme nabzı, adım, hareket ve uyku verilerini yalnız siz “aktar” dediğinizde okur ve Health Connect'e hiçbir şey yazmaz."))
                            Text(tr("Kaynak olarak Health Connect'i seçerseniz seçtiğiniz uygulamanın yazdığı şeker de okunur; arka planda okuma izni verirseniz uygulama kapalıyken de."))
                            Text(tr("Okunan günlük değerler yalnız bağlandığınız kendi günlük sunucunuza gönderilir ve orada şifreli saklanır. Reklam veya başka bir şirketle paylaşılmaz."))
                            Text(tr("Aktarılanları Bakım bölümünden silebilir, izinleri Health Connect'ten kapatabilirsiniz."))
                        }
                    }
                }
            }
        }
    }
}
