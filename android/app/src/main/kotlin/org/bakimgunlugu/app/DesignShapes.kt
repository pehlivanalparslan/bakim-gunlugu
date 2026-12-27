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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import org.bakimgunlugu.core.CurvePoint
import org.bakimgunlugu.core.Design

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

/** Ufuk: eğrinin altı zemin, 180 üstü tepe örtüsü, 70 altı pembe dolgu. Son nokta yalnız güncel ölçümde işaretlenir; [bounds] raporda kişinin hedefidir. */
@Composable
internal fun Terrain(
    points: List<CurvePoint>, modifier: Modifier, range: ClosedFloatingPointRange<Double> = 40.0..240.0, lineWidth: Dp = 4.dp, limits: Boolean = true,
    marksLatest: Boolean = true, design: Design = AppDesign.current, ground: Color = Tint.of("ground", design), limit: Color = Tint.of("onSky", design),
    bounds: ClosedFloatingPointRange<Double> = 70.0..180.0,
) {
    val (curve, above, below) = Triple(Tint.of("curve", design), Tint.of("curveHigh", design), Tint.of("curveLow", design))
    Canvas(modifier.fillMaxWidth()) {
        fun place(p: CurvePoint) = Offset(p.x.toFloat() * size.width, level(p.value, range) * size.height)
        fun area(run: List<Offset>, edge: Float) = line(run + Offset(run.last().x, edge) + Offset(run.first().x, edge), true)
        val high = level(bounds.endInclusive, range) * size.height
        val low = level(bounds.start, range) * size.height
        val runs = points.runs().map { it.map(::place) }
        runs.forEach { run ->
            drawPath(area(run, size.height), ground)
            clipRect(bottom = high) { drawPath(area(run, size.height), above) }
            clipRect(top = low) { drawPath(area(run, 0f), below) }
        }
        if (limits) for (y in listOf(high, low)) {
            drawLine(limit, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 5.dp.toPx())), alpha = 0.5f)
        }
        runs.forEach { drawPath(line(it), curve, style = round(lineWidth.toPx())) }
        if (marksLatest) points.lastOrNull()?.let {
            drawCircle(curve, lineWidth.toPx() * 2.6f, place(it))
            drawCircle(ground, lineWidth.toPx() * 1.4f, place(it))
        }
    }
}

/** Kadran: 24 saat, 12:00 üstte; noktaların `x` değeri günün saatidir. Açık halka 70–180 genel aralığıdır. */
@Composable
internal fun Dial(
    points: List<CurvePoint>, modifier: Modifier, lineWidth: Dp = 5.dp, ticks: Boolean = true, marksLatest: Boolean = true,
    design: Design = AppDesign.current, face: Color = Tint.of("ground", design), ring: Color = Tint.of("ridge", design),
) {
    val (curve, above, below) = Triple(Tint.of("curve", design), Tint.of("curveHigh", design), Tint.of("curveLow", design))
    Canvas(modifier.aspectRatio(1f)) {
        val radius = size.minDimension / 2
        // Merkezden uzaklık, yarıçapın payı olarak.
        fun distance(value: Double) = (0.5 + (value.coerceIn(40.0, 240.0) - 40) / 200 * 0.42).toFloat()
        fun spot(day: Double, far: Float) = ((day - 0.5) * 2 * PI).let { Offset(center.x + far * sin(it).toFloat(), center.y - far * cos(it).toFloat()) }
        fun place(p: CurvePoint) = spot(p.x, distance(p.value) * radius)
        drawCircle(face, radius)
        drawCircle(ring, (distance(70.0) + distance(180.0)) / 2 * radius, style = Stroke((distance(180.0) - distance(70.0)) * radius))
        if (ticks) for (hour in 0..23) {
            val main = hour % 6 == 0
            drawLine(curve, spot(hour / 24.0, radius * if (main) 0.93f else 0.955f), spot(hour / 24.0, radius * 0.99f), (if (main) 3.dp else 1.5.dp).toPx(), alpha = if (main) 1f else 0.55f)
        }
        val width = lineWidth.toPx()
        fun wide(run: List<CurvePoint>, color: Color, chosen: (Double) -> Boolean) {
            val part = mutableListOf<Offset>()
            fun flush() { if (part.isNotEmpty()) drawPath(line(part), color, style = round(width * 2)); part.clear() }
            run.forEach { if (chosen(it.value)) part += place(it) else flush() }
            flush()
        }
        points.runs().forEach { run ->
            drawPath(line(run.map(::place)), curve, style = round(width))
            wide(run, above) { it > 180 }
            wide(run, below) { it < 70 }
        }
        if (marksLatest) points.lastOrNull()?.let {
            drawLine(curve, spot(it.x, radius * 0.46f), spot(it.x, radius * 0.99f), 2.dp.toPx())
            drawCircle(face, width * 2, place(it))
            drawCircle(curve, width * 1.6f, place(it))
        }
    }
}

