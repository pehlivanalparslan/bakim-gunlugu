package org.bakimgunlugu.core

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject

// Eversense NOW: takip uygulamasının kullandığı hizmet. Açık kaynaklı Esel, EversenseKit ve Nocturne ile aynı uç noktalar.

private const val NO_GLUCOSE = 65535.0

internal class EversenseClient(private val login: AccountLogin, private val send: Transport) : SessionSource<String>(), FollowerSource {
    private val data = if (login.us) "https://usapialpha.eversensedms.com" else "https://ousalphaapiservices.eversensedms.com"

    override fun signIn(): String {
        val server = if (login.us) "https://usiamapi.eversensedms.com" else "https://ousiamapialpha.eversensedms.com"
        // Uygulamanın herkeste aynı olan kimliği; kişiye ait bir sır değildir.
        val body = form(
            "grant_type" to "password", "client_id" to "eversenseMMAAndroid", "client_secret" to "6ksPx#]~wQ3U",
            "username" to login.email, "password" to login.password,
        )
        val reply = send.perform(HttpRequest("$server/connect/token", formHeaders, body))
        if (reply.status == 400 || reply.status == 401) {
            val failure = decodeOrNull(JsonObject.serializer(), reply.body)
            // 5005: üç hatalı şifreden sonra hesap 30 dakika kilitli.
            if (failure?.numberOf("error_code") == 5005.0) throw SourceException(SourceError.LOCKED)
            if (failure?.textOf("error") == "invalid_grant") throw SourceException(SourceError.BAD_LOGIN)
        }
        if (reply.status != 200) serviceChanged()
        return json(reply.body).fields.textOf("access_token")?.ifEmpty { null } ?: serviceChanged()
    }

    private fun get(token: String, path: String): List<JsonObject> {
        val reply = send.perform(HttpRequest("$data/api/care/$path", mapOf("Accept" to "application/json", "Authorization" to "Bearer $token")))
        if (reply.status == 401) throw Expired()
        if (reply.status != 200) serviceChanged()
        return json(reply.body).items.map { it.fields }
    }

    private fun JsonObject.id() = numberOf("UserID")?.toLong()?.takeIf { it > 0 }?.toString() ?: serviceChanged()

    override fun people() = signedIn { token ->
        get(token, "GetFollowingPatientList").map {
            Person(it.id(), listOfNotNull(it.textOf("FirstName"), it.textOf("LastName")).joinToString(" ").ifBlank { it.textOf("UserName").orEmpty() })
        }
    }

    override fun readings(minutes: Int): List<GlucoseReading> = signedIn { token ->
        val person = get(token, "GetFollowingPatientList").firstOrNull { it.id() == login.personId } ?: throw SourceException(SourceError.NO_PERSON)
        val latest = eversenseReading(person.numberOf("CurrentGlucose"), person.textOf("CGTime"), person.numberOf("GlucoseTrend")?.toInt())
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val since = now.minusSeconds(minutes * 60L)
        val history = historyOrNone {
            val query = form("UserID" to person.id(), "startDate" to utc(since), "endDate" to utc(now.plusSeconds(300)))
            get(token, "GetFollowingUserSensorGlucose?$query")
                // 1: sensör ölçümü; aynı listede kalibrasyon ve parmak ucu ölçümleri de vardır.
                .filter { it.numberOf("EventTypeID") == 1.0 && it.textOf("Deleted") != "true" && it.textOf("IsValid") != "false" }
                .mapNotNull { eversenseReading(it.numberOf("Value"), it.textOf("EventDate"), null) }
        }
        withLatest(history, latest).filter { it.time >= since }
    }
}

private fun utc(time: Instant) = LocalDateTime.ofInstant(time, ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))

/** Değer her zaman mg/dL, saat UTC'dir. 0 ve 65535 "ölçüm yok" demektir; 40 altı ve 400 üstü, sensörün LO ve HI'ıdır. */
private fun eversenseReading(value: Double?, time: String?, trend: Int?): GlucoseReading? {
    if (value == null) serviceChanged()
    if (value == 0.0 || value == NO_GLUCOSE) return null
    if (value !in 1.0..1000.0) serviceChanged()
    val at = try {
        LocalDateTime.parse(time?.removeSuffix("Z").orEmpty()).toInstant(ZoneOffset.UTC)
    } catch (e: DateTimeException) { serviceChanged() }
    // 6 ve 7'nin hangisinin çok hızlı düşüş olduğu bölgeye göre değişir; ters yön göstermektense yön yazılmaz.
    val arrow = when (trend) {
        1 -> Trend.DOWN
        2 -> Trend.SLIGHT_DOWN
        3 -> Trend.FLAT
        4 -> Trend.SLIGHT_UP
        5 -> Trend.UP
        else -> null
    }
    return GlucoseReading(at, value.roundToInt().let { if (it < 40) 39 else if (it > 400) 401 else it }, arrow)
}
