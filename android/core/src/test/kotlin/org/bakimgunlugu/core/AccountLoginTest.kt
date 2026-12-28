package org.bakimgunlugu.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject

/** Uydurma yanıtlar; biçimleri açık kaynaklı projelerden alındı, gerçek bir hesapla denenmedi. */
private class Server(vararg replies: HttpReply) : Transport {
    val requests = mutableListOf<HttpRequest>()
    private val replies = replies.toMutableList()
    override fun invoke(request: HttpRequest): HttpReply {
        requests += request
        return replies.removeFirstOrNull() ?: throw IOException("bağlantı yok")
    }
}

private fun ok(body: String, vararg headers: Pair<String, String>) = reply(200, body, *headers)
private fun reply(status: Int, body: String, vararg headers: Pair<String, String>) =
    HttpReply(body, status, headers.groupBy({ it.first }, { it.second }))

private fun login(vendor: Vendor, personId: String? = null, us: Boolean = false) =
    AccountLogin(vendor, "ornek@example.com", "gizli+&ş", us, personId?.let { "Ada" }, personId)
private fun request(vendor: Vendor) = SourceDraft.Request.People(vendor, "ornek@example.com", "gizli+&ş", false)

private val now = Instant.ofEpochSecond(Instant.now().epochSecond)
private fun ago(minutes: Long) = now.minusSeconds(minutes * 60)
private fun stamp(time: Instant) = time.atZone(ZoneOffset.UTC).toLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))

class AccountLoginTest {
    // Eversense

    private val token = ok("""{"access_token":"anahtar","expires_in":43199}""")
    private fun followed(value: Int, time: Instant = ago(1), trend: Int = 4) =
        ok("""[{"UserID":7,"UserName":"ada@example.com","firstName":"Ada","lastName":"Örnek","CurrentGlucose":$value,"GlucoseTrend":$trend,"CGTime":"${stamp(time)}"}]""")
    private fun event(value: Any, minutes: Long, type: Int = 1) = """{"EventTypeID":$type,"Value":$value,"EventDate":"${stamp(ago(minutes))}"}"""

    @Test fun `Eversense kişiyi bulur ve ölçümü okur`() {
        val person = findPeople(request(Vendor.EVERSENSE), Server(token, followed(120))).single()
        assertEquals(login(Vendor.EVERSENSE, "7").copy(person = "Ada Örnek"), person)
        assertFalse("gizli" in person.toString())

        val server = Server(token, followed(120), ok("[${event(118, 6)},${event("119.6", 1)},${event(90, 11, type = 2)},${event(65535, 16)},${event(30, 21)},${event(450, 26)}]"))
        val readings = EversenseClient(login(Vendor.EVERSENSE, "7"), server).readings(1440)
        assertEquals(listOf(401, 39, 118, 120), readings.map { it.mgdl })
        assertEquals(listOf(null, null, null, Trend.SLIGHT_UP), readings.map { it.trend })
        assertEquals(ago(1), readings.last().time)
        assertEquals("https://ousiamapialpha.eversensedms.com/connect/token", server.requests[0].url)
        assertTrue("password=gizli%2B%26%C5%9F" in server.requests[0].body!!)
        assertTrue(server.requests[2].url.startsWith("https://ousalphaapiservices.eversensedms.com/api/care/GetFollowingUserSensorGlucose?UserID=7&startDate="))
        assertTrue(server.requests.drop(1).all { it.headers["Authorization"] == "Bearer anahtar" })

        val us = Server(token, followed(120), ok("[]"))
        EversenseClient(login(Vendor.EVERSENSE, "7", us = true), us).readings(60)
        assertEquals(listOf("usiamapi.eversensedms.com", "usapialpha.eversensedms.com"), us.requests.take(2).map { it.url.split('/')[2] })
    }

