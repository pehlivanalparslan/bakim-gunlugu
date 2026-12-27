package org.bakimgunlugu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import org.bakimgunlugu.core.CHART_SCALE
import org.bakimgunlugu.core.CHART_TICKS
import org.bakimgunlugu.core.CurvePoint
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.GlucoseLevel
import org.bakimgunlugu.core.GlucoseLimits
import org.bakimgunlugu.core.levelPieces

/** Birleşik parçalar; tek kalan ölçüm de bir parçadır. */
private fun List<CurvePoint>.runs(): List<List<CurvePoint>> {
    val runs = mutableListOf<MutableList<CurvePoint>>()
    forEach { if (runs.lastOrNull()?.last()?.segment == it.segment) runs.last() += it else runs += mutableListOf(it) }
    return runs
}

private fun line(points: List<Offset>, close: Boolean = false) = Path().apply {
    points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    // Tek kalan ölçüm yuvarlak uçla nokta olarak görünür.
    if (points.size == 1) lineTo(points[0].x + 0.01f, points[0].y)
    if (close) close()
}

/** Değerin yükseklikteki payı, 0 üst kenar. Aralık dışındaki değer kenarda kalır; sayısı her zaman yanında yazar. */
internal fun level(value: Double, range: ClosedFloatingPointRange<Double>) =
    ((range.endInclusive - value.coerceIn(range)) / (range.endInclusive - range.start)).toFloat()

private fun round(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** Eğrinin aralık dışındaki renkleri. */
@Composable
private fun curveColors(design: Design): (GlucoseLevel) -> Color {
    val (curve, high) = Tint.of("curve", design) to Tint.of("curveHigh", design)
    val (low, urgent) = Tint.of("curveLow", design) to Tint.of("curveUrgent", design)
    return { when (it) { GlucoseLevel.URGENT -> urgent; GlucoseLevel.LOW -> low; GlucoseLevel.HIGH -> high; GlucoseLevel.IN_RANGE -> curve } }
}

private fun DrawScope.scaleLines(color: Color, y: (Int) -> Float) =
    CHART_TICKS.drop(1).forEach { drawLine(color, Offset(0f, maxOf(y(it), 0.5f)), Offset(size.width, maxOf(y(it), 0.5f)), 1.dp.toPx(), alpha = 0.18f) }

/** 100, 200, 300 ve 400 mg/dL çizgilerinin değerlerini sağ kenarda, çizginin altına yazar. */
@Composable
private fun scaleNumbers(shown: Boolean, color: Color): DrawScope.((Int) -> Float) -> Unit {
    if (!shown) return {}
    val measurer = rememberTextMeasurer()
    val style = Type.style(12, 600).capped().copy(color = color)
    return { y -> CHART_TICKS.drop(1).forEach { v -> measurer.measure("$v", style).let { drawText(it, topLeft = Offset(size.width - it.size.width - 6.dp.toPx(), y(v) + 1.dp.toPx())) } } }
}

/**
 * Ufuk: eğrinin altı zemin, aralığın üstü sarı tepe örtüsü, altı kırmızı dolgu. Son nokta yalnız güncel ölçümde işaretlenir.
 * [lines]: sınırların noktalı çizgileri ve 100, 200, 300 mg/dL çizgileri; [numbers]: çizgilerin değerleri.
 */
@Composable
internal fun Terrain(
    points: List<CurvePoint>, limits: GlucoseLimits, modifier: Modifier, range: ClosedFloatingPointRange<Double> = CHART_SCALE, lineWidth: Dp = 4.dp, lines: Boolean = true, numbers: Boolean = false,
    marksLatest: Boolean = true, design: Design = AppDesign.current, ground: Color = Tint.of("ground", design), limit: Color = Tint.of("onSky", design),
) {
    val color = curveColors(design)
    val curve = color(GlucoseLevel.IN_RANGE)
    val number = scaleNumbers(numbers, limit)
    Canvas(modifier.fillMaxWidth()) {
        fun place(p: CurvePoint) = Offset(p.x.toFloat() * size.width, level(p.value, range) * size.height)
        fun area(run: List<Offset>, edge: Float) = line(run + Offset(run.last().x, edge) + Offset(run.first().x, edge), true)
        fun y(value: Int) = level(value.toDouble(), range) * size.height
        val (high, low, urgent) = Triple(y(limits.high), y(maxOf(limits.low, GlucoseLimits.URGENT)), y(GlucoseLimits.URGENT))
        val runs = points.runs().map { it.map(::place) }
        runs.forEach { run ->
            drawPath(area(run, size.height), ground)
            clipRect(bottom = high) { drawPath(area(run, size.height), color(GlucoseLevel.HIGH)) }
            clipRect(top = low, bottom = urgent) { drawPath(area(run, 0f), color(GlucoseLevel.LOW)) }
            clipRect(top = urgent) { drawPath(area(run, 0f), color(GlucoseLevel.URGENT)) }
        }
        if (lines) {
            scaleLines(limit, ::y)
            for (y in listOf(high, y(limits.low))) {
                drawLine(limit, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 5.dp.toPx())), alpha = 0.6f)
            }
        }
        runs.forEach { drawPath(line(it), curve, style = round(lineWidth.toPx())) }
        if (marksLatest) points.lastOrNull()?.let {
            drawCircle(curve, lineWidth.toPx() * 2.6f, place(it))
            drawCircle(color(limits.level(it.value)).takeIf { c -> c != curve } ?: ground, lineWidth.toPx() * 1.4f, place(it))
        }
        number(::y)
    }
}

