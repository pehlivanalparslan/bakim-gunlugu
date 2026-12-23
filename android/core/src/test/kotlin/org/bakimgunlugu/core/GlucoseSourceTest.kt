package org.bakimgunlugu.core

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Yanıtları sırayla veren ve istekleri saklayan sahte sunucu. */
internal class Fake(vararg replies: Pair<String, Int>) : Transport {
    val requests = mutableListOf<HttpRequest>()
    private val replies = replies.toMutableList()
    override fun invoke(request: HttpRequest): HttpReply {
        requests += request
        val (body, status) = replies.removeFirstOrNull() ?: throw IOException("bağlantı yok")
        return HttpReply(body, status)
    }
}

internal fun assertSourceError(expected: SourceError, block: () -> Unit) =
    assertEquals(expected, assertFailsWith<SourceException> { block() }.error)

private val login = DexcomLogin("ornek", "gizli+&\"ş", DexcomRegion.OUTSIDE_US)
private val accountReply = "\"11111111-1111-1111-1111-111111111111\"" to 200
private fun session(digit: Int) = "\"22222222-2222-2222-2222-22222222222$digit\"" to 200
private val one = """[{"WT":"Date(1766498400000)","ST":"Date(1766498400000)","DT":"Date(1766498400000+0300)","Value":112,"Trend":"Flat"}]""" to 200
private val expired = """{"Code":"SessionIdNotFound","Message":"x"}""" to 500
private val now = Instant.ofEpochSecond(1_766_498_400)

class GlucoseSourceTest {
    private fun read(fake: Fake) = DexcomShareClient(login, fake).readings(1440)

    @Test fun `giriş yapıp ölçümü okur`() {
        val fake = Fake(accountReply, session(1), one)
        assertEquals(listOf(GlucoseReading(now, 112, Trend.FLAT)), read(fake))
        val base = "https://shareous1.dexcom.com/ShareWebServices/Services/"
        assertEquals(
            listOf(
                base + "General/AuthenticatePublisherAccount", base + "General/LoginPublisherAccountById",
                base + "Publisher/ReadPublisherLatestGlucoseValues?sessionId=22222222-2222-2222-2222-222222222221&minutes=1440&maxCount=288",
            ),
            fake.requests.map { it.url },
        )
        // Şifre yalnız gövdede gider, adreste görünmez.
        assertEquals(
            mapOf("accountName" to "ornek", "password" to login.password, "applicationId" to login.region.applicationId),
            sourceJson.decodeFromString<Map<String, String>>(fake.requests[0].body!!),
        )
        assertFalse("gizli" in login.toString())
    }

    @Test fun `oturum yeniden kullanılır, süresi dolarsa bir kez yenilenir`() {
        val fake = Fake(accountReply, session(1), one, one, expired, accountReply, session(2), one)
        val share = DexcomShareClient(login, fake)
        repeat(3) { assertEquals(1, share.readings(1440).size) }
        assertEquals(8, fake.requests.size)
        assertTrue("222222222222" in fake.requests.last().url)
    }

    @Test fun `yeni oturum da geçersizse döngüye girmez`() {
        val fake = Fake(accountReply, session(1), expired, accountReply, session(2), expired, one)
        assertSourceError(SourceError.SERVICE_CHANGED) { read(fake) }
        assertEquals(6, fake.requests.size)
    }

    @Test fun `yanlış şifre tekrar denenmez`() {
        val fake = Fake("""{"Code":"AccountPasswordInvalid","Message":"x"}""" to 500, accountReply)
        assertSourceError(SourceError.BAD_LOGIN) { read(fake) }
        assertEquals(1, fake.requests.size)
    }

    @Test fun `Dexcom hataları`() {
        listOf(
            """{"Code":"SSO_AuthenticateMaxAttemptsExceeded","Message":""}""" to SourceError.LOCKED,
            """{"Code":"SSO_InternalError","Message":"Cannot Authenticate by AccountName"}""" to SourceError.BAD_LOGIN,
            """{"Code":"SSO_InternalError","Message":"geçici"}""" to SourceError.SERVICE_CHANGED,
            "<html>" to SourceError.SERVICE_CHANGED,
        ).forEach { (body, expected) -> assertSourceError(expected) { read(Fake(body to 500)) } }
        assertSourceError(SourceError.BAD_LOGIN) { read(Fake("\"00000000-0000-0000-0000-000000000000\"" to 200)) }
        assertSourceError(SourceError.OFFLINE) { read(Fake()) }
    }

