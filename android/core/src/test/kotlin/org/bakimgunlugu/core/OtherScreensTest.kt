package org.bakimgunlugu.core

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Saat, araç ve bilgisayar göstergesi. */
class OtherScreensTest {
    private val now = Instant.parse("2027-01-02T09:00:00Z")
    private fun reading(minutesAgo: Long, mgdl: Int = 142) = GlucoseReading(now.minusSeconds(minutesAgo * 60), mgdl, Trend.SLIGHT_UP)

    @Test fun `saate giriş ve şifre gitmez`() {
        val saved = SavedSource(DexcomLogin("hesap-adi", "cok-gizli", DexcomRegion.OUTSIDE_US), last = reading(2), name = "Deniz")
        val text = WatchState.of(saved).encode()
        assertFalse("cok-gizli" in text || "hesap-adi" in text, text)
        val state = WatchState.decode(text)!!
        assertEquals("Deniz", state.person)
        assertEquals(142, assertIs<Glance.Current>(state.glance(now)).reading.mgdl)
        assertIs<Glance.Stale>(state.glance(now.plus(Duration.ofMinutes(14))))
    }

    @Test fun `bağlantı kesilince saat değer göstermez`() {
        assertEquals(Glance.NeedsApp, WatchState.of(null).glance(now))
        val rejected = SavedSource(DexcomLogin("a", "b", DexcomRegion.US), SourceError.BAD_LOGIN, reading(1))
        assertEquals(Glance.NeedsApp, WatchState.of(rejected).glance(now))
        assertNull(WatchState.of(rejected).last)
        assertNull(WatchState.decode("bozuk"))
    }

    @Test fun `eskime anı ekranların kuralıyla aynı`() {
        val reading = reading(0)
        assertFalse(reading.isStale(reading.staleAt))
        assertTrue(reading.isStale(reading.staleAt.plusSeconds(1)))
    }

    @Test fun `araç bildirimi yalnız bağlanınca, düşünce ve eskiyince öne çıkar`() {
        fun message(r: GlucoseReading) = CarMessage.of(Glance.ofReading(r, now), low = 70)
        val usual = message(reading(1))
        assertEquals("142 mg/dL ↗", usual.title)
        assertTrue(usual.popsAfter(null))
        assertFalse(usual.popsAfter(CarMessage.Zone.USUAL))
        val low = message(reading(1, 65))
        assertTrue(low.popsAfter(CarMessage.Zone.USUAL))
        assertFalse(low.popsAfter(CarMessage.Zone.LOW))
        assertFalse(usual.popsAfter(CarMessage.Zone.LOW))
        val stale = message(reading(20, 65))
        assertEquals("Güncel değil", stale.title)
        assertTrue(stale.popsAfter(CarMessage.Zone.LOW))
    }

    @Test fun `ekran kodu yalnız şeker anahtarı verir ve yaş sunucunun saatinden hesaplanır`() {
        val seen = mutableListOf<String>()
        var body = """{"now":"2027-01-02T12:00:00+03:00","trend":"down","target":{"lowMgDl":80,"highMgDl":160,"goalPercent":70},"readings":[{"at":"2027-01-02T11:50:00+03:00","mgDl":120},{"at":"2027-01-02T11:55:00+03:00","mgDl":105}]}"""
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/api/v1/") { exchange ->
            val path = exchange.requestURI.path.removePrefix("/api/v1/")
            val sent = exchange.requestBody.use { it.readBytes().decodeToString() }
            seen += "${exchange.requestMethod} $path $sent ${exchange.requestHeaders.getFirst("Cookie").orEmpty()}".trim()
            val (status, text) = when {
                path == "session" -> 200 to """{"personal":true,"accountExists":true}"""
                exchange.requestMethod == "GET" && "EKRAN=anahtar" !in exchange.requestHeaders.getFirst("Cookie").orEmpty() -> 401 to "{}"
                exchange.requestMethod == "GET" -> 200 to body
                else -> 204 to ""
            }
            if (path == "screen" && exchange.requestMethod == "POST") exchange.responseHeaders.add("Set-Cookie", "EKRAN=anahtar; Path=/api/v1; HttpOnly")
            exchange.sendResponseHeaders(status, if (text.isEmpty()) -1 else text.toByteArray().size.toLong())
            exchange.responseBody.use { it.write(text.toByteArray()) }
        }
        server.start()
        try {
            val address = "http://127.0.0.1:${server.address.port}"
            assertEquals("anahtar", DiaryClient(address).pairScreen("ABCD-EFGH"))
            assertTrue(seen.any { it.startsWith("POST screen {\"code\":\"ABCD-EFGH\"}") }, seen.toString())
            val paired = DiaryClient(address, cookies = ConcurrentHashMap(mapOf("EKRAN" to "anahtar")))
            // Bilgisayarın saati bir saat ileri: ölçüm yine 5 dakikalıktır.
            val wrong = now.plusSeconds(3600)
            assertEquals(Target(80, 160, 70), paired.screen().target)
            val readings = paired.screen().readings(wrong)
            assertEquals(listOf(10L, 5L), readings.map { it.ageMinutes(wrong) })
            assertEquals(listOf(null, Trend.DOWN), readings.map { it.trend })
            body = """{"now":"2027-01-02T12:00:00+03:00","readings":[]}"""
            assertEquals(emptyList(), paired.screen().readings(now))
            assertEquals(DiaryProblem.SIGNED_OUT, assertFailsWith<DiaryException> { DiaryClient(address).screen() }.problem)
        } finally {
            server.stop(0)
        }
    }

    @Test fun `tasarım renkleri ortak dosyadan okunur`() {
        assertEquals("ufuk", SharedDesigns.names.first())
        assertEquals(0xFFB4E1DC.toInt(), SharedDesigns.color("ufuk", "background", dark = false))
        assertEquals(SharedDesigns.color("ufuk", "sky", true), SharedDesigns.color("yok", "sky", true))
    }
}