/** Kadran: 24 saat, 12:00 üstte; noktaların `x` değeri günün saatidir. Açık halka kişinin aralığı, ince halkalar 100, 200, 300 ve 400 mg/dL'dir. */
@Composable
internal fun Dial(
    points: List<CurvePoint>, limits: GlucoseLimits, modifier: Modifier, lineWidth: Dp = 5.dp, ticks: Boolean = true, marksLatest: Boolean = true,
    design: Design = AppDesign.current, face: Color = Tint.of("ground", design), ring: Color = Tint.of("ridge", design),
) {
    val color = curveColors(design)
    val curve = color(GlucoseLevel.IN_RANGE)
    Canvas(modifier.aspectRatio(1f)) {
        val radius = size.minDimension / 2
        // Merkezden uzaklık, yarıçapın payı olarak.
        fun distance(value: Double) = (0.44 + value.coerceIn(CHART_SCALE) / 400 * 0.46).toFloat()
        fun spot(day: Double, far: Float) = ((day - 0.5) * 2 * PI).let { Offset(center.x + far * sin(it).toFloat(), center.y - far * cos(it).toFloat()) }
        fun place(p: CurvePoint) = spot(p.x, distance(p.value) * radius)
        drawCircle(face, radius)
        val (low, high) = distance(limits.low.toDouble()) to distance(limits.high.toDouble())
        drawCircle(ring, (low + high) / 2 * radius, style = Stroke((high - low) * radius))
        CHART_TICKS.drop(1).forEach { drawCircle(curve, distance(it.toDouble()) * radius, style = Stroke(1.dp.toPx()), alpha = 0.22f) }
        if (ticks) for (hour in 0..23) {
            val main = hour % 6 == 0
            drawLine(curve, spot(hour / 24.0, radius * if (main) 0.93f else 0.955f), spot(hour / 24.0, radius * 0.99f), (if (main) 3.dp else 1.5.dp).toPx(), alpha = if (main) 1f else 0.55f)
        }
        val width = lineWidth.toPx()
        points.runs().forEach { drawPath(line(it.map(::place)), curve, style = round(width)) }
        // 70 altı daha kalındır ve açık kenarla ayrılır.
        levelPieces(points, limits).filter { it.level != GlucoseLevel.IN_RANGE }.forEach { piece ->
            val path = line(piece.points.map(::place))
            if (piece.level == GlucoseLevel.URGENT) drawPath(path, curve, style = round(width * 3.2f))
            drawPath(path, color(piece.level), style = round(width * if (piece.level == GlucoseLevel.URGENT) 2.4f else 1.8f))
        }
        if (marksLatest) points.lastOrNull()?.let {
            drawLine(curve, spot(it.x, radius * 0.46f), spot(it.x, radius * 0.99f), 2.dp.toPx())
            drawCircle(face, width * 2, place(it))
            drawCircle(curve, width * 1.6f, place(it))
            drawCircle(color(limits.level(it.value)), width * 1.1f, place(it))
        }
    }
}