    @Test fun `Eversense belirsiz değeri göstermez`() {
        fun read(vararg replies: HttpReply) = EversenseClient(login(Vendor.EVERSENSE, "7"), Server(token, *replies)).readings(1440)
        listOf(0, 65535).forEach { assertEquals(emptyList(), read(followed(it), ok("[]"))) }
        assertSourceError(SourceError.SERVICE_CHANGED) { read(followed(1200), ok("[]")) }
        // 6 ve 7'nin yönü bölgeye göre ters olabilir.
        listOf(0, 6, 7).forEach { assertNull(read(followed(120, trend = it), ok("[]")).single().trend) }
        // Geçmiş bozuksa son ölçüm yine görünür; internet yoksa hata verilir.
        assertEquals(listOf(120), read(followed(120), ok("<html>")).map { it.mgdl })
        assertSourceError(SourceError.OFFLINE) { read(followed(120)) }
        assertSourceError(SourceError.NO_PERSON) { read(ok("[]")) }
    }

    @Test fun `Eversense giriş hataları ve oturum`() {
        listOf(
            reply(400, """{"error":"invalid_grant"}""") to SourceError.BAD_LOGIN,
            reply(400, """{"error":"invalid_grant","error_code":5005}""") to SourceError.LOCKED,
            reply(400, """{"error":"invalid_client"}""") to SourceError.SERVICE_CHANGED,
            reply(503, "") to SourceError.SERVICE_CHANGED,
        ).forEach { (answer, expected) ->
            val server = Server(answer, token)
            assertSourceError(expected) { findPeople(request(Vendor.EVERSENSE), server) }
            assertEquals(1, server.requests.size)
        }
        assertSourceError(SourceError.NO_PERSON) { findPeople(request(Vendor.EVERSENSE), Server(token, ok("[]"))) }

        val expired = reply(401, "")
        val renewed = Server(token, expired, token, followed(120), ok("[]"), followed(121), ok("[]"))
        val client = EversenseClient(login(Vendor.EVERSENSE, "7"), renewed)
        assertEquals(listOf(120, 121), List(2) { client.readings(60).single().mgdl })
        val looping = Server(token, expired, token, expired, token)
        assertSourceError(SourceError.SERVICE_CHANGED) { EversenseClient(login(Vendor.EVERSENSE, "7"), looping).readings(60) }
        assertEquals(4, looping.requests.size)
    }

    // Medtrum

    private val cookie = ok("""{"res":"OK","uid":1}""", "Set-Cookie" to "JSESSIONID=abc; Path=/; HttpOnly", "Set-Cookie" to "b=2")
    private fun status(glucose: Any, status: Int = 3, rate: Int = 5) =
        ok("""{"res":"OK","monitorlist":[{"username":"ada","alias":"","real_name":"Ada Örnek","sensor_status":{"glucose":$glucose,"glucoseRate":$rate,"status":$status,"updateTime":${ago(1).epochSecond}}}]}""")
    private fun record(minutes: Long, glucose: Any, status: String = "C") = """["1-2-3-4",${ago(minutes).epochSecond}.0,1.5,$glucose,"$status",0]"""

    @Test fun `Medtrum mmol değerini çevirir`() {
        assertEquals(login(Vendor.MEDTRUM, "ada").copy(person = "Ada Örnek"), findPeople(request(Vendor.MEDTRUM), Server(cookie, status(6.2))).single())

        val history = ok("""{"res":"OK","data":[${record(11, 10)},${record(6, 6.5)},${record(16, 5, "H")},${record(21, 5, "XC")},${record(26, 0)},${record(31, 2.0)},${record(36, 22.4)},${record(1, 6.2)}]}""")
        val server = Server(cookie, status(6.2), history)
        val readings = MedtrumClient(login(Vendor.MEDTRUM, "ada"), server).readings(1440)
        assertEquals(listOf(401, 39, 180, 117, 112), readings.map { it.mgdl })
        assertEquals(Trend.DOWN, readings.last().trend)
        assertEquals("JSESSIONID=abc; b=2", server.requests[1].headers["Cookie"])
        assertEquals("https://easyview.medtrum.eu/mobile/ajax/login", server.requests[0].url)
        assertTrue(server.requests[2].url.startsWith("https://easyview.medtrum.eu/mobile/ajax/download?flag=sg&st="))
        assertTrue(server.requests[2].url.endsWith("&user_name=ada"))
    }

