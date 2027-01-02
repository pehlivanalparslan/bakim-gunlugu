package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Telefondaki başka bir uygulamanın Health Connect'e yazdığı şeker: xDrip+ veya sensörün kendi uygulaması. Health Connect'te insülin
// kaydı türü yoktur. iOS'taki karşılığı: HealthSource.swift (Apple Sağlık, insülin de verir).

/** Kayıtları okunacak uygulama. Şifre yoktur; izni kişi Android'in ekranında verir. */
@Serializable
@SerialName("health")
data class HealthLogin(@SerialName("package") val packageName: String, val app: String) : SourceLogin {
    override val vendor get() = Vendor.HEALTH
    override val account get() = app
    override val personId get() = packageName
    override fun makeSource(): GlucoseSource = HealthGlucoseSource(packageName, HealthRecords.phone)

    companion object {
        /** Son günlerde şeker yazmış uygulamalar; liste boş olmaz. */
        internal fun choices(records: HealthRecords): List<HealthLogin> =
            records.apps().sortedBy { it.app }.ifEmpty { throw SourceException(SourceError.NO_PERSON) }
    }
}

/** Health Connect'ten okuma. Okunamazsa [SourceException] fırlatır. */
interface HealthRecords {
    fun apps(): List<HealthLogin>
    /** Uygulamanın yazdığı sensör ölçümleri, mg/dL. */
    fun glucose(packageName: String, from: Instant, to: Instant): List<Pair<Instant, Double>>

    companion object {
        /** Uygulama açılırken telefonun okuyucusu buraya konur. */
        @Volatile
        var phone: HealthRecords = object : HealthRecords {
            override fun apps(): List<HealthLogin> = throw SourceException(SourceError.OFFLINE)
            override fun glucose(packageName: String, from: Instant, to: Instant): List<Pair<Instant, Double>> = throw SourceException(SourceError.OFFLINE)
        }
    }
}

internal class HealthGlucoseSource(private val packageName: String, private val records: HealthRecords) : GlucoseSource {
    override fun readings(minutes: Int): List<GlucoseReading> {
        val now = Instant.now()
        return inOrder(records.glucose(packageName, now - Duration.ofMinutes(minutes.toLong()), now).map { (time, mgdl) ->
            if (mgdl !in 1.0..1000.0) serviceChanged()
            GlucoseReading(time, clamped(mgdl), null)
        })
    }
}
