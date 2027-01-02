package org.bakimgunlugu.core

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class LiveLookTest {
    private val now = Instant.parse("2026-12-23T10:42:00Z")
    private val turkey = ZoneOffset.ofHours(3)
    private fun reading(minutesAgo: Long, value: Int, trend: Trend? = Trend.SLIGHT_UP) = GlucoseReading(now.minusSeconds(minutesAgo * 60), value, trend)
    private fun expected(name: String) = File("../../contract/expected/$name.json").readText()

    @Test fun `durum ve başlık`() {
        assertEquals(LiveTone.EMPTY, LiveTone.of(null, now))
        assertEquals(LiveTone.CURRENT, LiveTone.of(reading(2, 70), now))
        assertEquals(LiveTone.LOW, LiveTone.of(reading(2, 69), now))
        assertEquals(LiveTone.CURRENT, LiveTone.of(reading(2, 260), now))
        // Eski düşük değer "şu an düşük" gibi gösterilmez.
        assertEquals(LiveTone.STALE, LiveTone.of(reading(20, 58), now))
        assertEquals("Güncel değil", liveTitle(reading(20, 58, Trend.DOWN), now))
        assertTrue(lastReadingText(reading(20, 58, Trend.DOWN)).startsWith("Son: 58 mg/dL, "))
        assertEquals("Düşük, hızlı düşüyor", liveTitle(reading(1, 58, Trend.DOWN), now))
        assertEquals("Yön bilinmiyor", liveTitle(reading(1, 120, null), now))
        assertEquals("Hızlı yükseliyor", liveTitle(reading(1, 120, Trend.UP), now))
    }

    @Test fun `eğri boşluğunu doldurmaz ve pencere dışını çizmez`() {
        val curve = liveCurve(listOf(reading(400, 90), reading(60, 100), reading(55, 104), reading(50, 108), reading(5, 120), reading(0, 130)), 6, now)
        assertEquals(listOf(100.0, 104.0, 108.0, 120.0, 130.0), curve.map { it.value })
        assertEquals(curve[0].segment, curve[2].segment)
        assertNotEquals(curve[2].segment, curve[3].segment)
        assertEquals(1.0, curve.last().x)
    }

    @Test fun `kadran ve saatler yerel saattedir`() {
        val dial = dialCurve(listOf(reading(23 * 60, 90), reading(13 * 60 + 42, 100), reading(0, 130)), now, turkey)
        assertEquals(listOf(100.0, 130.0), dial.map { it.value })
        assertEquals(0.0, dial[0].x)
        assertTrue(abs(dial[1].x - (13 + 42.0 / 60) / 24) < 0.0001)
        assertEquals(listOf("08:00", "10:00", "12:00"), liveHours(6, 2, now, turkey).map { it.second })
    }

    @Test fun `günün toplamları yalnız kişisel günlükte ve bugün için`() {
        val view = parseDay(expected("day-2026-12-23"))
        assertTrue(liveFacts(view, false, now).isEmpty())
        assertTrue(liveFacts(view, true, now.plusSeconds(86_400)).isEmpty())
        assertTrue(liveFacts(null, true, now).isEmpty())
        assertEquals(2, liveFacts(view, true, now).size)
        assertEquals(listOf(false), liveFacts(view.copy(hidden = listOf("meals")), true, now).map { it.meal })
    }

    @Test fun `gün bölümleri hiçbir kaydı düşürmez`() {
        for (day in 20..23) for (filter in Filter.entries) {
            val view = parseDay(expected("day-2026-12-$day"))
            val items = toItems(view.events, filter)
            val parts = dayParts(view, items, filter)
            assertEquals(items.map { it.key }, parts.flatMap { it.items }.map { it.key }, "$day $filter")
            assertTrue(parts.flatMap { it.curve }.all { it.x in 0.0..1.0 })
            if (filter == Filter.MEAL || filter == Filter.INSULIN) assertTrue(parts.all { it.items.isNotEmpty() })
        }
    }

    @Test fun `yüz parça tam dağıtılır`() {
        val report = Json { ignoreUnknownKeys = true }.decodeFromString<Report>(expected("report-14"))
        val shares = hundredShares(report.bands)
        assertEquals(100, shares.size)
        report.bands.filter { it.percent > 0 }.forEach { band -> assertTrue(abs(shares.count { it == band.code } - band.percent) <= 1) }
        assertTrue(hundredShares(emptyList()).isEmpty())
    }

    @Test fun `bilinmeyen tasarım varsayılana döner`() {
        assertEquals(Design.UFUK, Design.named(null))
        assertEquals(Design.UFUK, Design.named("yeni"))
        assertEquals(Design.DAMLA, Design.named("damla"))
    }
}