    @Test fun `Medtrum birimi belirsiz değeri göstermez`() {
        val history = ok("""{"res":"OK","data":[]}""")
        fun read(vararg replies: HttpReply) = MedtrumClient(login(Vendor.MEDTRUM, "ada"), Server(cookie, *replies)).readings(1440)
        // 112 mg/dL'yi mmol sanıp 2016 yapmaz.
        assertSourceError(SourceError.SERVICE_CHANGED) { read(status(112), history) }
        assertEquals(listOf(112), read(status(6.2), ok("""{"res":"OK","data":[${record(6, 112)}]}""")).map { it.mgdl })
        assertEquals(listOf(112), read(status(6.2), ok("""{"res":"ERR"}""")).map { it.mgdl })
        // Isınan veya kalibrasyon bekleyen sensör.
        listOf(2, 10).forEach { assertEquals(emptyList(), read(status(6.2, status = it), history)) }
    }

    @Test fun `Medtrum giriş ve oturum`() {
        val refused = Server(ok("""{"res":"ERR","msg":"x"}"""), cookie)
        assertSourceError(SourceError.BAD_LOGIN) { findPeople(request(Vendor.MEDTRUM), refused) }
        assertEquals(1, refused.requests.size)
        assertSourceError(SourceError.SERVICE_CHANGED) { findPeople(request(Vendor.MEDTRUM), Server(ok("""{"res":"OK"}"""))) }
        assertSourceError(SourceError.NO_PERSON) { findPeople(request(Vendor.MEDTRUM), Server(cookie, ok("""{"res":"OK","monitorlist":[]}"""))) }
        val renewed = Server(cookie, ok("""{"res":"ERR"}"""), cookie, status(6.2), ok("""{"res":"OK","data":[]}"""))
        assertEquals(1, MedtrumClient(login(Vendor.MEDTRUM, "ada"), renewed).readings(60).size)
    }

    // twiist

    private val signedIn = ok("""{"AuthenticationResult":{"AccessToken":"anahtar","ExpiresIn":3600},"ChallengeParameters":{}}""")
    private val ada = "1111aaaa-1111-1111-1111-111111111111"

    private fun blob(vararg records: Pair<Instant, Long>, extra: Int = 0): String {
        val buffer = ByteBuffer.allocate(records.size * 8 + extra).order(ByteOrder.LITTLE_ENDIAN)
        records.forEach { (time, value) -> buffer.putInt((time.epochSecond - PUMP_EPOCH).toInt()).putInt(value.toInt()) }
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use { it.write(buffer.array()) }
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }
    private fun packet(data: String, summary: String = "{}") = """{"status":{"glucoseHistory":{"data":"$data"},"summary":$summary}}"""
    private fun parse(data: String, summary: String = "{}") = twiistReadings(sourceJson.decodeFromString(JsonObject.serializer(), packet(data, summary)))

    @Test fun `twiist sıkıştırılmış geçmişi okur`() {
        val overview = ok("""[{"pwdId":"${ada.uppercase()}","pwdNickname":"Ada"}]""")
        assertEquals(login(Vendor.TWIIST, ada), findPeople(request(Vendor.TWIIST), Server(signedIn, overview)).single())

        val data = blob(ago(1) to 12_345, ago(6) to 3_900, ago(11) to 0, ago(16) to 40_100, ago(3000) to 9_000)
        val server = Server(signedIn, ok(packet(data, """{"lastGlucoseTrend":"FORTY_FIVE_DOWN","lastGlucoseDate":"${ago(1)}"}""")))
        val readings = TwiistClient(login(Vendor.TWIIST, ada), server).readings(1440)
        assertEquals(listOf(401, 39, 123), readings.map { it.mgdl })
        assertEquals(listOf(null, null, Trend.SLIGHT_DOWN), readings.map { it.trend })
        assertEquals(ago(1), readings.last().time)
        assertEquals("https://follower-service.mytwiistportal.com/pwd/$ada/package", server.requests[1].url)
        assertTrue("\"PASSWORD\":\"gizli+&ş\"" in server.requests[0].body!!)
    }

