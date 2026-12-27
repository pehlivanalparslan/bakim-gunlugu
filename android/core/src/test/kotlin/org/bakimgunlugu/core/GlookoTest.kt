package org.bakimgunlugu.core

import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Uydurma yanıtlar; biçimleri açık kaynaklı projelerden alındı, gerçek bir hesapla denenmedi. */
class GlookoTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    /** Türkiye'de 16:00. */
    private var clock = Instant.parse("2026-12-27T13:00:00Z")
    private val requests = mutableListOf<HttpRequest>()
    private var region = HttpReply("""{"urls":{"apiBase":"https://eu.patient-api.glooko.com"}}""", 200)
    private var signIn = HttpReply("""{"success":true}""", 200, mapOf("set-cookie" to listOf("a=1; Path=/", "_logbook-web_session=oturum; Path=/; HttpOnly")))
    /** Yolun son parçasına göre kayıtlar. */
    private var feeds = mutableMapOf<String, String>()
    private var status = 200

    private val names = mapOf(
        "egvs" to "egvs", "normal_boluses" to "normalBoluses", "extended_boluses" to "extendedBoluses", "injection_boluses" to "injectionBoluses",
        "suspend_basals" to "suspendBasals", "temporary_basals" to "temporaryBasals", "scheduled_basals" to "scheduledBasals",
    )

    private fun client() = GlookoClient(AccountLogin(Vendor.GLOOKO, " Ornek@example.com ", "gizli"), { request ->
        requests += request
        when {
            "users/region" in request.url -> region
            "sign_in" in request.url -> signIn
            else -> {
                val path = request.url.substringBefore('?').substringAfterLast('/')
                HttpReply(feeds[path] ?: """{"${names[path]}":[],"lastPage":true}""", status)
            }
        }
    }, zone) { clock }

    private fun put(path: String, vararg rows: String) { feeds[path] = """{"${names[path]}":[${rows.joinToString(",")}],"lastPage":true}""" }
    private fun row(id: String, local: String, rest: String, synced: String = "2026-12-27T12:55:00Z") =
        """{"guid":"$id","pumpTimestamp":"2026-12-27T$local:00.000Z","syncTimestamp":"$synced",$rest}"""
    private fun day() = client().insulin(clock.minusSeconds(86_400), clock)

    @Test fun `bolus ve bazal okunur, son kayıttan sonrası bilinmiyor sayılır`() {
        put("normal_boluses", row("b1", "12:00", """"insulinDelivered":4.5,"programmedUnits":6"""), row("b2", "13:00", """"carbsInput":20,"insulinDelivered":0"""),
            row("b3", "13:30", """"insulinDelivered":1,"softDeleted":true"""), row("e1", "14:00", """"insulinDelivered":3"""), row("b4", "11:00", """"programmedUnits":2"""))
        put("extended_boluses", row("e1", "14:00", """"insulinDelivered":3,"initialDelivery":1,"extendedDelivery":2"""))
        put("injection_boluses", row("k1", "10:00", """"insulinDelivered":5,"name":"Fiasp""""))
        put("scheduled_basals", row("p1", "14:00", """"rate":0.8,"duration":5400"""))
        val log = day()
        assertEquals(listOf("e1", "b1", "b4", "k1"), log.boluses.map { it.id })
        assertEquals(listOf(3.0, 4.5, null, 5.0), log.boluses.map { it.units })
        assertEquals(listOf(true, false, false, false), log.boluses.map { it.extended })
        assertEquals(6.0, log.boluses[1].requested)
        // Z ile yazılan saat pompanın duvar saatidir.
        assertEquals(Instant.parse("2026-12-27T09:00:00Z"), log.boluses[1].time)
        assertEquals(BasalRate.UnitsPerHour(0.8), log.basals.single().rate)
        assertEquals(Instant.parse("2026-12-27T12:30:00Z"), log.to)
        assertTrue(log.isLate(clock))
        assertEquals("2026-12-27T12:30:00Z", log.forDiary("Glooko")!!.to)
        assertTrue("4 bolus" in pumpResult(log, Vendor.GLOOKO) && "27 Aralık ${formatClock(log.to)}" in pumpResult(log, Vendor.GLOOKO))

        assertEquals("https://eu.api.glooko.com/api/v3/users/sign_in", requests[1].url)
        assertEquals("""{"user":{"email":" Ornek@example.com ","password":"gizli"}}""", requests[1].body)
        assertTrue(requests.drop(2).all { it.headers["Cookie"] == "_logbook-web_session=oturum" && it.headers["User-Agent"] == null })
        // Glooko'ya e-postanın kendisi değil, özeti sorulur.
        assertFalse("rnek" in requests[0].url)
    }

    @Test fun `kayıt yoksa günlüğe hiçbir şey gönderilmez`() {
        val log = day()
        assertEquals(log.from, log.to)
        assertNull(log.forDiary("Glooko"))
        assertTrue("insülin kaydı yok" in pumpResult(log, Vendor.GLOOKO))
    }

    @Test fun `süren bazal şimdiki andan ileri sayılmaz, eski günler tek okumayla tamamlanır`() {
        put("scheduled_basals", row("p1", "15:50", """"rate":0.8,"duration":3600"""))
        val client = client()
        assertEquals(clock, client.insulin(clock.minusSeconds(90 * 86_400), clock.minusSeconds(89 * 86_400)).let { client.insulin(clock.minusSeconds(86_400), clock) }.to)
        val asked = requests.size
        client.insulin(clock.minusSeconds(5 * 86_400), clock.minusSeconds(4 * 86_400)).let { assertEquals(it.from.plusSeconds(86_400), it.to) }
        assertEquals(asked, requests.size)
        clock = clock.plusSeconds(601)
        client.insulin(clock.minusSeconds(86_400), clock)
        assertEquals(asked + 6, requests.size)
    }

    @Test fun `üst üste binen bazallar iki kez sayılmaz`() {
        put("scheduled_basals", row("p", "10:00", """"rate":1,"duration":14400"""))
        put("temporary_basals", row("t", "11:00", """"rate":0.5,"duration":3600"""), row("t2", "13:30", """"rate":2,"duration":7200"""))
        put("suspend_basals", row("s", "11:30", """"duration":900"""))
        val basals = day().basals.sortedBy { it.start }
        fun local(time: Instant) = formatClock(time, zone)
        assertEquals(
            listOf("programli-p 10:00-11:00", "gecici-t 11:00-11:30", "durdurma-s 11:30-11:45", "gecici-t#1 11:45-12:00", "programli-p#1 12:00-13:30", "gecici-t2 13:30-15:30"),
            basals.map { "${it.id} ${local(it.start)}-${local(it.end!!)}" },
        )
    }

    @Test fun `sayfalar sonuna kadar okunur, ilerlemeyen sayfa hatadır`() {
        val pages = mutableListOf(
            """{"normalBoluses":[${row("b1", "12:00", """"insulinDelivered":1""")}],"lastPage":false,"lastUpdatedAt":"2026-12-27T10:00:00.000Z","lastGuid":"b1"}""",
            """{"normalBoluses":[${row("b2", "13:00", """"insulinDelivered":2""")}],"lastPage":true}""",
        )
        val client = GlookoClient(AccountLogin(Vendor.GLOOKO, "a", "b"), { request ->
            requests += request
            if ("region" in request.url) throw IOException("yok") else if ("sign_in" in request.url) signIn
            else if ("normal_boluses" in request.url) HttpReply(if (pages.size > 1) pages.removeAt(0) else pages[0], 200)
            else HttpReply("""{"${names[request.url.substringBefore('?').substringAfterLast('/')]}":[]}""", 200)
        }, zone) { clock }
        assertSourceError(SourceError.OFFLINE) { client.insulin(clock.minusSeconds(86_400), clock) }

        val stuck = """{"normalBoluses":[],"lastPage":false,"lastUpdatedAt":"2026-12-25T13:00:00Z","lastGuid":"00000000-0000-0000-0000-000000000000"}"""
        feeds["normal_boluses"] = stuck
        assertSourceError(SourceError.SERVICE_CHANGED) { day() }

        requests.clear()
        val paged = GlookoClient(AccountLogin(Vendor.GLOOKO, "a", "b"), { request ->
            requests += request
            if ("region" in request.url) HttpReply("", 500) else if ("sign_in" in request.url) signIn
            else if ("normal_boluses" in request.url) HttpReply(pages.removeAt(0), 200)
            else HttpReply("""{"${names[request.url.substringBefore('?').substringAfterLast('/')]}":[]}""", 200)
        }, zone) { clock }
        assertEquals(listOf("b2", "b1"), paged.insulin(clock.minusSeconds(86_400), clock).boluses.map { it.id })
        assertTrue(requests.any { "lastUpdatedAt=2026-12-27T10%3A00%3A00.000Z&lastGuid=b1" in it.url })
        assertTrue(requests[1].url.startsWith("https://eu.api.glooko.com/"))
    }

    @Test fun `ileri pompa saati ve bozuk kayıt gösterilmez`() {
        put("normal_boluses", row("b", "15:50", """"insulinDelivered":1""", synced = "2026-12-27T12:30:00Z"))
        assertSourceError(SourceError.PUMP_CLOCK) { day() }
        put("normal_boluses", row("b", "16:30", """"insulinDelivered":1"""))
        assertSourceError(SourceError.PUMP_CLOCK) { day() }
        put("normal_boluses", """{"guid":"b","insulinDelivered":1}""")
        assertSourceError(SourceError.SERVICE_CHANGED) { day() }
        feeds["normal_boluses"] = "<html>"
        assertSourceError(SourceError.SERVICE_CHANGED) { day() }
    }

    @Test fun `şeker yüz katı yazılır`() {
        fun egv(id: String, local: String, value: Int, rest: String = "") =
            """{"guid":"$id","displayTime":"2026-12-27T$local:00.000Z","glucoseValue":$value,"trendArrow":"forty_five_up"$rest}"""
        put("egvs", egv("1", "12:00", 12_300), egv("2", "12:05", 3_000), egv("3", "12:10", 45_000), egv("4", "12:15", 10_000, ""","calculated":true"""))
        val readings = client().readings(1440)
        assertEquals(listOf(123, 39, 401), readings.map { it.mgdl })
        assertEquals(Trend.SLIGHT_UP, readings[0].trend)
        assertEquals(Instant.parse("2026-12-27T09:00:00Z"), readings[0].time)
        put("egvs", egv("1", "12:00", 120_000))
        assertSourceError(SourceError.SERVICE_CHANGED) { client().readings(1440) }
    }

    @Test fun `giriş hataları ve bölge`() {
        listOf(401 to SourceError.BAD_LOGIN, 422 to SourceError.BAD_LOGIN, 429 to SourceError.LOCKED, 500 to SourceError.SERVICE_CHANGED).forEach { (code, error) ->
            signIn = HttpReply("{}", code)
            assertSourceError(error) { day() }
        }
        signIn = HttpReply("""{"twoFaRequired":true}""", 200)
        assertSourceError(SourceError.ACTION_NEEDED) { day() }
        signIn = HttpReply("{}", 200)
        assertSourceError(SourceError.SERVICE_CHANGED) { day() }
        // Şifre, yanıtta yazan yabancı bir adrese gitmez.
        listOf("https://us.patient-api.glooko.com" to "api", "https://api.glooko.com" to "api", "https://de-fr.api.glooko.com" to "de-fr.api", "https://api.glooko.com.kotu.example" to "eu.api").forEach { (base, host) ->
            requests.clear()
            region = HttpReply("""{"urls":{"apiBase":"$base"}}""", 200)
            assertSourceError(SourceError.SERVICE_CHANGED) { day() }
            assertEquals("https://$host.glooko.com/api/v3/users/sign_in", requests[1].url)
        }
    }

    @Test fun `dünkü kayıt bugünkü sanılmaz`() {
        val now = java.time.LocalDate.of(2026, 12, 27).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()
        assertEquals(listOf("11:30", "26 Aralık 12:01"), listOf(now.minusSeconds(1800), now.minusSeconds(86_340)).map { formatRecent(it, now) })
    }

    @Test fun `cihaz listesi tutarlıdır`() {
        assertEquals(KnownDevice.entries.size, KnownDevice.entries.map { it.id }.toSet().size)
        for (device in KnownDevice.entries) {
            assertTrue(device.routes.isNotEmpty() && device.label.isNotBlank(), device.id)
            // Doz getiren yol, istemcisi gerçekten doz okuyan kaynaktır.
            for (route in device.routes) assertEquals(route.vendor?.givesInsulin == true, route.bringsDoses, route.name)
        }
        for (vendor in Vendor.entries.filter { it.givesInsulin }) assertTrue(SourceDraft.of(null).choose(vendor).copy(account = "a.example", secret = "x").request.let { (it as SourceDraft.Request.Login).login.makeSource() is InsulinSource })
    }
}