/** Damla: her ölçüm bir nokta; aralığın üstü yukarı, altı aşağı bakan üçgendir. */
@Composable
internal fun DotCurve(
    points: List<CurvePoint>, limits: GlucoseLimits, modifier: Modifier, range: ClosedFloatingPointRange<Double> = CHART_SCALE, dot: Dp = 2.6.dp, marksLatest: Boolean = true, numbers: Boolean = false,
    design: Design = AppDesign.current, band: Color = Tint.of("ridge", design), line: Color = Tint.of("curve", design),
) {
    val color = curveColors(design)
    val number = scaleNumbers(numbers, line)
    Canvas(modifier.fillMaxWidth()) {
        val inset = 9.dp.toPx()
        val r = dot.toPx()
        fun y(value: Double) = level(value, range) * size.height
        fun place(p: CurvePoint) = Offset(inset + p.x.toFloat() * (size.width - 2 * inset), y(p.value))
        drawRoundRect(band, Offset(0f, y(limits.high.toDouble())), Size(size.width, y(limits.low.toDouble()) - y(limits.high.toDouble())), CornerRadius(6.dp.toPx()))
        scaleLines(line) { y(it.toDouble()) }
        points.runs().forEach { run ->
            drawPath(line(run.map(::place)), line, style = Stroke(1.5.dp.toPx()))
            run.forEach { p ->
                val at = place(p)
                val kind = limits.level(p.value)
                if (kind == GlucoseLevel.IN_RANGE) drawCircle(line, r, at) else {
                    val up = if (kind == GlucoseLevel.HIGH) -1 else 1
                    val side = if (kind == GlucoseLevel.URGENT) r * 1.5f else r
                    val mark = line(listOf(Offset(at.x, at.y + up * side * 2), Offset(at.x + side * 1.8f, at.y - up * side * 1.2f), Offset(at.x - side * 1.8f, at.y - up * side * 1.2f)), true)
                    // Kenar çizgisi, sarı ve kırmızıyı her renkli katta ayırır.
                    drawPath(mark, line, style = round(side * 0.8f))
                    drawPath(mark, color(kind))
                }
            }
        }
        if (marksLatest) points.lastOrNull()?.let {
            drawCircle(line, r * 3, place(it))
            val kind = limits.level(it.value)
            if (kind != GlucoseLevel.IN_RANGE) drawCircle(color(kind), r * 2.1f, place(it))
        }
        number { y(it.toDouble()) }
    }
}

internal enum class Mood { CALM, ALERT, UNKNOWN }

private val DropPath = Path().apply {
    moveTo(52f, 3f)
    cubicTo(60f, 20f, 100f, 48f, 100f, 78f)
    cubicTo(100f, 104f, 78f, 122f, 52f, 122f)
    cubicTo(26f, 122f, 4f, 104f, 4f, 78f)
    cubicTo(4f, 48f, 44f, 20f, 52f, 3f)
    close()
}

/** 104×125 ölçüsündeki damla; [height] piksel yüksekliğe küçülür. */
internal fun DrawScope.drop(color: Color, at: Offset, height: Float) {
    val k = height / 125
    drawContext.canvas.save()
    drawContext.canvas.translate(at.x, at.y)
    scale(k, k, Offset.Zero) { drawPath(DropPath, color) }
    drawContext.canvas.restore()
}