    @Test fun `twiist bilinen kayıt`() {
        // Python'un zlib ve struct modülleriyle üretildi: 2025-12-23 14:00 UTC, 112,00 mg/dL.
        val reading = parse("eyB7UfGANgMDAA==", """{"lastGlucoseTrend":"Flat"}""").single()
        assertEquals(GlucoseReading(Instant.ofEpochSecond(1_766_498_400), 112, Trend.FLAT), reading)
    }

    @Test fun `twiist bozuk veriyi ve belirsiz yönü göstermez`() {
        listOf("%%%", "AAAA", blob(ago(1) to 10_000, extra = 4), blob(ago(1) to 620), blob(ago(1) to 200_000)).forEach {
            assertSourceError(SourceError.SERVICE_CHANGED) { parse(it) }
        }
        assertEquals(emptyList(), parse(""))
        val data = blob(ago(1) to 10_000)
        fun trend(name: String, at: String) = parse(data, """{"lastGlucoseTrend":"$name","lastGlucoseDate":"$at"}""").single().trend
        assertEquals(Trend.UP, trend("SingleUp", stamp(ago(1))))
        assertEquals(Trend.UP, trend("UP", "${ago(1)}"))
        listOf("UP" to "${ago(6)}", "UP" to "dün", "?" to "${ago(1)}").forEach { (name, at) -> assertNull(trend(name, at)) }
    }

    @Test fun `twiist giriş hataları`() {
        listOf(
            reply(400, """{"__type":"com.amazon#NotAuthorizedException","message":"Incorrect username or password."}""") to SourceError.BAD_LOGIN,
            reply(400, """{"__type":"NotAuthorizedException","message":"Password attempts exceeded"}""") to SourceError.LOCKED,
            reply(400, """{"__type":"UserNotFoundException"}""") to SourceError.BAD_LOGIN,
            reply(400, """{"__type":"PasswordResetRequiredException"}""") to SourceError.ACTION_NEEDED,
            reply(400, """{"__type":"ResourceNotFoundException"}""") to SourceError.SERVICE_CHANGED,
            ok("""{"ChallengeName":"NEW_PASSWORD_REQUIRED"}""") to SourceError.ACTION_NEEDED,
        ).forEach { (answer, expected) -> assertSourceError(expected) { findPeople(request(Vendor.TWIIST), Server(answer)) } }
        assertSourceError(SourceError.SERVICE_CHANGED) { findPeople(request(Vendor.TWIIST), Server(signedIn, ok("""[{"pwdId":"../x"}]"""))) }
    }

    // Tandem