/** Damla: her ölçüm bir nokta; 180 üstü yukarı, 70 altı aşağı bakan üçgendir. */
@Composable
internal fun DotCurve(
    points: List<CurvePoint>, modifier: Modifier, range: ClosedFloatingPointRange<Double> = 50.0..220.0, dot: Dp = 2.6.dp, marksLatest: Boolean = true,
    design: Design = AppDesign.current, band: Color = Tint.of("ridge", design), line: Color = Tint.of("curve", design),
) {
    val (above, below) = Tint.of("curveHigh", design) to Tint.of("curveLow", design)
    Canvas(modifier.fillMaxWidth()) {
        val inset = 9.dp.toPx()
        val r = dot.toPx()
        fun y(value: Double) = level(value, range) * size.height
        fun place(p: CurvePoint) = Offset(inset + p.x.toFloat() * (size.width - 2 * inset), y(p.value))
        drawRoundRect(band, Offset(0f, y(180.0)), Size(size.width, y(70.0) - y(180.0)), CornerRadius(10.dp.toPx()))
        points.runs().forEach { run ->
            drawPath(line(run.map(::place)), line, style = Stroke(1.5.dp.toPx()))
            run.forEach { p ->
                val at = place(p)
                if (p.value in 70.0..180.0) drawCircle(line, r, at) else {
                    val up = if (p.value > 180) -1 else 1
                    drawPath(line(listOf(Offset(at.x, at.y + up * r * 2), Offset(at.x + r * 1.8f, at.y - up * r * 1.2f), Offset(at.x - r * 1.8f, at.y - up * r * 1.2f)), true), if (up < 0) above else below)
                }
            }
        }
        if (marksLatest) points.lastOrNull()?.let { drawCircle(line, 8.dp.toPx(), place(it)) }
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
                    Terrain(sample.map { it.copy(x = it.x * 0.88) }, Modifier.align(Alignment.BottomCenter).height(80.dp), -40.0..230.0, 2.dp, limits = false, design = design)
                }
                Design.KADRAN -> Column {
                    Box(Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 8.dp).fillMaxWidth(), Alignment.Center) {
                        Dial(sample.map { it.copy(x = it.x * 0.57) }, Modifier.size(min(86f, (room - 12.dp).value).dp), 2.4.dp, ticks = false, design = design)
                        Value(24, "onGround", Modifier)
                    }
                    Row(Modifier.fillMaxSize().background(Tint.of("surface", design)).padding(8.dp), Arrangement.spacedBy(4.dp)) {
                        repeat(4) { Box(Modifier.weight(1f).height(18.dp).background(Tint.of("accentSoft", design), RoundedCornerShape(4.dp))) }
                    }
                }
                Design.DAMLA -> {
                    Value(30, "onSky", Modifier.padding(start = 10.dp, top = 8.dp))
                    DropCharacter(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 10.dp).size(26.dp, 32.dp), fill = Tint.of("accent", design), face = Tint.of("onAccent", design), pupil = Tint.of("accent", design))
                    DotCurve(sample, Modifier.padding(start = 8.dp, end = 8.dp, top = 46.dp).height(32.dp), dot = 1.4.dp, marksLatest = false, design = design)
                    listOf("blockB", "blockC", "blockD").forEachIndexed { i, name ->
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((52 - i * 16).dp).background(Tint.of(name, design), RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)))
                    }
                }
            }
        }
    }
}
