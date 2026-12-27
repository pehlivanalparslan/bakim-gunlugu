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
import kotlin.math.abs
import kotlin.math.roundToLong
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
/** Bolusun verilişi (280) ve bazal hızı (279); yazmayan pompada bolus sonu (20, 21) ve hız değişikliği (3) kullanılır. */
private val INSULIN_EVENTS = listOf(280, 279, 20, 21, 3)
private const val CLOCK_TOLERANCE = 5 * 60L
/** Ekran dakikada bir sorar; veri saatte bir değiştiği için site en çok 10 dakikada bir okunur. */
private val KEEP = Duration.ofMinutes(10)
/** Site bir istekte en çok dört haftayı verir. */
private const val PAGE_DAYS = 28L

internal class TandemSession(val token: String, val pumperId: String)

internal class TandemClient(
    private val login: AccountLogin, private val send: Transport, private val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: () -> Instant = Instant::now,
) : SessionSource<TandemSession>(), InsulinSource {
    private class Kept(val records: TandemInsulin, val since: Instant, val at: Instant)

    private var insulin: Kept? = null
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

    @Synchronized
    override fun readings(minutes: Int): List<GlucoseReading> {
        val now = clock()
        if (minutes > answeredFor || Duration.between(answeredAt, now) !in Duration.ZERO..KEEP) {
            answer = read(minutes)
            answeredFor = minutes
            answeredAt = now
        }
        return answer.filter { it.time >= now.minusSeconds(minutes * 60L) }
    }

    @Synchronized
    override fun insulin(from: Instant, to: Instant): InsulinLog {
        val now = clock()
        val kept = insulin?.takeIf { it.since <= from && Duration.between(it.at, now) in Duration.ZERO..KEEP }
            ?: Kept(signedIn { readInsulin(it, from) }, from, now).also { insulin = it }
        return kept.records.log(from, to)
    }

    private fun read(minutes: Int): List<GlucoseReading> = signedIn { session ->
        val pump = pumps(session).firstOrNull() ?: return@signedIn emptyList()
        checkClock(pump)
        tandemReadings(logs(session, pump, clock().minusSeconds(minutes * 60L), CGM_EVENTS), zone)
    }

    private fun readInsulin(session: TandemSession, from: Instant): TandemInsulin {
        val pumps = pumps(session)
        val pump = pumps.firstOrNull() ?: return TandemInsulin(emptyList(), emptyList(), null)
        val uploaded = checkClock(pump)
        val until = minOf(newest(pump), uploaded, clock())
        // Gece yarısını aşan bolusun ve süren bazalın başı da okunur; yoksa aynı doz iki güne iki ayrı saatle yazılırdı.
        val records = tandemInsulin(logs(session, pump, from.minus(Duration.ofDays(1)), INSULIN_EVENTS), zone, until)
        // Değiştirilen pompanın dozları burada yoktur; o günler eksik sayılır.
        return records.copy(otherPumpUntil = pumps.getOrNull(1)?.let(::newest))
    }

    /** En son veri yükleyen başta; eski pompa da hesapta kalır. */
    private fun pumps(session: TandemSession) = (get(session, "pumper/${session.pumperId}")["pumps"] ?: serviceChanged()).items.map { it.fields }
        .filter { it.textOf("maxDateOfEvents") != null }.sortedByDescending { local(it.textOf("maxDateOfEvents")) }

    private fun newest(pump: JsonObject): Instant = local(pump.textOf("maxDateOfEvents")).atZone(zone).toInstant()

    private fun logs(session: TandemSession, pump: JsonObject, since: Instant, codes: List<Int>): TandemLogs {
        val id = pump.textOf("assignmentId")?.takeIf(::isUuid) ?: serviceChanged()
        val today = day(clock())
        val answers = generateSequence(day(since)) { it.plusDays(PAGE_DAYS) }.takeWhile { it <= today }.map { first ->
            val query = form(
                "pumperId" to session.pumperId, "startDate" to "${first}T00:00:00Z",
                "endDate" to "${minOf(first.plusDays(PAGE_DAYS - 1), today)}T23:59:59Z", "eventCodes" to codes.joinToString(","),
            )
            get(session, "pump-logs/$id?$query")
        }.toList()
        return TandemLogs(answers, codes)
    }

    private fun day(time: Instant): LocalDate = time.atZone(zone).toLocalDate()

    /**
     * Pompa saati dilimsiz yazar. İleri olan bir pompa saati, bir saatlik ölçümü yeni gösterir; bu yüzden pompanın son
     * kaydı yükleme anından sonraysa hiçbir değer gösterilmez. Geri olan saat ölçümü eski gösterir, bu güvenli yöndür.
     */
    private fun checkClock(pump: JsonObject): Instant {
        val uploaded = try { OffsetDateTime.parse(pump.textOf("lastUploadDate").orEmpty()).toInstant() } catch (e: DateTimeException) { serviceChanged() }
        if (Duration.between(uploaded, newest(pump)).seconds > CLOCK_TOLERANCE) throw SourceException(SourceError.PUMP_CLOCK)
        return uploaded
    }
}

private fun local(text: String?): LocalDateTime =
    try { LocalDateTime.parse(text?.removeSuffix("Z").orEmpty()) } catch (e: DateTimeException) { serviceChanged() }