    private val istanbul = ZoneId.of("Europe/Istanbul")
    /** 2025-12-23 17:00, İstanbul. */
    private val pumpNow = Instant.ofEpochSecond(1_766_498_400)
    private val claims = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"pumperId":"p-1"}""".toByteArray())
    private val tandemSignIn = arrayOf(
        ok("<html>", "Set-Cookie" to "a=1; Domain=.tandemdiabetes.com; Path=/; Secure"),
        ok("""{"status":"SUCCESS"}""", "Set-Cookie" to "oturum=2; Path=/; Secure"),
        reply(302, "", "Location" to "/accounts/api/ara"),
        reply(302, "", "location" to "https://source.eu.tandemdiabetes.com/authorize/callback?code=k%2Bod&state=x"),
        ok("""{"access_token":"anahtar","id_token":"x.$claims.y","expires_in":3600}"""),
    )
    private fun pumps(newest: String = "2025-12-23T16:40:00", uploaded: String = "\"2025-12-23T13:41:00Z\"") = ok(
        """{"pumps":[{"assignmentId":"${ada.replace('a', 'b')}","maxDateOfEvents":"2024-01-01T10:00:00","lastUploadDate":"2024-01-01T07:00:00Z"},
            {"assignmentId":"$ada","maxDateOfEvents":"$newest","lastUploadDate":$uploaded}]}""",
    )
    private fun cgm(sequence: Int, local: String, value: Int, status: Int = 0, rate: Int = 0, code: Int = 399, seconds: Long = 0) =
        """{"eventCode":$code,"sequenceGroup":0,"sequenceNumber":"$sequence","pumpDateTime":"$local",
            "eventProperties":{"glucoseValueStatus":$status,"currentGlucoseDisplayValue":$value,"egvTimeStamp":$seconds,"rate":$rate}}"""
    private fun logs(vararg events: String, changes: String = "") = """{"events":[${events.joinToString(",")}],"clockChanges":[$changes]}"""
    private fun parseLogs(text: String) = tandemReadings(TandemLogs(listOf(sourceJson.decodeFromString(JsonObject.serializer(), text)), listOf(256, 372, 399, 480)), istanbul)

    private var clock = pumpNow
    private fun tandem(server: Server) = TandemClient(login(Vendor.TANDEM), server, istanbul) { clock }

    @Test fun `Tandem giriş yapıp son yüklenen ölçümleri okur`() {
        val body = logs(cgm(1, "2025-12-23T16:35:00", 110), cgm(2, "2025-12-23T16:40:00", 121, rate = 12), cgm(3, "2025-12-22T10:00:00", 90))
        val server = Server(*tandemSignIn, pumps(), ok(body), pumps(), ok(body))
        val client = tandem(server)
        val readings = client.readings(1440)
        assertEquals(listOf(110, 121), readings.map { it.mgdl })
        assertEquals(Trend.SLIGHT_UP, readings.last().trend)
        assertEquals(Instant.parse("2025-12-23T13:40:00Z"), readings.last().time)
        // Yirmi dakikalık ölçüm güncel gösterilmez.
        assertTrue(readings.last().isStale(clock))

        assertEquals("a=1", server.requests[1].headers["Cookie"])
        assertEquals(setOf("a=1", "oturum=2"), server.requests[3].headers["Cookie"]!!.split("; ").toSet())
        assertEquals("https://tdcservices.eu.tandemdiabetes.com/accounts/api/ara", server.requests[3].url)
        assertTrue(server.requests.take(5).none { it.follow })
        assertTrue("&code=k%2Bod&" in server.requests[4].body!!)
        assertEquals("https://source.eu.tandemdiabetes.com/api/reports/bff/pumper/p-1", server.requests[5].url)
        assertEquals(
            "https://source.eu.tandemdiabetes.com/api/reports/bff/pump-logs/$ada?pumperId=p-1&startDate=2025-12-22T00%3A00%3A00Z".replace("%3A", ":"),
            server.requests[6].url.substringBefore("&endDate").replace("%3A", ":"),
        )

        // Site her dakika okunmaz.
        clock = pumpNow.plusSeconds(300)
        assertEquals(readings, client.readings(1440))
        assertEquals(7, server.requests.size)
        clock = pumpNow.plusSeconds(601)
        client.readings(1440)
        assertEquals(9, server.requests.size)
    }

    @Test fun `Tandem saati belirsiz ölçümü göstermez`() {
        fun read(pumps: HttpReply) = tandem(Server(*tandemSignIn, pumps, ok(logs()))).readings(1440)
        assertEquals(emptyList(), read(pumps()))
        // Pompanın saati 20 dakika ileri: eski ölçüm yeni görünürdü.
        assertSourceError(SourceError.PUMP_CLOCK) { read(pumps(newest = "2025-12-23T17:01:00")) }
        assertSourceError(SourceError.SERVICE_CHANGED) { read(pumps(uploaded = "null")) }
        assertFalse(SourceError.PUMP_CLOCK.needsSignIn)

        // Saat değişikliğinden önceki kayıtlar okunmaz.
        val changed = logs(cgm(1, "2025-12-23T16:35:00", 110), cgm(5, "2025-12-23T16:40:00", 121), changes = """{"sequenceNumber":3}""")
        assertEquals(listOf(121), parseLogs(changed).map { it.mgdl })
    }

    @Test fun `Tandem ölçüm biçimleri`() {
        val at = "2025-12-23T16:40:00"
        fun one(value: Int, status: Int = 0, rate: Int = 0, code: Int = 399, seconds: Long = 0) =
            parseLogs(logs(cgm(1, at, value, status, rate, code, seconds))).singleOrNull()
        assertEquals(listOf(401, 39, 39, 401, null), listOf(one(0, 1), one(0, 2), one(30), one(420), one(100, 3)).map { it?.mgdl })
        assertNull(one(100, code = 16))
        assertSourceError(SourceError.SERVICE_CHANGED) { one(4000) }
        assertEquals(
            listOf(Trend.DOUBLE_UP, Trend.UP, Trend.SLIGHT_UP, Trend.FLAT, Trend.SLIGHT_DOWN, Trend.DOWN, Trend.DOUBLE_DOWN, null),
            listOf(30, 20, 10, -9, -10, -20, -30, 127).map { one(100, rate = it)!!.trend },
        )
        // 2008'den beri, pompanın duvar saatiyle: 16:30. Sonradan tamamlanan ölçüm kendi saatine yazılır.
        val local = Instant.parse("2025-12-23T16:30:00Z").epochSecond - PUMP_EPOCH
        assertEquals(Instant.parse("2025-12-23T13:30:00Z"), one(100, seconds = local)!!.time)
        assertEquals(Instant.parse("2025-12-23T13:40:00Z"), one(100, seconds = local + 3600)!!.time)
    }

    private fun event(code: Int, sequence: Int, local: String, vararg fields: Pair<String, Any>) =
        """{"eventCode":$code,"sequenceGroup":0,"sequenceNumber":$sequence,"pumpDateTime":"2025-12-$local","eventProperties":{${fields.joinToString(",") { "\"${it.first}\":${it.second}" }}}}"""
    private fun bolus(sequence: Int, local: String, id: Int, now: Int, given: Int, done: Boolean = true, later: Int = 0, source: Int = 8) = event(
        280, sequence, local, "bolusId" to id, "bolusDeliveryStatus" to if (done) 0 else 1, "bolusType" to "[0]", "bolusSource" to source,
        "requestedNow" to now, "requestedLater" to later, "deliveredTotal" to given,
    )
    private fun rate(sequence: Int, local: String, rate: Int, source: Int = 3) = event(279, sequence, local, "commandedRateSource" to source, "commandedRate" to rate)
    private fun wall(text: String) = Instant.parse("2025-12-${text}Z").minusSeconds(3 * 3600)

    @Test fun `Tandem dozları verilen miktarla okunur, bitmeyen ve yayılan doz ayrılır`() {
        val body = logs(
            bolus(1, "22T23:59:00", 1, 3140, 0, done = false), bolus(2, "23T00:01:00", 1, 3140, 3140),
            bolus(5, "23T10:00:00", 2, 500, 0, done = false), bolus(6, "23T10:00:03", 2, 500, 47),
            bolus(7, "23T12:00:00", 3, 2083, 0, done = false, later = 6247), bolus(8, "23T14:00:00", 3, 2083, 6768, later = 6247),
            bolus(9, "23T15:00:00", 4, 300, 300, source = 7), bolus(10, "23T16:39:00", 5, 1000, 0, done = false),
            // Verilişi yazmayan eski pompa.
            event(20, 11, "23T09:00:00", "bolusId" to 9, "insulinDelivered" to 2.0829997, "insulinRequested" to 2.083),
            event(20, 12, "23T15:00:01", "bolusId" to 4, "insulinDelivered" to 0.3, "insulinRequested" to 0.3),
            rate(3, "22T23:00:00", 800), rate(4, "23T08:00:00", 0, source = 0), rate(13, "23T08:30:00", 1250), rate(14, "23T16:30:00", 65535),
        )
        val server = Server(*tandemSignIn, pumps(), ok(body))
        val log = tandem(server).insulin(wall("23T00:00:00"), clock)
        assertFalse(log.incomplete)
        // Pompanın son kaydına kadar bilinir; sonrası "doz yok" değildir.
        assertEquals(wall("23T16:40:00"), log.to)
        assertTrue(log.isLate(clock))
        // Gece yarısından önce başlayan doz bugüne yeniden yazılmaz.
        assertEquals(listOf("bolus-0-5", "bolus-0-4", "bolus-0-3", "bolus-0-2", "bolus-0-9"), log.boluses.map { it.id })
        assertEquals(listOf(null, 0.3, 6.768, 0.047, 2.083), log.boluses.map { it.units })
        assertEquals(listOf(1.0, 0.3, 8.33, 0.5, 2.083), log.boluses.map { it.requested })
        assertEquals(listOf("bolus-0-4"), log.boluses.filter { it.automatic }.map { it.id })
        assertEquals(listOf("bolus-0-3"), log.boluses.filter { it.extended }.map { it.id })
        assertEquals(wall("23T12:00:00"), log.boluses[2].time)
        assertEquals(listOf(BasalRate.Unknown, BasalRate.UnitsPerHour(1.25), BasalRate.Suspended, BasalRate.UnitsPerHour(0.8)), log.basals.map { it.rate })
        assertEquals(wall("23T16:40:00"), log.basals.first().end)
        assertTrue("startDate=2025-12-22T00" in server.requests.last().url)
        assertTrue("eventCodes=280" in server.requests.last().url)
    }

    @Test fun `Tandem saati değişen veya başka pompadan kalan dozu eksik sayar`() {
        fun read(body: String, pumps: HttpReply = pumps()) = tandem(Server(*tandemSignIn, pumps, ok(body))).insulin(wall("22T17:00:00"), clock)
        val dose = bolus(1, "23T10:00:00", 1, 500, 500)
        fun change(vararg fields: Pair<String, Any>) = event(13, 3, "23T11:00:00", *fields)
        val far = read(logs(dose, changes = change("timePrior" to 39_600_000, "timeAfter" to 43_200_000)))
        assertTrue(far.incomplete && far.boluses.isEmpty())
        assertTrue(read(logs(dose, changes = event(14, 3, "23T11:00:00", "datePrior" to 1, "dateAfter" to 2))).incomplete)
        // Birkaç saniyelik düzeltme dozların saatini bozmaz.
        val near = read(logs(dose, changes = change("timePrior" to 39_600_000, "timeAfter" to 39_620_000)))
        assertEquals(false to 1, near.incomplete to near.boluses.size)
        val swapped = ok("""{"pumps":[{"assignmentId":"${ada.replace('a', 'b')}","maxDateOfEvents":"2025-12-23T09:00:00","lastUploadDate":"2025-12-23T07:00:00Z"},
            {"assignmentId":"$ada","maxDateOfEvents":"2025-12-23T16:40:00","lastUploadDate":"2025-12-23T13:41:00Z"}]}""")
        assertTrue(read(logs(dose), swapped).incomplete)
    }

    @Test fun `Tandem uzun geçmişi dört haftalık parçalarla ve bir kez okur`() {
        val dose = bolus(1, "23T10:00:00", 1, 500, 500)
        val server = Server(*tandemSignIn, pumps(), ok(logs()), ok(logs()), ok(logs(dose)))
        val client = tandem(server)
        val old = clock.minusSeconds(60 * 86_400L)
        assertEquals(0, client.insulin(old, old.plusSeconds(86_400)).boluses.size)
        assertEquals(1, client.insulin(clock.minusSeconds(86_400), clock).boluses.size)
        val pages = server.requests.drop(6).map { Regex("(?<=Date=)[0-9-]{10}").findAll(it.url).map { m -> m.value }.toList() }
        assertEquals(listOf(listOf("2025-10-23", "2025-11-19"), listOf("2025-11-20", "2025-12-17"), listOf("2025-12-18", "2025-12-23")), pages)
    }

    @Test fun `Tandem giriş hataları`() {
        fun fail(expected: SourceError, vararg replies: HttpReply) {
            val server = Server(*replies)
            assertSourceError(expected) { tandem(server).readings(60) }
            assertEquals(replies.size, server.requests.size)
        }
        val page = tandemSignIn[0]
        fail(SourceError.BAD_LOGIN, page, reply(401, ""))
        fail(SourceError.BAD_LOGIN, page, ok("""{"status":"FAILED"}"""))
        fail(SourceError.LOCKED, page, ok("""{"status":"LOCKED_OUT"}"""))
        fail(SourceError.SERVICE_CHANGED, page, ok("<html>"))
        fail(SourceError.SERVICE_CHANGED, page, tandemSignIn[1], reply(302, "", "Location" to "http://source.eu.tandemdiabetes.com/authorize/callback?code=1"))
        fail(SourceError.SERVICE_CHANGED, page, tandemSignIn[1], ok("<html>"))
    }

    // Ortak

    @Test fun `giriş saklanır, form yalnız aynı hesapta kullanır`() {
        val ada = login(Vendor.EVERSENSE, "7", us = true)
        val text = sourceJson.encodeToString(SavedSource.serializer(), SavedSource(ada))
        assertEquals(ada, sourceJson.decodeFromString(SavedSource.serializer(), text).login)

        val draft = SourceDraft.of(SavedSource(ada, name = "Kızım"))
        assertEquals(DexcomRegion.US, draft.region)
        assertEquals(SourceDraft.Request.Login(ada), draft.request)
        // Şifre başka bölgenin sunucusuna veya başka hesaba gitmez.
        assertFalse(draft.copy(region = DexcomRegion.OUTSIDE_US).complete)
        assertFalse(draft.copy(account = "baska@example.com").complete)
        assertFalse(draft.choose(Vendor.MEDTRUM).complete)
        assertEquals("Kızım", draft.chosenName(ada))
        assertNull(draft.chosenName(ada.copy(personId = "8")))

        val fresh = SourceDraft.of(null).choose(Vendor.TANDEM).copy(account = " a@example.com ", secret = "x")
        assertEquals(SourceDraft.Request.Login(AccountLogin(Vendor.TANDEM, "a@example.com", "x")), fresh.request)
        val asked = fresh.choose(Vendor.EVERSENSE).copy(account = "a@example.com", secret = "x", region = DexcomRegion.US).request as SourceDraft.Request.People
        assertEquals(listOf<Any>(Vendor.EVERSENSE, "a@example.com", "x", true), listOf(asked.vendor, asked.email, asked.password, asked.us))
    }

    @Test fun `denenmemiş kaynak bunu yazar`() {
        val untried = Vendor.entries.filter { it.untriedNote != null }
        assertEquals(listOf(Vendor.EVERSENSE, Vendor.MEDTRUM, Vendor.TWIIST, Vendor.TANDEM, Vendor.GLOOKO, Vendor.HEALTH), untried)
        assertTrue(untried.all { "henüz denenmedi" in it.via })
        assertEquals("LibreLinkUp hesabıyla", Vendor.LIBRE.via)
    }

    @Test fun `düşük şeker uyarısı gecikecekse kutuda ilk sırada yazar`() {
        val late = Vendor.entries.filter { "üşük şeker uyarısı" in it.warnings(forPump = false).firstOrNull().orEmpty() }
        assertEquals(listOf(Vendor.TANDEM, Vendor.GLOOKO, Vendor.HEALTH), late)
        assertEquals(listOf(Vendor.TANDEM.untriedPumpNote), Vendor.TANDEM.warnings(forPump = true))
        assertEquals(emptyList<String>(), Vendor.DEXCOM.warnings(forPump = false))
    }
}
