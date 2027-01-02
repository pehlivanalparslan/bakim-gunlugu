package org.bakimgunlugu.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.bakimgunlugu.core.GlucoseLevel.HIGH
import org.bakimgunlugu.core.GlucoseLevel.IN_RANGE
import org.bakimgunlugu.core.GlucoseLevel.LOW
import org.bakimgunlugu.core.GlucoseLevel.URGENT

class GlucoseLimitsTest {
    private val own = GlucoseLimits.of(Target(80, 140, 70))

    @Test fun `düzey kişinin aralığından çıkar`() {
        assertEquals(listOf(URGENT, LOW, LOW, IN_RANGE, IN_RANGE, HIGH, HIGH), listOf(69, 70, 79, 80, 140, 141, 400).map(own::level))
        assertEquals(listOf(URGENT, IN_RANGE, IN_RANGE, HIGH), listOf(69, 70, 180, 181).map(GlucoseLimits.GENERAL::level))
        // Alt sınır 60 olsa da 70 altı vurgulu kalır.
        assertEquals(listOf(URGENT, URGENT, URGENT, IN_RANGE), listOf(59, 60, 69, 70).map(GlucoseLimits.of(Target(60, 180, 70))::level))
    }

    @Test fun `hangi aralığın kullanıldığı yazar`() {
        assertEquals("80–140 mg/dL, belirlediğiniz hedef aralıktır.", own.note)
        assertEquals("70–180 mg/dL genel aralıktır, kişisel hedef değildir.", GlucoseLimits.GENERAL.note)
        assertEquals(listOf(HIGH, LOW, URGENT), own.levels)
        assertEquals(listOf(HIGH, URGENT), GlucoseLimits.GENERAL.levels)
    }

    @Test fun `eğri sınırlarda bölünür`() {
        val points = listOf(CurvePoint(0.0, 120.0), CurvePoint(1.0, 160.0), CurvePoint(2.0, 60.0), CurvePoint(3.0, 50.0, 1))
        val pieces = levelPieces(points, own)
        assertEquals(listOf(IN_RANGE, HIGH, IN_RANGE, LOW, URGENT), pieces.map { it.level })
        assertEquals(listOf(0.5 to 140.0, 1.0 to 160.0, 1.2 to 140.0), pieces[1].points.map { it.x to it.value })
        // Komşu parçalar aynı noktada buluşur; boşluğun ötesine geçilmez.
        pieces.zipWithNext { a, b -> assertEquals(a.points.last(), b.points.first()) }
        assertEquals(points[2], pieces.last().points.last())
        assertTrue(levelPieces(points.take(1), own).isEmpty())
    }
}
