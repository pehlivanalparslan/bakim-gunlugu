package org.bakimgunlugu.core

import java.security.MessageDigest
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Glooko: Omnipod 5 ve birçok pompanın veri yüklediği hizmet. Uç noktalar ve alanlar açık kaynaklı nightscout-connect ve
// Nocturne'den öğrenildi; kod onlardan alınmadı. Uygulama kendini Glooko'nun uygulaması gibi tanıtmaz. Canlı değildir.

private const val FIRST_GUID = "00000000-0000-0000-0000-000000000000"
private const val PAGE = 500
private const val PAGES = 200
private val CLOCK_TOLERANCE = Duration.ofMinutes(5)
/** Veri seyrek değişir; hesap her ekran yenilemesinde sorulmaz. */
private val KEEP = Duration.ofMinutes(10)

internal class GlookoSession(val server: String, val cookie: String)

internal class GlookoClient(
    private val login: AccountLogin, private val send: Transport, private val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: () -> Instant = Instant::now,
) : SessionSource<GlookoSession>(), InsulinSource {
    private class Kept<T>(val value: T, val since: Instant, val at: Instant)
    /** until: en yeni kaydın bittiği an; kayıt yoksa null. */
    private class Records(val boluses: List<Bolus>, val basals: List<Basal>, val until: Instant?)

    private var insulin: Kept<Records>? = null
    private var glucose: Kept<List<GlucoseReading>>? = null

    /** Hesabın hangi bölgede olduğunu Glooko söyler; söylemezse Avrupa sayılır. */
    private fun server(): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(login.email.trim().lowercase().toByteArray()).joinToString("") { "%02x".format(it) }
        val reply = send.perform(HttpRequest("https://global.api.glooko.com/api/v2/users/region?emailHash=$hash", mapOf("Accept" to "application/json")))
        val base = decodeOrNull(JsonObject.serializer(), reply.body)?.takeIf { reply.status == 200 }?.let { (it["urls"] as? JsonObject)?.textOf("apiBase") }
        // Şifre yalnız bilinen sunuculara gider; yanıttaki adres olduğu gibi kullanılmaz.
        val region = Regex("https://(?:([a-z-]+)\\.)?(?:patient-)?api\\.glooko\\.com/?").matchEntire(base.orEmpty())?.groupValues?.get(1)
        return when (region) {
            "", "us" -> "https://api.glooko.com"
            "ca", "de-fr" -> "https://$region.api.glooko.com"
            else -> "https://eu.api.glooko.com"
        }
    }

    override fun signIn(): GlookoSession {
        val server = server()
        val user = JsonObject(mapOf("email" to JsonPrimitive(login.email), "password" to JsonPrimitive(login.password)))
        val headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        val reply = send.perform(HttpRequest("$server/api/v3/users/sign_in", headers, JsonObject(mapOf("user" to user)).toString()))
        when (reply.status) {
            in 200..299 -> {}
            401, 403, 422 -> throw SourceException(SourceError.BAD_LOGIN)
            423, 429 -> throw SourceException(SourceError.LOCKED)
            else -> serviceChanged()
        }
        val answer = json(reply.body).fields
        if (listOf("twoFaRequired", "two_fa_required", "twoFactorRequired").any { answer.textOf(it) == "true" }) throw SourceException(SourceError.ACTION_NEEDED)
        val cookie = reply.headers.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }.flatMap { it.value }
            .firstOrNull { it.startsWith("_logbook-web_session=") } ?: serviceChanged()
        return GlookoSession(server, cookie.substringBefore(';'))
    }

    /** [since] anından beri değişen bütün kayıtlar; sayfa eksik kalırsa hiçbiri döndürülmez. */
    private fun feed(session: GlookoSession, path: String, name: String, since: Instant): List<JsonObject> {
        // Sunucunun saati duvar saatiyle karşılaştırıp karşılaştırmadığı bilinmiyor; bir gün pay bırakılır.
        var at = since.minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString()
        var guid = FIRST_GUID
        val rows = LinkedHashMap<String, JsonObject>()
        repeat(PAGES) {
            val query = form("lastUpdatedAt" to at, "lastGuid" to guid, "limit" to "$PAGE", "sendSoftDeleted" to "false", "allDevicesFlag" to "true")
            val reply = send.perform(HttpRequest("${session.server}/api/v2/$path?$query", mapOf("Accept" to "application/json", "Cookie" to session.cookie)))
            if (reply.status == 401) throw Expired()
            if (reply.status != 200) serviceChanged()
            val page = json(reply.body).fields
            val batch = (page[name] ?: serviceChanged()).items.map { it.fields }
            batch.forEach { rows[it.textOf("guid") ?: it.toString()] = it }
            val last = page.textOf("lastPage")
            if (last == "true" || last == null && batch.size < PAGE) return rows.values.filter { it.textOf("softDeleted") != "true" }
            val next = (page.textOf("lastUpdatedAt") ?: serviceChanged()) to (page.textOf("lastGuid") ?: serviceChanged())
            if (next == at to guid) serviceChanged()
            at = next.first
            guid = next.second
        }
        serviceChanged()
    }

    private fun <T> kept(old: Kept<T>?, since: Instant, read: (GlookoSession) -> T): Kept<T> {
        val now = clock()
        if (old != null && old.since <= since && Duration.between(old.at, now) in Duration.ZERO..KEEP) return old
        return Kept(signedIn(read), since, now)
    }

    @Synchronized
    override fun readings(minutes: Int): List<GlucoseReading> {
        val since = clock().minusSeconds(minutes * 60L)
        return kept(glucose, since) { session ->
            inOrder(feed(session, "cgm/egvs", "egvs", since).filter { it.textOf("calculated") != "true" }.map { row ->
                // Değer her zaman mg/dL'nin yüz katıdır.
                val value = row.numberOf("glucoseValue")?.div(100)?.takeIf { it in 1.0..1000.0 } ?: serviceChanged()
                val arrow = row.textOf("trendArrow")?.replace(Regex("[ _-]"), "")
                GlucoseReading(time(row, "displayTime"), value.roundToInt().let { if (it < 40) 39 else if (it > 400) 401 else it },
                    Trend.entries.firstOrNull { it.wireName.equals(arrow, ignoreCase = true) })
            })
        }.also { glucose = it }.value.filter { it.time >= since }
    }

    @Synchronized
    override fun insulin(from: Instant, to: Instant): InsulinLog {
        val records = kept(insulin, from) { read(it, from) }.also { insulin = it }.value
        return InsulinLog(
            records.boluses.filter { it.time >= from && it.time < to }, records.basals.filter { it.start < to && (it.end ?: it.start) >= from },
            incomplete = false, from, minOf(to, records.until ?: from),
        )
    }

    private fun read(session: GlookoSession, since: Instant): Records {
        fun rows(path: String, name: String) = feed(session, "pumps/$path", name, since)
        val extended = rows("extended_boluses", "extendedBoluses")
        val shared = extended.mapNotNull { it.textOf("guid") }.toSet()
        // Yayma bolus iki listede de bulunabilir. Kalemle yapılan hızlı insülin ayrı listededir.
        val plain = rows("normal_boluses", "normalBoluses").filter { it.textOf("guid") !in shared } + rows("injection_boluses", "injectionBoluses")
        val boluses = (plain.mapNotNull { bolus(it, false) } + extended.mapNotNull { bolus(it, true) }).sortedByDescending { it.time }
        val basals = layered(listOf(
            rows("suspend_basals", "suspendBasals").map { basal(it, "durdurma", suspended = true) },
            rows("temporary_basals", "temporaryBasals").map { basal(it, "gecici") },
            rows("scheduled_basals", "scheduledBasals").map { basal(it, "programli") },
        ))
        val newest = (boluses.map { it.time } + basals.map { it.end ?: it.start }).maxOrNull()
        return Records(boluses, basals.sortedByDescending { it.start }, newest?.let { minOf(it, clock()) })
    }

    private fun units(row: JsonObject, name: String) = row.numberOf(name)?.takeIf { it >= 0 }

    /** Yalnız karbonhidrat yazılmış kayıt doz değildir. */
    private fun bolus(row: JsonObject, extended: Boolean): Bolus? {
        val given = units(row, "insulinDelivered") ?: units(row, "deliveredUnits")
        val asked = units(row, "programmedUnits")?.takeIf { it > 0 }
        if (given == 0.0 && asked == null) return null
        val time = time(row)
        return Bolus(id(row, time), time, given, asked, automatic = false, extended, enteredBy = null)
    }

    private fun basal(row: JsonObject, kind: String, suspended: Boolean = false): Basal {
        val start = time(row)
        val seconds = row.numberOf("duration")?.takeIf { it > 0 }
        val rate = if (suspended) BasalRate.Suspended else units(row, "rate")?.let(BasalRate::UnitsPerHour) ?: BasalRate.Unknown
        return Basal("$kind-${id(row, start)}", start, seconds?.let { start.plusSeconds(it.toLong()) }, rate)
    }

    private fun id(row: JsonObject, time: Instant) = row.textOf("guid") ?: time.toString()

    /**
     * Cihazın duvar saati, sonunda Z yazsa da UTC değildir. Yüklendiği andan sonraya yazılmış kayıt, cihazın saatinin ileri
     * olduğunu gösterir; eski doz yeni görüneceği için hiçbiri kullanılmaz.
     */
    private fun time(row: JsonObject, name: String = "pumpTimestamp"): Instant {
        val time = moment(row.textOf(name)?.ifEmpty { null } ?: row.textOf("timestamp"), zone)
        val uploaded = row.textOf("syncTimestamp")?.let { moment(it, ZoneId.of("UTC")) } ?: clock()
        // Eski kayıtta saat, yolculuk veya yaz saatiyle de kaymış olabilir; yalnız son günün kaydına bakılır.
        val recent = Duration.between(time, clock()) < Duration.ofDays(1)
        if (recent && Duration.between(minOf(uploaded, clock()), time) > CLOCK_TOLERANCE) throw SourceException(SourceError.PUMP_CLOCK)
        return time
    }
}

