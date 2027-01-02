package org.bakimgunlugu.core

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ForecastTest {
    private val now = Instant.parse("2026-12-23T10:00:00Z")
    private fun at(minutesAgo: Long, value: Int) = GlucoseReading(now.minusSeconds(minutesAgo * 60), value, null)
    private val rising = listOf(at(17, 140), at(12, 146), at(7, 152), at(2, 158))
    private fun loop(start: Long, values: List<Double>, lastRun: Long = 1) =
        LoopStatus(now.minusSeconds(lastRun * 60), false, null, null, null, null, LoopStatus.Predicted(now.minusSeconds(start * 60), values))
    private fun diary(minutesAgo: Long, value: Int) =
        Forecast("records", Forecast.Start(formatIso(now.minusSeconds(minutesAgo * 60)), value), listOf(Forecast.Point(60, 120, 90, 150)), listOf("yön"))

    @Test fun `ortak örnekler sunucuyla aynı sonucu verir`() {
        for (case in Json.parseToJsonElement(File("../../contract/forecast-cases.json").readText()).jsonArray.map { it.jsonObject }) {
            val readings = case.getValue("readings").jsonArray.map { at(it.jsonArray[0].jsonPrimitive.int.toLong(), it.jsonArray[1].jsonPrimitive.int) }
            val expected = case.getValue("points").jsonArray.map { p -> p.jsonArray.map { it.jsonPrimitive.int } }
            assertEquals(expected, trendForecast(readings, now).points.map { listOf(it.minutes, it.mgDl, it.low, it.high) }, case.getValue("name").toString())
        }
    }

    @Test fun `günlüğün tahmini yalnız ekrandaki son ölçümden başlıyorsa kullanılır`() {
        assertEquals("records", chosenForecast(rising, now, null, diary(2, 158)).method)
        for (other in listOf(diary(7, 158), diary(2, 160), null)) {
            val shown = chosenForecast(rising, now, null, other)
            assertEquals("trend", shown.method)
            assertEquals(30, shown.minutes)
            assertEquals(1, shown.missing.size)
        }
    }

    @Test fun `Loop'un kendi tahmini önce gelir, durmuşsa kullanılmaz`() {
        val own = loop(2, List(73) { 158.0 - it })
        val shown = chosenForecast(rising, now, own, diary(2, 158))
        assertEquals("loop", shown.method)
        assertEquals(120, shown.minutes)
        assertEquals(Forecast.Point(5, 157, 157, 157), shown.points.first())
        assertTrue(shown.notes().first().startsWith("Loop'un kendi tahmini"))
        assertEquals("records", chosenForecast(rising, now, loop(20, List(73) { 158.0 }), diary(2, 158)).method)
        assertEquals("records", chosenForecast(rising, now, own.copy(lastRun = now.minusSeconds(1000)), diary(2, 158)).method)
    }

    @Test fun `düşük veya eski ölçümde hiçbir kaynaktan tahmin çizilmez`() {
        for (readings in listOf(listOf(at(12, 80), at(7, 74), at(2, 69)), listOf(at(21, 140), at(16, 140), at(11, 140)), emptyList())) {
            val last = readings.lastOrNull()
            val shown = chosenForecast(readings, now, loop(2, List(20) { 150.0 }), diary(2, last?.mgdl ?: 100))
            assertEquals("none", shown.method)
            assertNull(shown.warning())
            assertTrue(shown.notes().single().startsWith("Şu an çizilmiyor"))
        }
    }

    @Test fun `70 altına inen tahmin uyarır`() {
        val forecast = trendForecast(listOf(at(10, 110), at(5, 92), at(0, 75)), now)
        assertEquals("Tahmin 5 dakika içinde 70'in altına iniyor. Hızlı karbonhidratı hazırlayın ve yeniden ölçün.", forecast.warning())
        assertNull(trendForecast(rising, now).warning())
    }

    @Test fun `Loop'un tahmini durum kaydından okunur, başarısız çalışmanınki okunmaz`() {
        fun run(time: String, extra: String) = """{"created_at":"$time","loop":{"timestamp":"$time","predicted":{"startDate":"$time","values":[150,152.5]}$extra}}"""
        val status = parseLoopStatus("[${run("2026-12-23T09:58:00Z", ",\"failureReason\":\"x\"")},${run("2026-12-23T09:53:00Z", "")}]", "[]", now)
        assertEquals(LoopStatus.Predicted(Instant.parse("2026-12-23T09:53:00Z"), listOf(150.0, 152.5)), status.predicted)
        val broken = """[{"created_at":"2026-12-23T09:58:00Z","loop":{"timestamp":"2026-12-23T09:58:00Z","predicted":{"startDate":"2026-12-23T09:58:00Z","values":[150,null]}}}]"""
        assertNull(parseLoopStatus(broken, "[]", now).predicted)
    }

    @Test fun `geçmiş 48 saati tutar, kaynağın verdiği aralıkta onunki geçerlidir`() {
        val old = GlucoseHistory("a").add(listOf(at(60 * 50, 90), at(60 * 47, 100), at(60 * 20, 110), at(60, 120)), now)
        assertEquals(listOf(100, 110, 120), old.readings.map { it.mgdl })
        // Kaynak son 24 saatte 20 saat önceki ölçümü artık vermiyor.
        val next = old.add(listOf(at(60 * 23, 105), at(0, 130)), now)
        assertEquals(listOf(100, 105, 130), next.readings.map { it.mgdl })
        assertEquals(next, next.add(emptyList(), now))
        assertEquals(47, chartHours(next.readings, 24, now))
        assertEquals(24, chartHours(listOf(at(60, 100)), 24, now))
        assertEquals(12, chartHours(emptyList(), 12, now))
    }

    @Test fun `geçmişin sahibi hesap ve kişidir`() {
        val a = GlucoseHistory.owner(NightscoutLogin.parse("https://a.example", "")!!)
        assertNotEquals(a, GlucoseHistory.owner(NightscoutLogin.parse("https://b.example", "")!!))
        assertTrue("example" !in a)
    }

    @Test fun `görünen aralık günüyle yazılır`() {
        fun span(from: String, to: String) = formatSpan(Instant.parse(from), Instant.parse(to), now, ZoneOffset.ofHours(3))
        assertEquals("Bugün 10:20–13:00", span("2026-12-23T07:20:00Z", "2026-12-23T10:00:00Z"))
        assertEquals("Dün 22:10 – bugün 02:10", span("2026-12-22T19:10:00Z", "2026-12-22T23:10:00Z"))
        assertEquals("Dün 10:00–14:00", span("2026-12-22T07:00:00Z", "2026-12-22T11:00:00Z"))
        assertEquals("21 Aralık 22:10 – dün 02:10", span("2026-12-21T19:10:00Z", "2026-12-21T23:10:00Z"))
    }
}
