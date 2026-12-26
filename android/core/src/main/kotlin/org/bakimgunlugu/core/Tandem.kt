package org.bakimgunlugu.core

import java.net.CookieManager
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Tandem Source: pompanın telefon uygulamasının veri yüklediği site. Açık kaynaklı tconnectsync ile aynı uç noktalar.
// Veri yaklaşık saatte bir yüklenir; canlı değildir.

private class TandemRegion(server: String, val source: String, val clientId: String, val callback: String) {
    val accounts = "https://$server/accounts/api"
}

private val tandemUs = TandemRegion(
    "tdcservices.tandemdiabetes.com", "https://source.tandemdiabetes.com", "0oa4wnbvtladeyVZX4h7", "https://sso.tandemdiabetes.com/auth/callback",
)
private val tandemElsewhere = TandemRegion(
    "tdcservices.eu.tandemdiabetes.com", "https://source.eu.tandemdiabetes.com", "1519e414-eeec-492e-8c5e-97bea4815a10",
    "https://source.eu.tandemdiabetes.com/authorize/callback",
)
private const val TANDEM_SSO = "https://sso.tandemdiabetes.com/"
/** Site tarayıcı dışından gelen isteği geri çevirir. */
private const val BROWSER = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
/** Dexcom G6, Libre 2, Dexcom G7 ve Libre 3 ölçümleri. */
private val CGM_EVENTS = listOf(256, 372, 399, 480)
private const val CLOCK_TOLERANCE = 5 * 60L

internal class TandemSession(val token: String, val pumperId: String)

