package org.bakimgunlugu.core

import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import kotlin.math.abs
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// twiist insiight: takip uygulamasının kullandığı hizmet; giriş Amazon Cognito iledir. Açık kaynaklı Nocturne ile
// aynı uç noktalar ve ikili biçim.

private const val TWIIST = "https://follower-service.mytwiistportal.com/pwd"

/** 2008-01-01T00:00:00Z; twiist ve Tandem saniyeleri buradan sayar. */
internal const val PUMP_EPOCH = 1_199_145_600L

internal class TwiistClient(private val login: AccountLogin, private val send: Transport) : SessionSource<String>(), FollowerSource {
    override fun signIn(): String {
        val body = JsonObject(mapOf(
            "AuthFlow" to JsonPrimitive("USER_PASSWORD_AUTH"), "ClientId" to JsonPrimitive("65ev2vbkr2mle7uu4cqkn7ohgl"),
            "AuthParameters" to JsonObject(mapOf("USERNAME" to JsonPrimitive(login.email), "PASSWORD" to JsonPrimitive(login.password))),
        )).toString()
        val headers = mapOf("Content-Type" to "application/x-amz-json-1.1", "X-Amz-Target" to "AWSCognitoIdentityProviderService.InitiateAuth")
        val reply = send.perform(HttpRequest("https://cognito-idp.us-east-1.amazonaws.com/", headers, body))
        if (reply.status == 400) {
            val failure = decodeOrNull(JsonObject.serializer(), reply.body)
            throw SourceException(when (failure?.textOf("__type")?.substringAfterLast('#')) {
                "NotAuthorizedException" -> if ("attempts exceeded" in failure.textOf("message").orEmpty()) SourceError.LOCKED else SourceError.BAD_LOGIN
                "UserNotFoundException" -> SourceError.BAD_LOGIN
                "PasswordResetRequiredException", "UserNotConfirmedException" -> SourceError.ACTION_NEEDED
                else -> SourceError.SERVICE_CHANGED
            })
        }
        if (reply.status != 200) serviceChanged()
        val answer = json(reply.body).fields
        // Yeni şifre veya ikinci adım isteniyor; kişi bunu twiist'in uygulamasında yapar.
        if (answer.textOf("ChallengeName") != null) throw SourceException(SourceError.ACTION_NEEDED)
        return (answer["AuthenticationResult"] as? JsonObject)?.textOf("AccessToken") ?: serviceChanged()
    }

    private fun get(token: String, path: String): HttpReply {
        val headers = mapOf(
            "Accept" to "*/*", "Authorization" to "Bearer $token",
            "User-Agent" to "twiist insiight/1.0.2 CFNetwork/1568.100.1.2.3 Darwin/24.0.0",
        )
        val reply = send.perform(HttpRequest("$TWIIST/$path", headers))
        if (reply.status == 401) throw Expired()
        if (reply.status != 200) serviceChanged()
        return reply
    }

    override fun people() = signedIn { token ->
        json(get(token, "overviews").body).items.map {
            val id = it.fields.textOf("pwdId")?.takeIf(::isUuid) ?: serviceChanged()
            Person(id.lowercase(), it.fields.textOf("pwdNickname").orEmpty())
        }
    }

    override fun readings(minutes: Int): List<GlucoseReading> = signedIn { token ->
        val since = Instant.now().minusSeconds(minutes * 60L)
        twiistReadings(json(get(token, "${login.personId}/package").body).fields).filter { it.time >= since }
    }
}

internal fun twiistReadings(answer: JsonObject): List<GlucoseReading> {
    val status = (answer["status"] ?: serviceChanged()).fields
    val blob = (status["glucoseHistory"] as? JsonObject)?.textOf("data")
    if (blob.isNullOrEmpty()) return emptyList()
    val readings = inOrder(twiistRecords(blob))
    val summary = status["summary"] as? JsonObject ?: return readings
    // Yön yalnız özetin saatindeki ölçüme aittir. Dilim yazmıyorsa UTC sayılır; yanlışsa ölçüm bulunmaz, yön yazılmaz.
    val at = summary.textOf("lastGlucoseDate")?.let {
        try {
            DateTimeFormatter.ISO_DATE_TIME.withZone(ZoneOffset.UTC).parse(it, Instant::from)
        } catch (e: DateTimeException) { return readings }
    } ?: readings.lastOrNull()?.time
    val trend = twiistTrend(summary.textOf("lastGlucoseTrend"))
    return readings.map { if (at != null && abs(it.time.epochSecond - at.epochSecond) < 30) it.copy(trend = trend) else it }
}

/** Hem "FortyFiveUp" hem "FORTY_FIVE_UP" biçimi görülmüş; tek ok "UP" de yazılır. */
private fun twiistTrend(name: String?): Trend? {
    val plain = name?.replace("_", "")?.lowercase() ?: return null
    return Trend.entries.firstOrNull { plain == it.wireName.lowercase() || plain == it.wireName.lowercase().removePrefix("single") }
}

/** base64 içinde başlıksız deflate; her kayıt 8 bayt: 2008'den beri saniye ve mg/dL'nin 100 katı. */
private fun twiistRecords(blob: String): List<GlucoseReading> {
    val bytes = try {
        InflaterInputStream(ByteArrayInputStream(Base64.getDecoder().decode(blob)), Inflater(true)).use { it.readBytes() }
    } catch (e: IOException) { serviceChanged() } catch (e: IllegalArgumentException) { serviceChanged() }
    if (bytes.isEmpty() || bytes.size % 8 != 0) serviceChanged()
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    return List(bytes.size / 8) { buffer.int.toUInt().toLong() to buffer.int.toUInt().toLong() }.mapNotNull { (seconds, hundredths) ->
        // 20'nin altı mg/dL olamaz; birim mmol/L'ye dönmüş olabilir.
        if (hundredths == 0L) null
        else if (hundredths !in 2_000L..100_000L) serviceChanged()
        else GlucoseReading(epoch((PUMP_EPOCH + seconds).toDouble()), ((hundredths + 50) / 100).toInt().let { if (it < 40) 39 else if (it > 400) 401 else it }, null)
    }
}
