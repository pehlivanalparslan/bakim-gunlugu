package org.bakimgunlugu.core

import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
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
) {
    val isGlucose get() = type == "sensor" || type == "fingerstick"
}

@Serializable
data class Gap(val code: String, val count: Int? = null)

@Serializable
data class Summary(
    val total: Double? = null, val bolus: Double? = null, val microbolus: Double? = null, val basal: Double? = null,
    val lastBolusId: String? = null, val estimated: Boolean? = null, val gaps: List<Gap> = emptyList(),
)

@Serializable
data class DayView(val day: String, val today: String, val now: String, val summary: Summary, val events: List<CareEvent>)

private val json = Json { ignoreUnknownKeys = true }

fun parseDay(text: String): DayView = json.decodeFromString(DayView.serializer(), text)

/** Engelleyen çağrıdır; arka plan iş parçacığında çalıştırın. Hata durumunda istisna fırlatır. */
fun fetchDay(baseUrl: String, day: String): DayView {
    val connection = URI("$baseUrl/api/v1/days/$day").toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = 5_000
    connection.readTimeout = 10_000
    try {
        check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
        return parseDay(connection.inputStream.bufferedReader().use { it.readText() })
    } finally {
        connection.disconnect()
    }
}

private fun pathPart(id: String) = URLEncoder.encode(id, "UTF-8").replace("+", "%20")

/** Kullanıcının "ayrı doz" onayını kaydeder veya geri alır. Engelleyen çağrıdır; hata durumunda istisna fırlatır. */
fun sendSeparate(baseUrl: String, id: String, otherId: String, separate: Boolean) {
    val url = URI("$baseUrl/api/v1/insulin/${pathPart(id)}/separate-from/${pathPart(otherId)}").toURL()
    val connection = url.openConnection() as HttpURLConnection
    connection.connectTimeout = 5_000
    connection.readTimeout = 10_000
    connection.requestMethod = if (separate) "PUT" else "DELETE"
    try {
        check(connection.responseCode == 204) { "HTTP ${connection.responseCode}" }
    } finally {
        connection.disconnect()
    }
}