/** Damla karakteri. Durum her zaman yanında yazar; yüz tek başına anlam taşımaz. */
@Composable
internal fun DropCharacter(modifier: Modifier, mood: Mood = Mood.CALM, fill: Color, face: Color, pupil: Color) = Canvas(modifier) {
    val k = min(size.width / 104, size.height / 125)
    scale(k, k, Offset.Zero) {
        drawPath(DropPath, fill)
        fun oval(x: Float, y: Float, w: Float, h: Float, color: Color) = drawOval(color, Offset(x - w, y - h), Size(w * 2, h * 2))
        fun bar(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(face, Offset(x1, y1), Offset(x2, y2), 3.6f, StrokeCap.Round)
        when (mood) {
            Mood.CALM -> {
                for (x in listOf(38f, 66f)) {
                    oval(x, 72f, 8f, 9.5f, face)
                    oval(x + 2, 73f, 4.2f, 4.2f, pupil)
                }
                drawPath(Path().apply { moveTo(44f, 91f); quadraticTo(52.5f, 99f, 61f, 91f) }, face, style = Stroke(3.6f, cap = StrokeCap.Round))
            }
            Mood.ALERT -> {
                for (x in listOf(37f, 67f)) {
                    oval(x, 70f, 10f, 12f, face)
                    oval(x + 1, 71f, 5f, 5f, pupil)
                }
                bar(27f, 53f, 42f, 50f)
                bar(77f, 53f, 62f, 50f)
                oval(52f, 95f, 6f, 6.5f, face)
            }
            Mood.UNKNOWN -> {
                bar(29f, 72f, 46f, 72f)
                bar(58f, 72f, 75f, 72f)
                bar(44f, 93f, 60f, 93f)
            }
        }
    }
}

/** Örnek gün: sabah yükselen, sonra inen eğri. */
private val sample = listOf(118, 104, 88, 64, 72, 96, 110, 118, 160, 204, 176, 150, 128, 112, 124, 142).mapIndexed { i, v -> CurvePoint(i / 15.0, v.toDouble()) }

/** Tasarımın canlı ekranının küçük çizimi. */
@Composable
internal fun DesignPreview(design: Design, modifier: Modifier) {
    val density = LocalDensity.current
    // Çizimdeki yazı büyük yazı ayarında taşmasın.
    CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
        BoxWithConstraints(modifier.clip(RoundedCornerShape(18.dp)).background(Tint.of("sky", design)).clearAndSetSemantics {}) {
            val room = maxWidth
            @Composable
            fun Value(size: Int, color: String, at: Modifier) = Text("142", at, Tint.of(color, design), style = Type.style(size, 600, 1.1, number = true, design = design))
            when (design) {
                Design.UFUK -> {
                    Box(Modifier.offset(room - 36.dp, 18.dp).size(20.dp).background(Tint.of("sun", design), CircleShape))
                    Value(30, "onSky", Modifier.padding(start = 10.dp, top = 12.dp))
                    Terrain(sample.map { it.copy(x = it.x * 0.88) }, GlucoseLimits.GENERAL, Modifier.align(Alignment.BottomCenter).height(80.dp), -40.0..230.0, 2.dp, lines = false, design = design)
                }
                Design.KADRAN -> Column {
                    Box(Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 8.dp).fillMaxWidth(), Alignment.Center) {
                        Dial(sample.map { it.copy(x = it.x * 0.57) }, GlucoseLimits.GENERAL, Modifier.size(min(86f, (room - 12.dp).value).dp), 2.4.dp, ticks = false, design = design)
                        Value(24, "onGround", Modifier)
                    }
                    Row(Modifier.fillMaxSize().background(Tint.of("surface", design)).padding(8.dp), Arrangement.spacedBy(4.dp)) {
                        repeat(4) { Box(Modifier.weight(1f).height(18.dp).background(Tint.of("accentSoft", design), RoundedCornerShape(4.dp))) }
                    }
                }
                Design.DAMLA -> {
                    Value(30, "onSky", Modifier.padding(start = 10.dp, top = 8.dp))
                    DropCharacter(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 10.dp).size(26.dp, 32.dp), fill = Tint.of("accent", design), face = Tint.of("onAccent", design), pupil = Tint.of("accent", design))
                    DotCurve(sample, GlucoseLimits.GENERAL, Modifier.padding(start = 8.dp, end = 8.dp, top = 46.dp).height(32.dp), 40.0..240.0, dot = 1.4.dp, marksLatest = false, design = design)
                    listOf("blockB", "blockC", "blockD").forEachIndexed { i, name ->
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((52 - i * 16).dp).background(Tint.of(name, design), RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)))
                    }
                }
            }
        }
    }
}
