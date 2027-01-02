package org.bakimgunlugu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** contract/openapi.yaml ile aynı tipler. Sayı alanı yoksa null kalır; sıfır varsayılmaz. */
@Serializable
data class Source(val kind: String, val name: String)

@Serializable
data class MergedRecord(
    val source: Source, val sourceEventId: String, val receivedAt: String, val status: String,
    val deliveredUnits: Double? = null,
)

@Serializable
data class CareEvent(
    val type: String, val id: String, val sourceEventId: String, val source: Source,
    val effectiveAt: String, val receivedAt: String, val verification: String,
    val unit: String? = null, val value: Int? = null, val name: String? = null, val consumedCarbsG: Double? = null,
    val delivery: String? = null, val status: String? = null, val requestedUnits: Double? = null,
    val deliveredUnits: Double? = null, val countedUnits: Double? = null, val rateUnitsPerHour: Double? = null,
    val endsAt: String? = null, val possibleDuplicateOf: String? = null, val mergedFrom: List<MergedRecord> = emptyList(),
    val carriedOver: Boolean? = null, val splitEstimate: Boolean? = null,
    val separateConfirmable: Boolean? = null, val separateFrom: String? = null,
    val editable: Boolean? = null,
) {
    val isGlucose get() = type == "sensor" || type == "fingerstick"
}

@Serializable
data class Gap(val code: String, val count: Int? = null)

@Serializable
data class Summary(
    val total: Double? = null, val bolus: Double? = null, val microbolus: Double? = null, val basal: Double? = null,
    /** Kalemle verilen uzun etkili insülin; kaydı yoksa null. */
    val longActing: Double? = null,
    val lastBolusId: String? = null, val estimated: Boolean? = null, val gaps: List<Gap> = emptyList(),
)

@Serializable
data class DayView(
    val day: String, val today: String, val now: String, val summary: Summary, val events: List<CareEvent>,
    /** Kişiyle paylaşılmayan türler: glucose, insulin, meals. */
    val hidden: List<String> = emptyList(),
    val overview: DayOverview? = null,
    /** Kişinin belirlediği aralık; belirlenmediyse, şeker paylaşılmıyorsa veya sunucu eskiyse null. */
    val target: Target? = null,
)

/** Günün özeti; sunucu hesaplar. Paylaşılmayan veya bilinmeyen alan null kalır, sıfır olmaz. */
@Serializable
data class DayOverview(
    val readings: Int? = null, val averageMgDl: Int? = null, val lowestMgDl: Int? = null, val highestMgDl: Int? = null,
    val meals: Int? = null, val carbsG: Double? = null, val mealsWithoutCarbs: Int? = null,
) {
    /** Karbonhidratı yazılmamış öğün varsa toplam en az değerdir. */
    val carbs get() = carbsG?.let { if ((mealsWithoutCarbs ?: 0) > 0) tr("en az {0}", formatNumber(it)) else formatNumber(it) }
}

private val json = Json { ignoreUnknownKeys = true }

fun parseDay(text: String): DayView = json.decodeFromString(DayView.serializer(), text)