private fun moment(text: String?, zone: ZoneId): Instant = try {
    if (Regex(".*[+-]\\d\\d:?\\d\\d").matches(text.orEmpty())) OffsetDateTime.parse(text).toInstant()
    else LocalDateTime.parse(text.orEmpty().removeSuffix("Z")).atZone(zone).toInstant()
} catch (e: DateTimeException) { serviceChanged() }

/** Aynı anda iki bazal uygulanmaz: durdurma ötekileri, geçici bazal programlı bazalı keser. Katmanlar önceliklidir. */
internal fun layered(layers: List<List<Basal>>): List<Basal> {
    var above = emptyList<Basal>()
    for (layer in layers) {
        val cuts = above.filter { it.end != null }.sortedBy { it.start }
        val left = mutableListOf<Basal>()
        var first = 0
        for (basal in layer.sortedBy { it.start }) {
            val end = basal.end
            if (end == null) {
                left += basal
                continue
            }
            while (first < cuts.size && cuts[first].end!! <= basal.start) first++
            var start = basal.start
            var part = 0
            fun keep(until: Instant) {
                if (start < until) left += basal.copy(id = if (part == 0) basal.id else "${basal.id}#$part", start = start, end = until).also { part++ }
            }
            for (i in first until cuts.size) {
                if (cuts[i].start >= end) break
                keep(cuts[i].start)
                start = maxOf(start, cuts[i].end!!)
            }
            keep(end)
        }
        above = above + left
    }
    return above
}
