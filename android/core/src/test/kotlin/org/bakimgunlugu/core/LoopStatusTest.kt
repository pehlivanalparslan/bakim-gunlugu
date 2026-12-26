package org.bakimgunlugu.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** iOS'taki LoopStatusTests.swift ile aynı kayıtlar. */
class LoopStatusTest {
    private val now = Instant.parse("2026-12-23T12:00:00Z")
    private fun status(json: String, changes: String = "") = parseLoopStatus("[$json]", "[$changes]", now)

    @Test fun `Loop kaydı okunur`() {
        val result = status("""{"device":"loop://iPhone","created_at":"2026-12-23T11:52:01Z","loop":{"name":"Loop","timestamp":"2026-12-23T11:52:00Z","iob":{"timestamp":"2026-12-23T11:50:00Z","iob":2.5},"cob":{"timestamp":"2026-12-23T11:52:00Z","cob":30}}},
        {"device":"loop://iPhone","created_at":"2026-12-23T11:57:01Z","pump":{"iob":{"iob":9}},"loop":{"name":"Loop","timestamp":"2026-12-23T11:57:00Z","iob":{"timestamp":"2026-12-23T11:55:00Z","iob":-0.35},"cob":{"timestamp":"2026-12-23T11:57:00Z","cob":0},"enacted":{"rate":0,"received":true},"predicted":{"values":[100,101]}}},
        {"device":"uploader","created_at":"2026-12-23T11:59:00Z","uploader":{"battery":80}}""")
        assertEquals(Instant.parse("2026-12-23T11:57:00Z"), result.lastRun)
        assertEquals(LoopStatus.Reported(-0.35, Instant.parse("2026-12-23T11:55:00Z")), result.insulin)
        // Sıfır "bilinmiyor" değildir.
        assertEquals(0.0, result.carbs?.value)
        assertFalse(result.failedSince || result.stopped(now))
    }

    @Test fun `15 dakikadan uzun ara durdu sayılır`() {
        val result = status("""{"created_at":"2026-12-23T11:45:00Z","loop":{"timestamp":"2026-12-23T11:45:00Z","iob":{"timestamp":"2026-12-23T11:45:00Z","iob":1}}}""")
        assertFalse(result.stopped(now))
        assertTrue(result.stopped(now.plusSeconds(1)))
        assertTrue(result.insulin!!.isStale(now.plusSeconds(1)))
    }

    @Test fun `hatalı deneme çalışma sayılmaz`() {
        val result = status("""{"created_at":"2026-12-23T11:40:00Z","loop":{"timestamp":"2026-12-23T11:40:00Z"}},
        {"created_at":"2026-12-23T11:50:00Z","loop":{"timestamp":"2026-12-23T11:50:00Z","enacted":{"received":false}}},
        {"created_at":"2026-12-23T11:55:00Z","loop":{"timestamp":"2026-12-23T11:55:00Z","failureReason":"pumpError"}}""")
        assertEquals(Instant.parse("2026-12-23T11:40:00Z"), result.lastRun)
        assertTrue(result.failedSince && result.stopped(now))
        val recovered = status("""{"created_at":"x","loop":{"timestamp":"2026-12-23T11:58:00Z"}},{"loop":{"timestamp":"2026-12-23T11:55:00Z","failureReason":"x"}}""")
        assertFalse(recovered.failedSince)
        val never = status("""{"loop":{"timestamp":"2026-12-23T11:55:00Z","failureReason":"x"}}""")
        assertTrue(never.lastRun == null && never.stopped(now))
    }

    @Test fun `OpenAPS türevleri okunur`() {
        // AndroidAPS önerinin saatini yazmaz; kaydın saati kullanılır.
        val android = status("""{"device":"openaps://AndroidAPS","created_at":"2026-12-23T11:56:00Z","openaps":{"suggested":{"COB":12.5},"iob":{"iob":"1.4","time":"2026-12-23T11:55:30Z"}}}""")
        assertEquals(Instant.parse("2026-12-23T11:56:00Z"), android.lastRun)
        assertEquals(12.5 to 1.4, android.carbs?.value to android.insulin?.value)
        val list = status("""{"created_at":"2026-12-23T11:56:00Z","openaps":{"iob":[{"iob":0.7,"timestamp":"2026-12-23T11:56:00Z"},{"iob":0.6}],"enacted":{"timestamp":"2026-12-23T11:51:00Z","received":true,"COB":5}}}""")
        assertEquals(0.7, list.insulin?.value)
        assertEquals(Instant.parse("2026-12-23T11:51:00Z"), list.lastRun)
    }

    @Test fun `gelecekteki, boş ve bozuk kayıt`() {
        val future = status("""{"created_at":"2026-12-23T13:00:00Z","loop":{"timestamp":"2026-12-23T13:00:00Z","iob":{"iob":3}}}""")
        assertNull(future.lastRun)
        assertNull(future.insulin)
        assertEquals(LoopStatus(null, false, null, null, null, null), status(""))
        assertFalse(status("").stopped(now))
        assertSourceError(SourceError.SERVICE_CHANGED) { parseLoopStatus("{", "[]", now) }
    }

    @Test fun `sensör ve set yaşı`() {
        val result = status("", """{"eventType":"Sensor Start","created_at":"2026-12-13T08:00:00Z"},{"eventType":"Sensor Change","created_at":"2026-12-20T08:00:00.000Z"},
        {"eventType":"Site Change","created_at":"2026-12-23T01:30:00+03:00"},{"eventType":"Site Change","created_at":"2026-12-23T10:00:00Z","isValid":false},{"eventType":"Sensor Stop","created_at":"2026-12-22T10:00:00Z"}""")
        assertEquals("3 gün 4 saat", formatDays(result.sensorAt!!, now))
        assertEquals("13 saat", formatDays(result.setAt!!, now))
    }

    @Test fun `yalnız okuma isteği gider`() {
        val fake = Fake("""[{"loop":{"timestamp":"2026-12-23T11:59:00Z"}}]""" to 200, "[]" to 200, "[]" to 200, "" to 401)
        val source = NightscoutClient(NightscoutLogin.parse("ornek.example", "okuma-1")!!, fake)
        assertEquals(Instant.parse("2026-12-23T11:59:00Z"), source.loopStatus(now).lastRun)
        val urls = fake.requests.map { it.url.removePrefix("https://ornek.example/api/v1/") }
        assertEquals("devicestatus.json?find%5Bcreated_at%5D%5B%24gte%5D=2026-12-22T12%3A00%3A00Z&find%5Bloop%5D%5B%24exists%5D=true&count=36&token=okuma-1", urls[0])
        assertTrue("openaps" in urls[1])
        assertTrue(urls[2].startsWith("treatments.json?find%5Bcreated_at%5D%5B%24gte%5D=2026-11-23T12%3A00%3A00Z&find%5BeventType%5D=%2F%5E%28Sensor%7CSite%29%20%2F"))
        assertTrue(fake.requests.all { it.body == null })
        assertSourceError(SourceError.BAD_LOGIN) { source.loopStatus(now) }
    }
}
