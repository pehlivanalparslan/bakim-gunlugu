package org.bakimgunlugu.core

import kotlinx.serialization.Serializable

/** Kişi kendi aralığını belirlemediyse kullanılan genel aralık. */
val GENERAL_RANGE = 70..180

/** Ölçümün aralığa göre yeri. Renk, işaret ve ekran okuyucu metni yalnız buradan çıkar. */
enum class GlucoseLevel(private val key: String?) {
    /** 70 mg/dL altı; kişinin alt sınırı daha düşük olsa da değişmez. */
    URGENT(trKey("70 mg/dL altı")), LOW(trKey("Aralığın altı")), IN_RANGE(null), HIGH(trKey("Aralığın üstü"));

    /** Aralıktaki değer için ek söz yoktur. */
    val text get() = key?.let(::trOf)
}

/**
 * Grafiklerin aralığı: kişinin belirlediği hedef, belirlemediyse 70–180 genel aralığı. İki sınır da aralığa dahildir.
 * iOS'taki karşılığı: GlucoseLimits.swift.
 */
@Serializable
data class GlucoseLimits(val low: Int, val high: Int, val personal: Boolean) {
    fun level(value: Double) = when {
        value < URGENT -> GlucoseLevel.URGENT
        value < low -> GlucoseLevel.LOW
        value > high -> GlucoseLevel.HIGH
        else -> GlucoseLevel.IN_RANGE
    }

    fun level(value: Int) = level(value.toDouble())

    /** Genel aralıkta alt sınır zaten 70'tir; "aralığın altı" ayrıca gösterilmez. */
    val levels get() = listOfNotNull(GlucoseLevel.HIGH, GlucoseLevel.LOW.takeIf { low > URGENT }, GlucoseLevel.URGENT)
    val text get() = "$low–$high mg/dL"

    /** Hangi aralığın kullanıldığı her grafiğin yanında yazar. */
    val note get() = if (personal) tr("{0}–{1} mg/dL, belirlediğiniz hedef aralıktır.", low, high) else tr("70–180 mg/dL genel aralıktır, kişisel hedef değildir.")

    companion object {
        val URGENT = GENERAL_RANGE.first
        val GENERAL = of(null)
        fun of(target: Target?) = GlucoseLimits(target?.lowMgDl ?: GENERAL_RANGE.first, target?.highMgDl ?: GENERAL_RANGE.last, target != null)
    }
}

/** Değer ekseni her grafikte aynıdır. Dışındaki değer kenarda kalır; sayısı her zaman yanında yazar. */
val CHART_TICKS = listOf(0, 100, 200, 300, 400)
val CHART_SCALE = CHART_TICKS.first().toDouble()..CHART_TICKS.last().toDouble()

/** Eğrinin tek bir düzeyde kalan parçası. */
data class LevelPiece(val level: GlucoseLevel, val points: List<CurvePoint>)

/** Birleşik eğriyi sınırları kestiği yerden böler; komşu parçalar kesişme noktasını paylaşır. Boşluklar birleştirilmez, tek kalan ölçüm parça olmaz. */
fun levelPieces(points: List<CurvePoint>, limits: GlucoseLimits): List<LevelPiece> {
    val cuts = setOf(GlucoseLimits.URGENT, limits.low, limits.high).map { it.toDouble() }.sorted()
    val pieces = mutableListOf<Pair<GlucoseLevel, MutableList<CurvePoint>>>()
    points.zipWithNext { a, b ->
        if (a.segment != b.segment) return@zipWithNext
        val crossed = cuts.filter { minOf(a.value, b.value) < it && it < maxOf(a.value, b.value) }.let { if (a.value < b.value) it else it.reversed() }
            .map { CurvePoint(a.x + (b.x - a.x) * (it - a.value) / (b.value - a.value), it, a.segment) }
        (listOf(a) + crossed + b).zipWithNext { from, to ->
            val level = limits.level((from.value + to.value) / 2)
            val last = pieces.lastOrNull()
            if (last?.first == level && last.second.last() == from) last.second += to else pieces += level to mutableListOf(from, to)
        }
    }
    return pieces.map { LevelPiece(it.first, it.second) }
}
