package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable

/**
 * Kişisel günlüğe aktarılan insülin kayıtları (PUT /pump-events). Sunucuda [from, to) aralığındaki eski kayıtların
 * yerine geçer; tekilleştirme ve toplam kuralları orada uygulanır.
 */
@Serializable
data class PumpEvents(val source: Source, val from: String, val to: String, val events: List<Item>) {
    @Serializable
    data class Source(val kind: String, val name: String)

    @Serializable
    data class Item(
        val id: String,
        val delivery: String,
        val at: String,
        val endsAt: String? = null,
        val requestedUnits: Double? = null,
        val deliveredUnits: Double? = null,
        val rateUnitsPerHour: Double? = null,
    )
}

/** Liste eksikse veya aralığa henüz kayıt ulaşmadıysa null döner: gönderilirse sunucudaki sağlam kayıtlar silinir. */
fun InsulinLog.forDiary(sourceName: String): PumpEvents? {
    if (incomplete || to <= from) return null
    fun inRange(time: Instant) = time >= from && time < to
    // Sunucu bozuk bir değer yüzünden bütün listeyi geri çevirmesin; aşırı değer bilinmiyor sayılır.
    fun Double?.plausible() = this?.takeIf { it in 0.0..100.0 }
    val doses = boluses.filter { inRange(it.time) }.map {
        PumpEvents.Item(
            it.id, if (it.automatic) "microbolus" else "bolus", it.time.toString(),
            // Yayma bolusta kaynağın yazdığı miktarın ne kadarının verildiği bilinmez.
            requestedUnits = (if (it.extended) it.requested ?: it.units else it.requested).plausible(),
            deliveredUnits = (if (it.extended) null else it.units).plausible(),
        )
    }
    val rates = basals.filter { inRange(it.start) }.map {
        PumpEvents.Item(
            it.id, "basal", it.start.toString(),
            endsAt = it.end?.takeIf { end -> Duration.between(it.start, end) <= Duration.ofDays(1) }?.toString(),
            rateUnitsPerHour = when (val rate = it.rate) {
                is BasalRate.UnitsPerHour -> rate.value.plausible()
                BasalRate.Suspended -> 0.0
                is BasalRate.Percent, BasalRate.Unknown -> null
            },
        )
    }
    return PumpEvents(PumpEvents.Source("loop", sourceName), from.toString(), to.toString(), doses + rates)
}
