package org.bakimgunlugu.core

import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** iOS'taki InsulinTests.swift ile aynı kayıtlar. */
class InsulinTest {
    private val now = Instant.parse("2026-12-23T12:00:00Z")

    private fun log(json: String, limit: Int = 2000) = parseTreatments("[$json]", now.minusSeconds(86_400), now, limit)

    @Test fun `bolusta verilen, istenen ve otomatik`() {
        val result = log("""{"_id":"a","eventType":"Correction Bolus","created_at":"2026-12-23T11:00:00.000Z","insulin":1.8,"programmed":5,"enteredBy":"loop://iPhone","carbs":null},
        {"_id":"b","eventType":"Correction Bolus","created_at":"2026-12-23T14:30:00+03:00","insulin":0.15,"programmed":0.15,"automatic":true},
        {"_id":"c","eventType":"Correction Bolus","created_at":"2026-12-23T10:00:00Z","insulin":0.2,"type":"SMB","isSMB":true},
        {"_id":"d","eventType":"Combo Bolus","created_at":"2026-12-23T09:00:00Z","insulin":"2.5"}
        """)
        assertEquals(listOf("b", "a", "c", "d"), result.boluses.map { it.id })
        assertEquals(listOf("Otomatik bolus", "Bolus", "Otomatik bolus", "Yayma bolus"), result.boluses.map { it.title })
        assertEquals(listOf("0,15 ünite", "1,8 ünite (5 ünite istenmişti)", "0,2 ünite", "2,5 ünite · yayılan kısım dahil olmayabilir"), result.boluses.map { it.amountText })
        assertEquals("loop://iPhone", result.boluses[1].enteredBy)
        assertTrue(!result.incomplete)
    }

    @Test fun `bilinmeyen miktar sıfır gösterilmez`() {
        val result = log("""{"_id":"a","eventType":"Correction Bolus","created_at":"2026-12-23T11:00:00Z","insulin":null,"programmed":3},
        {"_id":"b","eventType":"Bolus","created_at":"2026-12-23T10:00:00Z","insulin":0},
        {"_id":"c","eventType":"Meal Bolus","created_at":"2026-12-23T09:00:00Z","insulin":null,"carbs":40},
        {"_id":"d","eventType":"Note","created_at":"2026-12-23T08:00:00Z","insulin":null}
        """)
        assertEquals(listOf<Double?>(null, null), result.boluses.map { it.units })
        assertEquals("Verilen miktar bilinmiyor (3 ünite istenmişti)", result.boluses[0].amountText)
    }

    @Test fun `silinen, tekrarlanan ve gelecekteki kayıt`() {
        val result = log("""{"_id":"1","syncIdentifier":"x","eventType":"Bolus","created_at":"2026-12-23T11:00:00Z","insulin":1},
        {"_id":"2","syncIdentifier":"x","eventType":"Bolus","created_at":"2026-12-23T11:00:00Z","insulin":1},
        {"_id":"3","eventType":"Bolus","created_at":"2026-12-23T10:00:00Z","insulin":4,"isValid":false},
        {"_id":"4","eventType":"Bolus","created_at":"2026-12-23T13:00:00Z","insulin":4},
        {"_id":"5","eventType":"Bolus","created_at":"2026-12-22T11:59:00Z","insulin":4}
        """)
        assertEquals(listOf("x"), result.boluses.map { it.id })
    }