internal class TandemClient(
    private val login: AccountLogin, private val send: Transport, private val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: () -> Instant = Instant::now,
) : SessionSource<TandemSession>() {
    private var answer: List<GlucoseReading> = emptyList()
    private var answeredFor = 0
    private var answeredAt = Instant.EPOCH
    private val region = if (login.us) tandemUs else tandemElsewhere

    override fun signIn(): TandemSession {
        val cookies = CookieManager()
        fun ask(url: String, headers: Map<String, String> = emptyMap(), body: String? = null): HttpReply {
            val uri = URI(url)
            val saved = cookies.get(uri, emptyMap())["Cookie"].orEmpty().joinToString("; ")
            val all = mapOf("User-Agent" to BROWSER, "Referer" to TANDEM_SSO) + headers + if (saved.isEmpty()) emptyMap() else mapOf("Cookie" to saved)
            return send.perform(HttpRequest(url, all, body, follow = false)).also { cookies.put(uri, it.headers) }
        }

        ask(TANDEM_SSO)
        val credentials = JsonObject(mapOf("username" to JsonPrimitive(login.email), "password" to JsonPrimitive(login.password))).toString()
        val answer = ask("${region.accounts}/login", mapOf("Content-Type" to "application/json"), credentials)
        if (answer.status == 400 || answer.status == 401) throw SourceException(SourceError.BAD_LOGIN)
        if (answer.status != 200) serviceChanged()
        val status = json(answer.body).fields.textOf("status") ?: serviceChanged()
        if (!status.equals("SUCCESS", ignoreCase = true)) throw SourceException(if ("LOCK" in status.uppercase()) SourceError.LOCKED else SourceError.BAD_LOGIN)

        val encoder = Base64.getUrlEncoder().withoutPadding()
        val verifier = encoder.encodeToString(ByteArray(48).also(SecureRandom()::nextBytes))
        val challenge = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        var url = "${region.accounts}/connect/authorize?" + form(
            "client_id" to region.clientId, "response_type" to "code", "scope" to "openid profile email",
            "redirect_uri" to region.callback, "code_challenge" to challenge, "code_challenge_method" to "S256",
        )
        var code: String? = null
        for (step in 0 until 10) {
            val reply = ask(url)
            if (reply.status !in 300..399) break
            val location = reply.headers.entries.firstOrNull { it.key.equals("Location", ignoreCase = true) }?.value?.firstOrNull() ?: break
            url = try { URI(url).resolve(location).toString() } catch (e: IllegalArgumentException) { serviceChanged() }
            if (!url.startsWith("https://")) serviceChanged()
            // Kod adrestedir; dönüş sayfasını açmaya gerek yoktur.
            if (url.startsWith(region.callback + "?")) {
                code = url.substringAfter('?').substringBefore('#').split('&').firstOrNull { it.startsWith("code=") }
                    ?.let { URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                break
            }
        }
        val exchange = form(
            "grant_type" to "authorization_code", "client_id" to region.clientId, "code" to (code ?: serviceChanged()),
            "redirect_uri" to region.callback, "code_verifier" to verifier,
        )
        val tokens = ask("${region.accounts}/connect/token", formHeaders, exchange)
        if (tokens.status != 200) serviceChanged()
        val body = json(tokens.body).fields
        val claims = body.textOf("id_token")?.split('.')?.getOrNull(1) ?: serviceChanged()
        val payload = try { Base64.getUrlDecoder().decode(claims).decodeToString() } catch (e: IllegalArgumentException) { serviceChanged() }
        val pumperId = json(payload).fields.textOf("pumperId")?.takeIf(Regex("[0-9A-Za-z-]+")::matches) ?: serviceChanged()
        return TandemSession(body.textOf("access_token") ?: serviceChanged(), pumperId)
    }

    private fun get(session: TandemSession, path: String): JsonObject {
        val headers = mapOf(
            "Accept" to "application/json", "Authorization" to "Bearer ${session.token}", "User-Agent" to BROWSER,
            // Site, isteğin kendi sayfasından gelmesini bekler.
            "Origin" to region.source, "Referer" to "${region.source}/",
        )
        val reply = send.perform(HttpRequest("${region.source}/api/reports/bff/$path", headers))
        if (reply.status == 401) throw Expired()
        if (reply.status != 200) serviceChanged()
        return json(reply.body).fields
    }

    /** Ekran dakikada bir sorar; veri saatte bir değiştiği için site en çok 10 dakikada bir okunur. */
    @Synchronized
    override fun readings(minutes: Int): List<GlucoseReading> {
        val now = clock()
        if (minutes > answeredFor || Duration.between(answeredAt, now) !in Duration.ZERO..Duration.ofMinutes(10)) {
            answer = read(minutes)
            answeredFor = minutes
            answeredAt = now
        }
        return answer.filter { it.time >= now.minusSeconds(minutes * 60L) }
    }

    private fun read(minutes: Int): List<GlucoseReading> = signedIn { session ->
        val pumps = (get(session, "pumper/${session.pumperId}")["pumps"] ?: serviceChanged()).items.map { it.fields }
        // Eski pompa hesapta kalır; en son veri yükleyen seçilir.
        val pump = pumps.filter { it.textOf("maxDateOfEvents") != null }.maxByOrNull { local(it.textOf("maxDateOfEvents")) } ?: return@signedIn emptyList()
        checkClock(pump)
        val id = pump.textOf("assignmentId")?.takeIf(::isUuid) ?: serviceChanged()
        val since = clock().minusSeconds(minutes * 60L)
        val query = form(
            "pumperId" to session.pumperId, "startDate" to "${day(since)}T00:00:00Z", "endDate" to "${day(clock())}T23:59:59Z",
            "eventCodes" to CGM_EVENTS.joinToString(","),
        )
        tandemReadings(get(session, "pump-logs/$id?$query"), zone)
    }

    private fun day(time: Instant): LocalDate = time.atZone(zone).toLocalDate()

    /**
     * Pompa saati dilimsiz yazar. İleri olan bir pompa saati, bir saatlik ölçümü yeni gösterir; bu yüzden pompanın son
     * kaydı yükleme anından sonraysa hiçbir değer gösterilmez. Geri olan saat ölçümü eski gösterir, bu güvenli yöndür.
     */
    private fun checkClock(pump: JsonObject) {
        val uploaded = try { OffsetDateTime.parse(pump.textOf("lastUploadDate").orEmpty()).toInstant() } catch (e: DateTimeException) { serviceChanged() }
        val newest = local(pump.textOf("maxDateOfEvents")).atZone(zone).toInstant()
        if (Duration.between(uploaded, newest).seconds > CLOCK_TOLERANCE) throw SourceException(SourceError.PUMP_CLOCK)
    }
}

private fun local(text: String?): LocalDateTime =
    try { LocalDateTime.parse(text?.removeSuffix("Z").orEmpty()) } catch (e: DateTimeException) { serviceChanged() }

internal fun tandemReadings(answer: JsonObject, zone: ZoneId): List<GlucoseReading> {
    // Pompanın saati değiştirildiyse öncesindeki kayıtların saati bilinemez; yalnız sonrası okunur.
    val changed = (answer["clockChanges"] as? JsonArray).orEmpty().maxOfOrNull { order(it.fields) } ?: -1.0
    return inOrder((answer["events"] ?: serviceChanged()).items.map { it.fields }
        .filter { it.numberOf("eventCode")?.toInt() in CGM_EVENTS && order(it) > changed }.mapNotNull { event ->
            val fields = (event["eventProperties"] ?: serviceChanged()).fields
            val shown = fields.numberOf("currentGlucoseDisplayValue") ?: 0.0
            val value = when (fields.numberOf("glucoseValueStatus")?.toInt()) {
                0 -> if (shown > 1000) serviceChanged() else if (shown < 40) 39 else if (shown > 400) 401 else shown.toInt()
                1 -> 401
                2 -> 39
                // Sensörün gösterilmesini istemediği ölçüm.
                else -> return@mapNotNull null
            }
            // Sonradan tamamlanan ölçümün kendi saati ayrıdır; kayıttan sonraki bir saat olamaz.
            val stored = local(event.textOf("pumpDateTime"))
            val measured = fields.numberOf("egvTimeStamp")?.toLong()?.takeIf { it > 0 }?.let { LocalDateTime.ofEpochSecond(PUMP_EPOCH + it, 0, ZoneOffset.UTC) }
            val at = measured?.takeIf { it <= stored.plusSeconds(CLOCK_TOLERANCE) } ?: stored
            GlucoseReading(at.atZone(zone).toInstant(), value, tandemTrend(fields.numberOf("rate")))
        })
}

/** Pompa sıfırlanınca kayıt numarası baştan başlar, grup artar. */
private fun order(event: JsonObject) =
    (event.numberOf("sequenceGroup") ?: 0.0) * 4_294_967_296.0 + (event.numberOf("sequenceNumber") ?: serviceChanged())

/** Dakikada mg/dL'nin on katı. Uçtaki değer (127) hesaplanamadı demektir. */
private fun tandemTrend(rate: Double?) = when {
    rate == null || rate !in -100.0..100.0 -> null
    rate >= 30 -> Trend.DOUBLE_UP
    rate >= 20 -> Trend.UP
    rate >= 10 -> Trend.SLIGHT_UP
    rate > -10 -> Trend.FLAT
    rate > -20 -> Trend.SLIGHT_DOWN
    rate > -30 -> Trend.DOWN
    else -> Trend.DOUBLE_DOWN
}
