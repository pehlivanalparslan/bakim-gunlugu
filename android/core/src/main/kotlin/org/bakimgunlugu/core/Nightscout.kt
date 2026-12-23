package org.bakimgunlugu.core

import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** [token], Nightscout yönetim ekranında açılan erişim anahtarıdır; herkese açık sitede gerekmez. */
@Serializable
@SerialName("nightscout")
@ConsistentCopyVisibility
data class NightscoutLogin internal constructor(internal val site: String, internal val token: String?) : SourceLogin {
    override val vendor get() = Vendor.NIGHTSCOUT
    override val account: String get() = URI(site).host
    override fun makeSource(): GlucoseSource = NightscoutClient(this)
    override fun toString() = "NightscoutLogin"

    companion object {
        /** Adres geçersizse veya şifresizse (http) null döner. */
        fun parse(address: String, token: String): NightscoutLogin? {
            val trimmed = address.trim()
            val uri = try {
                URI(if ("://" in trimmed) trimmed else "https://$trimmed")
            } catch (e: URISyntaxException) { return null }
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty()) return null
            // Tarayıcıdan kopyalanan adresin sorgu kısmı atılır.
            val port = if (uri.port >= 0) ":${uri.port}" else ""
            return NightscoutLogin("https://${uri.host}$port${uri.rawPath.trimEnd('/')}", token.trim().ifEmpty { null })
        }
    }
}

/** Nightscout'un belgelenmiş REST API'si (v1), yalnız okuma. */
internal class NightscoutClient(private val login: NightscoutLogin, private val send: Transport = ::sendHttp) : GlucoseSource {
    override fun readings(minutes: Int): List<GlucoseReading> {
        val since = Instant.now().minusSeconds(minutes * 60L).toEpochMilli()
        // Bazı sensörler dakikada bir ölçer; count buna göredir.
        val token = login.token?.let { "&token=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val url = "${login.site}/api/v1/entries/sgv.json?find%5Bdate%5D%5B%24gte%5D=$since&count=$minutes$token"
        val reply = send.perform(HttpRequest(url, mapOf("Accept" to "application/json")))
        return when (reply.status) {
            200 -> parseNightscout(reply.body)
            401, 403 -> throw SourceException(SourceError.BAD_LOGIN)
            else -> serviceChanged()
        }
    }
}

@Serializable
private class NightscoutEntry(val sgv: Double, val date: Double, val direction: String? = null)

internal fun parseNightscout(text: String): List<GlucoseReading> {
    val entries = decodeOrNull(ListSerializer(NightscoutEntry.serializer()), text) ?: serviceChanged()
    return entries
        // 13'ten küçük değerler ölçüm değil, sensör hata kodudur. İki yükleyici aynı ölçümü gönderebilir.
        .filter { it.sgv >= 13 }
        .distinctBy { it.date }
        .map { GlucoseReading(Instant.ofEpochMilli(it.date.toLong()), it.sgv.roundToInt(), Trend.named(it.direction)) }
        .sortedBy { it.time }
}