    @Test fun `yeni bazal eskisinin yerine geçer`() {
        val result = log("""{"_id":"a","eventType":"Temp Basal","created_at":"2026-12-23T11:50:00Z","absolute":0,"duration":30},
        {"_id":"b","eventType":"Temp Basal","created_at":"2026-12-23T11:30:00Z","rate":1.25,"duration":30},
        {"_id":"c","eventType":"Temp Basal","created_at":"2026-12-23T10:00:00Z","percent":-50,"duration":30},
        {"_id":"d","eventType":"Temp Basal","created_at":"2026-12-22T11:45:00Z","absolute":0.8,"duration":30},
        {"_id":"e","eventType":"Temp Basal","created_at":"2026-12-22T11:00:00Z","absolute":0.8,"duration":30}
        """)
        assertEquals(listOf("a", "b", "c", "d"), result.basals.map { it.id })
        assertEquals(listOf("0 ünite/saat", "1,25 ünite/saat", "programlı bazalın %50 kadarı", "0,8 ünite/saat"), result.basals.map { it.rate.text })
        assertEquals(Instant.parse("2026-12-23T11:50:00Z"), result.basals[1].end)
        assertEquals("a", result.currentBasal(now)?.id)
        assertEquals(null, result.currentBasal(now.plusSeconds(20 * 60)))
        assertTrue(result.boluses.isEmpty())
    }

    @Test fun `sıfır süreli kayıt ve pompa durdurma bazalı bitirir`() {
        val cancelled = log("""{"_id":"a","eventType":"Temp Basal","created_at":"2026-12-23T11:55:00Z","duration":0},
        {"_id":"b","eventType":"Temp Basal","created_at":"2026-12-23T11:40:00Z","absolute":2,"duration":60}
        """)
        assertEquals(null, cancelled.currentBasal(now))
        assertEquals(listOf<Instant?>(Instant.parse("2026-12-23T11:55:00Z")), cancelled.basals.map { it.end })

        val suspended = """{"_id":"b","eventType":"Suspend Pump","created_at":"2026-12-23T11:50:00Z"},
        {"_id":"a","eventType":"Temp Basal","created_at":"2026-12-23T11:40:00Z","absolute":2,"duration":60}
        """
        assertEquals<BasalRate?>(BasalRate.Suspended, log(suspended).currentBasal(now)?.rate)
        val resumed = log("""{"_id":"c","eventType":"Resume Pump","created_at":"2026-12-23T11:58:00Z"},""" + suspended)
        assertEquals(null, resumed.currentBasal(now))
        assertEquals(Instant.parse("2026-12-23T11:58:00Z"), resumed.basals.firstOrNull()?.end)
    }

    @Test fun `eksik liste belirtilir`() {
        val bolus = """{"_id":"a","eventType":"Bolus","created_at":"2026-12-23T11:00:00Z","insulin":1}"""
        assertTrue(log(bolus, limit = 1).incomplete)
        val undated = log("""{"_id":"a","eventType":"Bolus","created_at":"dün","insulin":1}""")
        assertTrue(undated.incomplete && undated.boluses.isEmpty())
        assertSourceError(SourceError.SERVICE_CHANGED) { log("<") }
    }

    @Test fun `insülin isteği ve yetki`() {
        val fake = Fake("[]" to 200, "" to 401)
        val source = NightscoutClient(NightscoutLogin.parse("ornek.example", "okuma-1")!!, fake)
        val to = now.plusSeconds(1)
        val empty = source.insulin(now, to)
        assertEquals(InsulinLog(emptyList(), emptyList(), incomplete = false, empty.from, empty.to), empty)
        assertEquals(now to to, empty.from to empty.to)
        val url = fake.requests[0].url
        assertTrue(url.startsWith("https://ornek.example/api/v1/treatments.json?find%5Bcreated_at%5D%5B%24gte%5D=2026-12-23T00%3A00%3A00Z&find%5Bcreated_at%5D%5B%24lte%5D=2026-12-24T00%3A00%3A01Z&count="))
        assertTrue(url.endsWith("&count=2000&token=okuma-1"))
        assertEquals(null, fake.requests[0].body)
        assertSourceError(SourceError.BAD_LOGIN) { source.insulin(now, to) }
    }

