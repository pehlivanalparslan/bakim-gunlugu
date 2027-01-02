package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Kişisel günlükten yalnız şekeri okuyan ekran (web'de Paylaşım > "Televizyon bağla"). [key] başka hiçbir kaydı açmaz. */
@Serializable
data class ScreenLogin(val address: String, val code: String, val key: String) {
    private fun client() = DiaryClient("https://$address", code.ifEmpty { null }, cookies = ConcurrentHashMap(mapOf(COOKIE to key)))

    /** Son 3 saat, bu bilgisayarın saatine göre. [target]: kişinin belirlediği aralık. */
    class Seen(val readings: List<GlucoseReading>, val target: Target?)

    /** Engelleyicidir; hatalar [DiaryException] olur. */
    fun read(): Seen {
        // Yanıt yolda beklediyse ölçüm o kadar daha eskidir; süre istekten sayılır.
        val asked = Instant.now()
        return client().screen().run { Seen(readings(asked), target) }
    }

    fun leave() = client().leaveScreen()

    override fun toString() = "ScreenLogin"

    companion object {
        internal const val COOKIE = "EKRAN"

        /** [screenCode]: günlük sahibinin aldığı, 10 dakika geçerli tek kullanımlık kod. [serverCode]: evdeki sunucunun güvenlik kodu. */
        fun pair(address: String, serverCode: String, screenCode: String): ScreenLogin {
            val server = DiaryLogin.parse(address, serverCode, null)
            return ScreenLogin(server.address, server.code, DiaryClient("https://${server.address}", server.code.ifEmpty { null }).pairScreen(screenCode))
        }
    }
}

@Serializable
internal class ScreenView(private val now: String, private val readings: List<Dot>, private val trend: ScreenTrend? = null, val target: Target? = null) {
    @Serializable
    class Dot(val at: String, val mgDl: Int)

    /** Ölçümün yaşı sunucunun saatinden hesaplanır; bilgisayarın saati yanlışsa eski değer yeni görünmez. */
    fun readings(local: Instant): List<GlucoseReading> {
        val shift = Duration.between(OffsetDateTime.parse(now).toInstant(), local)
        return readings.mapIndexed { i, r -> GlucoseReading(OffsetDateTime.parse(r.at).toInstant() + shift, r.mgDl, if (i == readings.lastIndex) trend?.trend else null) }
    }
}

@Serializable
internal enum class ScreenTrend(val trend: Trend) {
    @SerialName("doubleUp") DOUBLE_UP(Trend.DOUBLE_UP),
    @SerialName("up") UP(Trend.UP),
    @SerialName("slightUp") SLIGHT_UP(Trend.SLIGHT_UP),
    @SerialName("flat") FLAT(Trend.FLAT),
    @SerialName("slightDown") SLIGHT_DOWN(Trend.SLIGHT_DOWN),
    @SerialName("down") DOWN(Trend.DOWN),
    @SerialName("doubleDown") DOUBLE_DOWN(Trend.DOUBLE_DOWN),
}