    @Test fun `Dexcom yanıt biçimleri`() {
        val readings = parseShareReadings(
            """[{"DT":"/Date(1766498700000+0300)/","Value":401,"Trend":3},{"WT":"Date(1766498400000)","Value":39,"Trend":"NotComputable"}]""",
        )
        assertEquals(listOf("DÜŞÜK (40 altı)", "YÜKSEK (400 üstü)"), readings.map { it.valueText })
        assertEquals(listOf(null, Trend.SLIGHT_UP), readings.map { it.trend })
        assertEquals(emptyList(), parseShareReadings("[]"))
        assertSourceError(SourceError.SERVICE_CHANGED) { parseShareReadings("""[{"Value":100,"Trend":"Flat"}]""") }
        assertSourceError(SourceError.SERVICE_CHANGED) { parseShareReadings("""[{"WT":"Date(1766498400000)","Value":null}]""") }
    }

    @Test fun `eski ölçüm güncel sayılmaz`() {
        val reading = GlucoseReading(now.minusSeconds(15 * 60), 100, null)
        assertFalse(reading.isStale(now))
        assertTrue(reading.isStale(now.plusSeconds(1)))
        assertTrue(reading.isStale(now.minusSeconds(3600)))
        assertEquals(15, reading.ageMinutes(now))
    }

    @Test fun `sorgu aralığı`() {
        fun wait(last: Instant?, failures: Int = 0) = nextPoll(last, now, failures).seconds
        assertEquals(195, wait(now.minusSeconds(120)))
        assertEquals(60, wait(now.minusSeconds(900)))
        assertEquals(60, wait(null))
        assertEquals(315, wait(now.plusSeconds(7200)))
        assertEquals(listOf(30L, 60, 120, 240, 300, 300), (1..6).map { wait(now, it) })
    }

    @Test fun `Nightscout okur`() {
        val fake = Fake(
            """[{"sgv":145,"date":1766498700000,"direction":"SingleDown","type":"sgv"},{"sgv":145,"date":1766498700000,"direction":"SingleDown"},
                {"sgv":9,"date":1766498500000},{"sgv":150,"date":1766498400000,"direction":"NOT COMPUTABLE"}]""" to 200,
            "" to 401,
        )
        val source = NightscoutClient(NightscoutLogin.parse(" ornek.example/ ", "okuma-1&x")!!, fake)
        val readings = source.readings(1440)
        assertEquals(listOf(150, 145), readings.map { it.mgdl })
        assertEquals(listOf(null, Trend.DOWN), readings.map { it.trend })
        val url = fake.requests[0].url
        assertTrue(url.startsWith("https://ornek.example/api/v1/entries/sgv.json?find%5Bdate%5D%5B%24gte%5D="))
        assertTrue(url.endsWith("&token=okuma-1%26x"))
        assertSourceError(SourceError.BAD_LOGIN) { source.readings(1440) }
    }

    @Test fun `Nightscout adresi`() {
        listOf("http://ornek.example", "", "https://", "ornek example").forEach { assertNull(NightscoutLogin.parse(it, "")) }
        val copied = NightscoutLogin.parse("HTTPS://ornek.example:8443/ns/?token=x#a", " ")!!
        assertEquals("https://ornek.example:8443/ns", copied.site)
        assertNull(copied.token)
        assertEquals("ornek.example", copied.account)
    }

    @Test fun `giriş saklanıp geri okunur`() {
        val libre = LibreLogin("ornek@example.com", "Ada", "1", "https://api-eu.libreview.io", "anahtar", "2")
        listOf(login, libre, NightscoutLogin.parse("ornek.example", "gizli")!!).forEach {
            val saved = SavedSource(it, SourceError.BAD_LOGIN)
            val text = sourceJson.encodeToString(SavedSource.serializer(), saved)
            assertEquals(saved, sourceJson.decodeFromString(SavedSource.serializer(), text))
            assertFalse("gizli" in it.account)
        }
    }

    @Test fun `gerçek HTTP isteği`() {
        val seen = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { call ->
            seen += "${call.requestMethod} ${call.requestURI} ${call.requestHeaders.getFirst("Accept")} ${call.requestBody.readBytes().decodeToString()}"
            val redirect = call.requestURI.path == "/yonlendir"
            if (redirect) call.responseHeaders.add("Location", "/baska")
            val body = "yanıt".toByteArray()
            call.sendResponseHeaders(if (redirect) 302 else 500, body.size.toLong())
            call.responseBody.use { it.write(body) }
        }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}"
        val headers = mapOf("Accept" to "application/json")
        try {
            val failed = sendHttp(HttpRequest("$base/a?b=1", headers, "{\"ş\":1}"))
            assertEquals("yanıt" to 500, failed.body to failed.status)
            assertEquals(302, sendHttp(HttpRequest("$base/yonlendir", headers, "sifre")).status)
            assertEquals(500, sendHttp(HttpRequest("$base/c", headers)).status)
        } finally {
            server.stop(0)
        }
        assertEquals(
            listOf("POST /a?b=1 application/json {\"ş\":1}", "POST /yonlendir application/json sifre", "GET /c application/json "), seen,
        )
        assertFailsWith<IOException> { sendHttp(HttpRequest("$base/d", headers)) }
    }
}