/** Pompanın kayıtları, pompanın yazdığı sırayla. */
internal class TandemLogs(answers: List<JsonObject>, codes: List<Int>) {
    /** Saati bilinen kayıtlar. */
    val events: List<JsonObject>
    /** Pompanın saati sonradan değiştirildiği için ne zaman olduğu bilinemeyen kayıtlar. */
    val undated: List<JsonObject>

    init {
        // Saatin birkaç dakikalık düzeltilmesi sayılmaz. Tarih değişikliğinde bu iki alan yoktur.
        val changed = answers.flatMap { (it["clockChanges"] as? JsonArray).orEmpty() }.map { it.fields }.filter { change ->
            val fields = (change["eventProperties"] as? JsonObject) ?: change
            val before = fields.numberOf("timePrior")
            val after = fields.numberOf("timeAfter")
            before == null || after == null || abs(after - before) > CLOCK_TOLERANCE * 1000
        }.maxOfOrNull(::order) ?: -1.0
        val all = answers.flatMap { (it["events"] ?: serviceChanged()).items }.map { it.fields }
            .filter { it.numberOf("eventCode")?.toInt() in codes }.distinctBy(::order).sortedBy(::order)
        undated = all.filter { order(it) <= changed }
        events = all.drop(undated.size)
    }
}

internal data class TandemInsulin(
    val boluses: List<Bolus>, val basals: List<Basal>,
    /** Kayıtların geldiği son an; pompa hiç veri yüklemediyse null. */
    val until: Instant?,
    /** Saati bilinemeyen dozların yazdığı saatler. */
    val undated: List<Instant> = emptyList(),
    /** Hesaptaki önceki pompanın son kaydı. */
    val otherPumpUntil: Instant? = null,
) {
    fun log(from: Instant, to: Instant) = InsulinLog(
        boluses.filter { it.time >= from && it.time < to }, basals.filter { it.start < to && (it.end ?: it.start) >= from },
        incomplete = otherPumpUntil != null && otherPumpUntil > from ||
            undated.any { it > from.minus(Duration.ofDays(1)) && it < to.plus(Duration.ofDays(1)) },
        from, minOf(to, until ?: from),
    )
}

internal fun tandemInsulin(logs: TandemLogs, zone: ZoneId, until: Instant): TandemInsulin {
    fun JsonObject.code() = numberOf("eventCode")?.toInt()
    fun JsonObject.about() = (this["eventProperties"] ?: serviceChanged()).fields
    fun JsonObject.at() = local(textOf("pumpDateTime")).atZone(zone).toInstant()
    // 65535 "yazılmadı" demektir.
    fun JsonObject.thousandths(name: String) = numberOf(name)?.takeIf { it >= 0 && it < 65_535 }?.let { it / 1000 }
    fun JsonObject.units(name: String) = numberOf(name)?.takeIf { it >= 0 }?.let { (it * 1000).roundToLong() / 1000.0 }
    // Bolus numarası pompa sıfırlanınca baştan başlar.
    fun JsonObject.bolusId() = "bolus-${numberOf("sequenceGroup")?.toLong() ?: 0}-${about().numberOf("bolusId")?.toLong() ?: serviceChanged()}"

    val delivered = logs.events.filter { it.code() == 280 }.groupBy { it.bolusId() }
    val boluses = delivered.map { (id, events) ->
        val last = events.last().about()
        val now = last.thousandths("requestedNow")
        val later = last.thousandths("requestedLater")
        Bolus(
            id, events.first().at(),
            // Bitmemiş bolusun ne kadarının verileceği bilinmez.
            units = if (last.numberOf("bolusDeliveryStatus") == 0.0) last.thousandths("deliveredTotal") else null,
            requested = if (now == null && later == null) null else (now ?: 0.0) + (later ?: 0.0),
            automatic = last.numberOf("bolusSource") == 7.0, extended = (later ?: 0.0) > 0, enteredBy = null,
        )
    } + logs.events.filter { (it.code() == 20 || it.code() == 21) && it.bolusId() !in delivered }.map {
        val fields = it.about()
        val extended = it.code() == 21
        Bolus(
            it.bolusId() + if (extended) "-yayma" else "", it.at(), fields.units("insulinDelivered"), fields.units("insulinRequested"),
            automatic = false, extended = extended, enteredBy = null,
        )
    }

    val rates = logs.events.filter { it.code() == 279 }.ifEmpty { logs.events.filter { it.code() == 3 } }
    val basals = rates.mapIndexedNotNull { i, event ->
        val fields = event.about()
        val start = event.at()
        // Hız bir sonraki kayda kadar sürer; sonuncusunun bittiği yer bilinmez, yalnız kayıtların geldiği ana kadar yazılır.
        val end = rates.getOrNull(i + 1)?.at() ?: until
        if (end <= start) return@mapIndexedNotNull null
        val rate = if (event.code() == 3) fields.units("commandedBasalRate") else fields.thousandths("commandedRate")
        Basal(
            "bazal-${order(event).toLong()}", start, end,
            if (fields.numberOf("commandedRateSource") == 0.0) BasalRate.Suspended else rate?.let(BasalRate::UnitsPerHour) ?: BasalRate.Unknown,
        )
    }
    return TandemInsulin(boluses.sortedByDescending { it.time }, basals.sortedByDescending { it.start }, until, logs.undated.map { it.at() })
}

internal fun tandemReadings(logs: TandemLogs, zone: ZoneId): List<GlucoseReading> =
    inOrder(logs.events.mapNotNull { event ->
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
