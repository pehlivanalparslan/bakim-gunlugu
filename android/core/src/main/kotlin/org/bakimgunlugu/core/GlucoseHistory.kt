package org.bakimgunlugu.core

import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable

/**
 * Canlı grafiğin geçmişi. Kaynakların çoğu yalnız son 12–24 saati verir; daha eskisi telefonda biriktirilir. Yalnız grafikte
 * kullanılır: uyarılar, tahmin ve günlüğe yazma kaynağın verdiği ölçümlere bakar. iOS'taki karşılığı: GlucoseHistory.swift.
 * [owner]: hangi hesabın ölçümleri olduğu; başka hesabın geçmişi gösterilmez.
 */
@Serializable
data class GlucoseHistory(val owner: String, private val kept: List<Kept> = emptyList()) {
    /** [at]: saniye. */
    @Serializable
    data class Kept(val at: Long, val mgdl: Int)

    val readings get() = kept.map { GlucoseReading(Instant.ofEpochSecond(it.at), it.mgdl, null) }

    /** Kaynağın şimdi verdiği aralıkta yalnız onun ölçümleri geçerlidir: düzeltilen veya silinen ölçüm eski hâliyle kalmaz. */
    fun add(latest: List<GlucoseReading>, now: Instant): GlucoseHistory {
        val new = inOrder(latest).map { Kept(it.time.epochSecond, it.mgdl) }
        val from = new.firstOrNull()?.at ?: return this
        val to = new.last().at
        val oldest = now.minus(SPAN).epochSecond
        return copy(kept = (kept.filter { it.at < from || it.at > to } + new).filter { it.at >= oldest }.sortedBy { it.at })
    }

    companion object {
        val SPAN: Duration = Duration.ofHours(48)

        /** Hesap adı dosyada açık yazmasın diye özeti tutulur. */
        fun owner(login: SourceLogin): String =
            MessageDigest.getInstance("SHA-256").digest("${login.vendor}|${login.account}|${login.personId.orEmpty()}".toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}

/** Grafiğin gösterdiği süre, saat: kaynağın verdiği kadar, telefonda daha eskisi varsa en çok 48. */
fun chartHours(readings: List<GlucoseReading>, usual: Int, now: Instant): Int {
    val oldest = readings.firstOrNull()?.time ?: return usual
    return ((Duration.between(oldest, now).seconds + 3599) / 3600).toInt().coerceIn(usual, GlucoseHistory.SPAN.toHours().toInt())
}
