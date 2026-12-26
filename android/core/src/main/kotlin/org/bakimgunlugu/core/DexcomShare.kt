package org.bakimgunlugu.core

import java.net.URLEncoder
import java.time.Instant
import kotlin.math.max
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

// Dexcom Share: Follow'un da veri aldığı, belgelenmemiş hizmet. Dexcom haber vermeden değiştirebilir.
// Uç noktalar ve uygulama kimlikleri açık kaynaklı pydexcom ile aynıdır.

enum class DexcomRegion(private val titleKey: String, internal val baseUrl: String, internal val applicationId: String) {
    OUTSIDE_US(trKey("Türkiye ve diğer ülkeler"), "https://shareous1.dexcom.com/ShareWebServices/Services", "d89443d2-327c-4a6f-89e5-496bbb0317db"),
    US(trKey("ABD"), "https://share2.dexcom.com/ShareWebServices/Services", "d89443d2-327c-4a6f-89e5-496bbb0317db"),
    JAPAN(trKey("Japonya"), "https://share.dexcom.jp/ShareWebServices/Services", "d8665ade-9673-4e27-9ff6-92db4ce13d13");

    val title get() = trOf(titleKey)
}

/** Sensörü takan kişinin Dexcom hesabı; Follow hesabı değil. */
@Serializable
@SerialName("dexcom")
data class DexcomLogin(val username: String, val password: String, val region: DexcomRegion) : SourceLogin {
    override val vendor get() = Vendor.DEXCOM
    override val account get() = username
    override fun makeSource(): GlucoseSource = DexcomShareClient(this)
    override fun toString() = "DexcomLogin"
}

private val trendNames = listOf(
    "None", "DoubleUp", "SingleUp", "FortyFiveUp", "Flat", "FortyFiveDown", "SingleDown", "DoubleDown",
    "NotComputable", "RateOutOfRange",
)

@Serializable
private class ShareReading(
    @SerialName("Value") val value: Int,
    @SerialName("WT") val wt: String? = null,
    @SerialName("DT") val dt: String? = null,
    /** Eski yanıtlarda yön sayı, yenilerde addır. */
    @SerialName("Trend") val trend: JsonPrimitive? = null,
)

/** "Date(1766498400000)" veya "/Date(1766498400000+0300)/": sayı UTC'dir, ek yalnız saat dilimidir. */
private val shareTime = Regex("\\((\\d{1,15})")

/** Ölçümler eskiden yeniye döner. Bozuk tek bir kayıt sessizce atlanmaz, bütün yanıt reddedilir. */
internal fun parseShareReadings(text: String): List<GlucoseReading> {
    val raw = decodeOrNull(ListSerializer(ShareReading.serializer()), text) ?: serviceChanged()
    return raw.map {
        val ms = (it.wt ?: it.dt)?.let(shareTime::find)?.groupValues?.get(1)?.toLong() ?: 0
        if (ms <= 0) serviceChanged()
        val trend = it.trend?.intOrNull?.let(trendNames::getOrNull) ?: it.trend?.contentOrNull
        GlucoseReading(Instant.ofEpochMilli(ms), it.value, Trend.named(trend))
    }.sortedBy { it.time }
}

private class SessionExpired : Exception()

internal class DexcomShareClient(private val login: DexcomLogin, private val send: Transport = ::sendHttp) : GlucoseSource {
    private var session: String? = null

    /** Süresi dolan oturum bir kez yenilenir. */
    @Synchronized
    override fun readings(minutes: Int): List<GlucoseReading> {
        repeat(2) {
            val id = session ?: signIn().also { session = it }
            try { return fetch(id, minutes) } catch (e: SessionExpired) { session = null }
        }
        serviceChanged()
    }

    private fun signIn(): String {
        val account = identifier("General/AuthenticatePublisherAccount", "accountName", login.username)
        return identifier("General/LoginPublisherAccountById", "accountId", account)
    }

    private fun identifier(path: String, field: String, value: String): String {
        val reply = post(path, mapOf(field to value, "password" to login.password, "applicationId" to login.region.applicationId))
        val id = decodeOrNull(String.serializer(), reply)?.takeIf(::isUuid) ?: serviceChanged()
        // Sıfırlardan oluşan kimlik, hesabın bulunamadığı anlamına gelir.
        if (id == "00000000-0000-0000-0000-000000000000") throw SourceException(SourceError.BAD_LOGIN)
        return id
    }

    private fun fetch(id: String, minutes: Int): List<GlucoseReading> {
        val query = "sessionId=${URLEncoder.encode(id, "UTF-8")}&minutes=$minutes&maxCount=${max(1, minutes / 5)}"
        return parseShareReadings(post("Publisher/ReadPublisherLatestGlucoseValues?$query", emptyMap()))
    }

    private fun post(path: String, fields: Map<String, String>): String {
        val body = JsonObject(fields.mapValues { JsonPrimitive(it.value) }).toString()
        val headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        val reply = send.perform(HttpRequest("${login.region.baseUrl}/$path", headers, body))
        if (reply.status != 200) throw shareError(reply.body)
        return reply.body
    }
}

@Serializable
private class ShareFailure(@SerialName("Code") val code: String? = null, @SerialName("Message") val message: String? = null)

private fun shareError(text: String): Exception {
    val failure = decodeOrNull(ShareFailure.serializer(), text)
    val message = failure?.message.orEmpty()
    return when (failure?.code) {
        "SessionIdNotFound", "SessionNotValid" -> SessionExpired()
        "AccountPasswordInvalid" -> SourceException(SourceError.BAD_LOGIN)
        "SSO_AuthenticateMaxAttemptsExceeded" -> SourceException(SourceError.LOCKED)
        "SSO_InternalError" if "Cannot Authenticate by Account" in message -> SourceException(SourceError.BAD_LOGIN)
        "InvalidArgument" if "accountName" in message || "password" in message -> SourceException(SourceError.BAD_LOGIN)
        else -> SourceException(SourceError.SERVICE_CHANGED)
    }
}
