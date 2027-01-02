package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Loop'un (veya AndroidAPS, Trio gibi OpenAPS türevlerinin) kaynağa yazdığı durum. Yalnız okunur ve gösterilir: pompaya komut
// gönderilmez, buradaki sayılardan doz hesaplanmaz ve doz hesabına girmez. iOS'taki karşılığı: LoopStatus.swift.

interface LoopStatusSource : GlucoseSource {
    /** Engelleyen çağrıdır. */
    fun loopStatus(now: Instant): LoopStatus
}

data class LoopStatus(
    /** Son başarılı çalışma; okunan kayıtlarda yoksa null. */
    val lastRun: Instant?,
    /** Son başarılı çalışmadan sonra hata yazılmış. */
    val failedSince: Boolean,
    /** Etkisi süren insülin ve karbonhidrat: sistemin kendi hesabı. */
    val insulin: Reported?,
    val carbs: Reported?,
    /** Son [CHANGE_DAYS] gündeki son değişim kaydı. */
    val sensorAt: Instant?,
    val setAt: Instant?,
    /** Loop'un son çalışmasındaki kendi tahmini. OpenAPS türevleri birkaç ayrı eğri yazar; onlar okunmaz. */
    val predicted: Predicted? = null,
) {
    /** [values]: [start] anından başlayarak 5 dakikada bir, mg/dL. */
    data class Predicted(val start: Instant, val values: List<Double>)

    data class Reported(val value: Double, val time: Instant) {
        fun isStale(now: Instant) = Duration.between(time, now) > LIMIT
    }

    /** Loop 5 dakikada bir çalışır; LoopDocs'ta da 15 dakika tamamlanmayan döngü "kırmızı"dır. Hepsi hatalıysa da durmuştur. */
    fun stopped(now: Instant) = if (lastRun == null) failedSince else Duration.between(lastRun, now) > LIMIT

    companion object {
        val LIMIT: Duration = Duration.ofMinutes(15)
        val LOOKBACK: Duration = Duration.ofHours(24)
        const val CHANGE_DAYS = 30L
    }
}

/** Kilit ekranındaki kısa satır: "IOB 1,2 ünite · COB 20 g". Eski veya okunmayan sayı yazılmaz; hiçbiri yoksa null. */
fun LoopStatus.line(now: Instant): String? = listOfNotNull(
    insulin?.takeIf { !it.isStale(now) }?.let { tr("IOB {0} ünite", formatNumber(it.value)) },
    carbs?.takeIf { !it.isStale(now) }?.let { tr("COB {0} g", formatNumber(it.value)) },
).joinToString(" · ").ifEmpty { null }

/** "3 gün 4 saat" */
fun formatDays(from: Instant, now: Instant): String {
    val hours = Duration.between(from, now).toHours().coerceAtLeast(0)
    return if (hours < 24) tr("{0} saat", hours) else tr("{0} gün {1} saat", hours / 24, hours % 24)
}

private fun JsonObject.part(key: String) = this[key] as? JsonObject
private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifEmpty { null }
private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }
private fun JsonObject.time(key: String) = text(key)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
private fun JsonObject.isFalse(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == false

/** Alan adları Nightscout'un `lib/client-core/devicestatus` klasöründeki okuyucularla aynıdır. */
internal fun parseLoopStatus(statuses: String, changes: String, now: Instant): LoopStatus {
    fun list(text: String) = decodeOrNull(ListSerializer(JsonObject.serializer()), text) ?: serviceChanged()
    // Küçük saat farkına izin verilir; gelecekteki kayıt "az önce çalıştı" gibi görünmesin.
    val latest = now.plusSeconds(5 * 60)
    val runs = mutableListOf<Instant>()
    val failures = mutableListOf<Instant>()
    val insulin = mutableListOf<LoopStatus.Reported>()
    val carbs = mutableListOf<LoopStatus.Reported>()
    var predicted: LoopStatus.Predicted? = null
    fun MutableList<LoopStatus.Reported>.note(value: Double?, time: Instant?) {
        if (value != null && time != null && time <= latest) add(LoopStatus.Reported(value, time))
    }
    for (record in list(statuses)) {
        val written = record.time("created_at")
        record.part("loop")?.let { loop ->
            val time = loop.time("timestamp") ?: return@let
            val failed = loop.text("failureReason") != null || loop["failureReason"] is JsonObject || loop.part("enacted")?.isFalse("received") == true
            if (time <= latest) (if (failed) failures else runs) += time
            loop.part("predicted")?.let { own ->
                val start = own.time("startDate") ?: return@let
                val values = (own["values"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf(Double::isFinite) ?: return@let }
                if (!failed && start <= latest && predicted.let { it == null || it.start < start }) predicted = LoopStatus.Predicted(start, values)
            }
            loop.part("iob")?.let { insulin.note(it.number("iob"), it.time("timestamp") ?: time) }
            loop.part("cob")?.let { carbs.note(it.number("cob"), it.time("timestamp") ?: time) }
        }
        record.part("openaps")?.let { openaps ->
            for (name in listOf("suggested", "enacted")) {
                val block = openaps.part(name) ?: continue
                val time = block.time("timestamp") ?: written ?: continue
                // Uygulanamayan öneri de sistemin çalıştığını değil, hata verdiğini gösterir.
                val failed = name == "enacted" && (block.isFalse("received") || block.isFalse("recieved"))
                if (time <= latest) (if (failed) failures else runs) += time
                carbs.note(block.number("COB"), time)
            }
            val iob: JsonElement? = openaps["iob"]
            ((iob as? JsonArray)?.firstOrNull() ?: iob as? JsonObject)?.let { it as? JsonObject }
                ?.let { insulin.note(it.number("iob"), it.time("timestamp") ?: it.time("time") ?: written) }
        }
    }
    val lastRun = runs.maxOrNull()
    val events = list(changes).filter { !it.isFalse("isValid") }.mapNotNull { event -> event.time("created_at")?.takeIf { it <= latest }?.let { event.text("eventType") to it } }
    fun last(vararg types: String) = events.filter { it.first in types }.maxOfOrNull { it.second }
    return LoopStatus(
        lastRun, failures.any { lastRun == null || it > lastRun }, insulin.maxByOrNull { it.time }, carbs.maxByOrNull { it.time },
        sensorAt = last("Sensor Start", "Sensor Change"), setAt = last("Site Change"), predicted = predicted,
    )
}
