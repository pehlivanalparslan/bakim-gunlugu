package org.bakimgunlugu.core

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

// Medtrum EasyFollow: takip uygulamasının kullandığı hizmet. Açık kaynaklı nightscout-easyview ve easyview-easyfollow
// ile aynı uç noktalar.

private const val MEDTRUM = "https://easyview.medtrum.eu/mobile/ajax"

/** Oturum çerezdedir. */
internal class MedtrumClient(private val login: AccountLogin, private val send: Transport) : SessionSource<String>(), FollowerSource {
    override fun signIn(): String {
        val body = form("apptype" to "Follow", "user_name" to login.email, "password" to login.password, "platform" to "google", "user_type" to "M")
        val reply = send.perform(HttpRequest("$MEDTRUM/login", formHeaders, body))
        if (reply.status == 401 || reply.status == 403) throw SourceException(SourceError.BAD_LOGIN)
        if (reply.status != 200) serviceChanged()
        if (json(reply.body).fields.textOf("res") == "ERR") throw SourceException(SourceError.BAD_LOGIN)
        return reply.headers.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }.flatMap { it.value }
            .joinToString("; ") { it.substringBefore(';') }.ifEmpty { serviceChanged() }
    }

    private fun get(cookie: String, path: String): JsonObject {
        val reply = send.perform(HttpRequest("$MEDTRUM/$path", mapOf("Accept" to "application/json", "Cookie" to cookie)))
        if (reply.status == 401 || reply.status == 403) throw Expired()
        if (reply.status != 200) serviceChanged()
        val body = json(reply.body).fields
        if (body.textOf("res") == "ERR") throw Expired()
        return body
    }

    private fun followed(cookie: String) = get(cookie, "logindata")["monitorlist"].let { it as? JsonArray }.orEmpty().map { it.fields }

    override fun people() = signedIn { cookie ->
        followed(cookie).map { person ->
            val id = person.textOf("username")?.ifEmpty { null } ?: serviceChanged()
            Person(id, listOf("alias", "real_name").firstNotNullOfOrNull { person.textOf(it)?.ifBlank { null } } ?: id)
        }
    }

    override fun readings(minutes: Int): List<GlucoseReading> = signedIn { cookie ->
        val person = followed(cookie).firstOrNull { it.textOf("username") == login.personId } ?: throw SourceException(SourceError.NO_PERSON)
        val latest = (person["sensor_status"] as? JsonObject)?.let {
            medtrumReading(it.numberOf("status") == 3.0, it.numberOf("glucose"), it.numberOf("updateTime"), it.numberOf("glucoseRate")?.toInt())
        }
        val now = Instant.now()
        val since = now.minusSeconds(minutes * 60L)
        val history = historyOrNone {
            val query = form("flag" to "sg", "st" to utc(since), "et" to utc(now.plusSeconds(60)), "user_name" to login.personId.orEmpty())
            // Oturum az önce kabul edildi; burada gelen hata geçmişle ilgilidir.
            val answer = try { get(cookie, "download?$query") } catch (e: Expired) { serviceChanged() }
            (answer["data"] ?: serviceChanged()).items.mapNotNull(::medtrumRecord)
        }
        withLatest(history, latest).filter { it.time >= since }
    }
}

private fun utc(time: Instant) = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC).format(time)

/** [kimlik, saat, akım, şeker, durum, yön]; durum C: normal, H: ısınıyor, XC: kalibrasyon istiyor. */
private fun medtrumRecord(record: JsonElement): GlucoseReading? {
    val fields = record.items.map { it as? JsonPrimitive ?: serviceChanged() }
    if (fields.size < 6) serviceChanged()
    return medtrumReading(fields[4].contentOrNull == "C", fields[3].doubleOrNull, fields[1].doubleOrNull, fields[5].doubleOrNull?.toInt())
}

/** Şeker mmol/L gelir ve sensör en çok 22,2 gösterir. Daha büyük sayı birimin değiştiğini gösterir; çevrilmez, reddedilir. */
private fun medtrumReading(normal: Boolean, mmol: Double?, time: Double?, rate: Int?): GlucoseReading? {
    if (!normal || mmol == 0.0) return null
    if (mmol == null || mmol !in 0.5..30.0) serviceChanged()
    val trend = when (rate) {
        0, 8 -> Trend.FLAT
        1 -> Trend.SLIGHT_UP
        2 -> Trend.UP
        3 -> Trend.DOUBLE_UP
        4 -> Trend.SLIGHT_DOWN
        5 -> Trend.DOWN
        6 -> Trend.DOUBLE_DOWN
        else -> null
    }
    return GlucoseReading(epoch(time), (mmol * 18).roundToInt().let { if (it < 40) 39 else if (it > 400) 401 else it }, trend)
}