    @Test fun `siteye yazan uygulama durduysa sonrası bilinmiyor sayılır`() {
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val login = NightscoutLogin.parse("ornek.example", "")!!
        fun ago(minutes: Long) = now.minusSeconds(minutes * 60)
        fun status(minutes: Long) = """[{"created_at":"${ago(minutes)}","loop":{}}]""" to 200
        fun sugar(minutes: Long) = """[{"date":${ago(minutes).toEpochMilli()},"sgv":120}]""" to 200
        fun bolus(minutes: Long) = """[{"_id":"a","eventType":"Bolus","created_at":"${ago(minutes)}","insulin":1}]""" to 200
        val none = "[]" to 200
        fun until(vararg replies: Pair<String, Int>) = NightscoutClient(login, Fake(*replies)).insulin(ago(1440), now).to
        assertEquals(now, until(none, status(4), none))
        // Döngü durduysa şekerin sürmesi dozların geldiğini göstermez.
        assertEquals(ago(40), until(none, status(40), none))
        assertEquals(ago(20), until(bolus(20), none, status(40)))
        // Köprüyle gelen kayıtta durum yazılmaz.
        assertEquals(now, until(bolus(200), none, none, sugar(6)))
        assertEquals(ago(50), until(bolus(200), none, none, sugar(50)))
        assertEquals(ago(1440), until(none, none, none, none))
    }

    @Test fun `günlüğe eksik liste ve kesin olmayan miktar gönderilmez`() {
        val records = """{"_id":"a","eventType":"Correction Bolus","created_at":"2026-12-23T11:00:00Z","insulin":1.8,"programmed":5},
        {"_id":"b","eventType":"Correction Bolus","created_at":"2026-12-23T10:30:00Z","insulin":0.15,"automatic":true},
        {"_id":"c","eventType":"Combo Bolus","created_at":"2026-12-23T10:00:00Z","insulin":2.5},
        {"_id":"d","eventType":"Bolus","created_at":"2026-12-23T09:00:00Z","programmed":3},
        {"_id":"e","eventType":"Bolus","created_at":"2026-12-23T12:03:00Z","insulin":1},
        {"_id":"f","eventType":"Temp Basal","created_at":"2026-12-23T11:30:00Z","absolute":1.25,"duration":20},
        {"_id":"g","eventType":"Temp Basal","created_at":"2026-12-22T11:50:00Z","absolute":1,"duration":30},
        {"_id":"h","eventType":"Suspend Pump","created_at":"2026-12-23T11:55:00Z"},
        {"_id":"i","eventType":"Temp Basal","created_at":"2026-12-23T08:00:00Z","percent":-50,"duration":30}"""
        val sent = log(records).forDiary("Nightscout")!!
        assertEquals(PumpEvents.Source("loop", "Nightscout"), sent.source)
        assertEquals("2026-12-22T12:00:00Z" to "2026-12-23T12:00:00Z", sent.from to sent.to)
        assertEquals(
            listOf(
                PumpEvents.Item("a", "bolus", "2026-12-23T11:00:00Z", requestedUnits = 5.0, deliveredUnits = 1.8),
                PumpEvents.Item("b", "microbolus", "2026-12-23T10:30:00Z", deliveredUnits = 0.15),
                PumpEvents.Item("c", "bolus", "2026-12-23T10:00:00Z", requestedUnits = 2.5),
                PumpEvents.Item("d", "bolus", "2026-12-23T09:00:00Z", requestedUnits = 3.0),
                PumpEvents.Item("h", "basal", "2026-12-23T11:55:00Z", rateUnitsPerHour = 0.0),
                PumpEvents.Item("f", "basal", "2026-12-23T11:30:00Z", "2026-12-23T11:50:00Z", rateUnitsPerHour = 1.25),
                PumpEvents.Item("i", "basal", "2026-12-23T08:00:00Z", "2026-12-23T08:30:00Z"),
            ),
            sent.events,
        )
        assertEquals(null, log(records, limit = 9).forDiary("Nightscout"))
    }

    @Test fun `yalnız Nightscout insülin verir`() {
        assertTrue(NightscoutLogin.parse("ornek.example", "")!!.makeSource() is InsulinSource)
        assertFalse(DexcomLogin("a", "b", DexcomRegion.OUTSIDE_US).makeSource() is InsulinSource)
    }
}
