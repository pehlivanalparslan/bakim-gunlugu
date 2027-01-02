@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.CHART_SCALE
import org.bakimgunlugu.core.CHART_TICKS
import org.bakimgunlugu.core.CareEvent
import org.bakimgunlugu.core.CurvePoint
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Forecast
import org.bakimgunlugu.core.GlucoseLevel
import org.bakimgunlugu.core.GlucoseLimits
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.LevelPiece
import org.bakimgunlugu.core.dayFraction
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.formatSpan
import org.bakimgunlugu.core.formatTime
import org.bakimgunlugu.core.glucoseText
import org.bakimgunlugu.core.instantOf
import org.bakimgunlugu.core.levelPieces
import org.bakimgunlugu.core.tr

/** Saat başına genişlik: 5 dakikalık iki ölçümün arası 6,4 dp olur, noktalar birbirine değmez. */
private val HourWidth = 76.8.dp
private val StartPad = 10.dp
private val EndPad = 22.dp
/** Dokunulan yerin en çok bu kadar uzağındaki ölçüm seçilir (saat). */
private const val TapReach = 10f / 60

/** [hour]: grafiğin başından itibaren geçen saat. */
internal data class PlotPoint(val hour: Float, val value: Int)

/**
 * Çizgiyle birleşen ölçümler. Ara, olağan aralığın iki katını biraz aşınca (5 dakikalık sensörde 11 dakika)
 * yeni parça başlar; eksik veri çizgiyle doldurulmaz. iOS'taki karşılığı: ChartSegments.swift.
 */
internal fun segments(points: List<PlotPoint>): List<List<PlotPoint>> {
    if (points.isEmpty()) return emptyList()
    val steps = points.zipWithNext { a, b -> b.hour - a.hour }
    val typical = if (steps.isEmpty()) 0f else steps.sorted()[(steps.size - 1) / 2]
    // Yuvarlama payı: tam 11 dakikalık ara çizgiyi kesmez.
    val limit = max(11f / 60, typical * 2.2f) + 0.001f
    val parts = mutableListOf(mutableListOf(points.first()))
    points.drop(1).forEachIndexed { i, point ->
        if (steps[i] > limit) parts += mutableListOf(point) else parts.last() += point
    }
    return parts
}

/** Tahminin bir noktası; [low] ve [high] aralığıdır. */
internal data class AheadPoint(val hour: Float, val value: Int, val low: Int, val high: Int)

private const val AHEAD_ALPHA = 0.16f
private fun DrawScope.aheadDash() = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))

/** Öğün veya doz şeridindeki işaret. [known] yanlışsa miktar bilinmiyordur ya da toplama katılmamıştır. */
internal data class Mark(val hour: Float, val label: String, val known: Boolean, val small: Boolean = false)

/** Öneri ve iptal gösterilmez; mikrobolus yalnız küçük bir noktadır. */
internal fun doseMarks(events: List<CareEvent>) = events
    .filter { (it.delivery == "bolus" || it.delivery == "microbolus") && it.status != "recommended" && it.status != "cancelled" && it.carriedOver != true }
    .map { e ->
        val known = e.countedUnits != null
        val amount = if (e.verification == "conflict") null else e.countedUnits ?: e.deliveredUnits ?: e.requestedUnits
        Mark(dayHour(e), amount?.let(::formatNumber).orEmpty() + if (known) "" else "?", known, e.delivery == "microbolus")
    }

internal fun mealMarks(events: List<CareEvent>) = events.filter { it.type == "meal" && it.carriedOver != true }
    .map { Mark(dayHour(it), "${it.consumedCarbsG?.let(::formatNumber) ?: "?"} g", it.consumedCarbsG != null) }

private fun dayHour(event: CareEvent) = dayFraction(event.effectiveAt) * 24

/** Grafiğin düzey renkleri. Sarı açık zeminde tek başına seçilmez; koyu kenarla çizilir. */
internal class LevelColors(val inRange: Color, private val high: Color, private val highEdge: Color, private val low: Color, private val urgent: Color) {
    fun fill(level: GlucoseLevel) = when (level) {
        GlucoseLevel.URGENT -> urgent
        GlucoseLevel.LOW -> low
        GlucoseLevel.HIGH -> high
        GlucoseLevel.IN_RANGE -> inRange
    }

    fun edge(level: GlucoseLevel) = if (level == GlucoseLevel.HIGH) highEdge else fill(level)
}

@Composable
private fun levelColors() = LevelColors(Tint.glucose, Tint.chartHigh, Tint.chartHighEdge, Tint.chartLow, Tint.chartUrgent)

internal fun pieces(parts: List<List<PlotPoint>>, limits: GlucoseLimits) =
    levelPieces(parts.flatMapIndexed { i, part -> part.map { CurvePoint(it.hour.toDouble(), it.value.toDouble(), i) } }, limits)

/** Eğri, aralığın dışında kalan alan ve ölçümler. 70 altı yalnız daha koyu değil, daha kalın ve büyüktür de. */
internal fun DrawScope.levelCurve(points: List<PlotPoint>, pieces: List<LevelPiece>, limits: GlucoseLimits, colors: LevelColors, x: (Float) -> Float, y: (Double) -> Float) {
    pieces.forEach { piece ->
        val line = piece.points.map { Offset(x(it.x.toFloat()), y(it.value)) }
        if (piece.level != GlucoseLevel.IN_RANGE) {
            val edge = y((if (piece.level == GlucoseLevel.HIGH) limits.high else max(limits.low, GlucoseLimits.URGENT)).toDouble())
            val area = Path().apply {
                moveTo(line.first().x, edge)
                line.forEach { lineTo(it.x, it.y) }
                lineTo(line.last().x, edge)
                close()
            }
            drawPath(area, colors.fill(piece.level), alpha = if (piece.level == GlucoseLevel.LOW) 0.35f else 0.7f)
        }
        val width = (if (piece.level == GlucoseLevel.URGENT) 3.dp else 1.5.dp).toPx()
        line.zipWithNext { a, b -> drawLine(colors.edge(piece.level), a, b, width, StrokeCap.Round) }
    }
    points.forEach {
        val level = limits.level(it.value)
        val at = Offset(x(it.hour), y(it.value.toDouble()))
        drawCircle(colors.edge(level), when (level) { GlucoseLevel.URGENT -> 3.8.dp; GlucoseLevel.HIGH -> 3.dp; else -> 2.3.dp }.toPx(), at)
        if (level == GlucoseLevel.HIGH) drawCircle(colors.fill(level), 1.9.dp.toPx(), at)
    }
}

/** 70 mg/dL sınırı, kişinin aralığından bağımsız olarak her zaman görünür. */
internal fun DrawScope.urgentLine(color: Color, y: Float, end: Float = size.width) =
    drawLine(color, Offset(0f, y), Offset(end, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))

/**
 * Yana kaydırılan grafik; en yeni ölçümde açılır, soldaki mg/dL etiketleri yerinde kalır. [hours] eksenin uzunluğudur.
 * [firstTick]: ilk tam saatin konumu; [tickLabel]: o saatten [Int] saat sonrasının etiketi.
 * [meals] ve [doses] null değilse altta aynı eksende iki şerit çizilir. [ahead]: son ölçümden başlayan tahmin.
 * [origin]: eksenin başladığı an, saniye; ilerleyince geçmişe bakan kişi aynı saatlerde kalır. [window] grafiğin altında, görünen
 * saatlerle çağrılır; geçmişe kaydırıldıysa en yeni ölçüme dönme işi de verilir.
 */
@Composable
private fun GlucosePlot(
    sensor: List<PlotPoint>, hours: Float, description: String, firstTick: Float, tickLabel: (Int) -> String,
    selected: PlotPoint?, limits: GlucoseLimits, markLatest: Boolean, ground: Color, sticks: List<PlotPoint> = emptyList(),
    meals: List<Mark>? = null, doses: List<Mark>? = null, ahead: List<AheadPoint> = emptyList(), origin: Long = 0,
    window: (@Composable (ClosedFloatingPointRange<Float>, (() -> Unit)?) -> Unit)? = null, onTap: (Float) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val label = Type.chart.copy(color = Tint.muted)
    val strong = Type.chartStrong.copy(color = Tint.text)
    val (grid, band, ink) = Triple(Tint.line, Tint.glucoseBand, Tint.text)
    val (meal, insulin) = Tint.meal to Tint.insulin
    val colors = levelColors()
    val mealIcon = rememberVectorPainter(Icons.meal)
    val doseIcon = rememberVectorPainter(Icons.drop)
    // Eksen boşlukları yazı boyutu büyüdükçe büyür.
    val density = LocalDensity.current
    val scale = density.fontScale
    val top = 12.dp
    val plotBottom = top + 238.dp
    val mealLane = plotBottom + 48.dp * scale
    val doseLane = mealLane + 34.dp * scale
    val height = if (meals != null) doseLane + 20.dp else plotBottom + 26.dp * scale
    val scroll = rememberScrollState()
    val newest = (sensor + sticks).maxOfOrNull { it.hour }
    val tap by rememberUpdatedState(onTap)
    var followed by remember { mutableIntStateOf(-1) }
    var drawnFrom by remember { mutableStateOf(origin) }
    var viewport by remember { mutableIntStateOf(0) }
    val end = ahead.lastOrNull()?.hour ?: newest
    val moves = rememberCoroutineScope()
    fun px(hour: Float) = with(density) { (HourWidth * hour + StartPad).toPx() }
    fun place(hour: Float) = (px(hour) + with(density) { EndPad.toPx() }).toInt() - viewport
    fun DrawScope.y(value: Double) = top.toPx() + level(value, CHART_SCALE) * (plotBottom - top).toPx()
    fun DrawScope.y(value: Int) = y(value.toDouble())

    Row(Modifier.semantics { contentDescription = description }) {
        Canvas(Modifier.width(42.dp * scale).height(height)) {
            val edge = size.width - 8.dp.toPx()
            CHART_TICKS.forEach { v ->
                val text = measurer.measure("$v", label)
                drawText(text, topLeft = Offset(edge - text.size.width, y(v) - text.size.height / 2))
            }
            if (meals != null) listOf(Triple(mealIcon, mealLane, meal), Triple(doseIcon, doseLane, insulin)).forEach { (icon, lane, color) ->
                val side = 18.dp.toPx()
                translate(edge - side, lane.toPx() - side / 2) {
                    with(icon) { draw(Size(side, side), colorFilter = ColorFilter.tint(color)) }
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            SideEffect { viewport = constraints.maxWidth }
            LaunchedEffect(viewport, end, origin) {
                if (end == null || viewport == 0) return@LaunchedEffect
                // Grafik yeni genişliğiyle yerleşmeden kaydırılırsa eski sonunda kalır.
                withFrameNanos {}
                // Kullanıcı eski saatlere kaydırdıysa yeni ölçüm gelince yerinden oynatılmaz.
                if (followed < 0 || scroll.value == followed) {
                    scroll.scrollTo(place(end))
                    followed = scroll.value
                } else if (origin != drawnFrom) {
                    val moved = with(density) { (HourWidth * ((origin - drawnFrom) / 3600f)).toPx() }.roundToInt()
                    scroll.scrollTo(scroll.value - moved)
                }
                drawnFrom = origin
            }
            val width = maxOf(HourWidth * hours + StartPad + EndPad, maxWidth)
            Canvas(
                Modifier.horizontalScroll(scroll).width(width).height(height)
                    .pointerInput(Unit) { detectTapGestures { tap((it.x - StartPad.toPx()) / HourWidth.toPx()) } },
            ) {
                val bottom = plotBottom.toPx()
                fun x(hour: Float) = StartPad.toPx() + hour * HourWidth.toPx()
                fun at(point: PlotPoint) = Offset(x(point.hour), y(point.value))
                drawRect(band, Offset(0f, y(limits.high)), Size(size.width, y(limits.low) - y(limits.high)))
                CHART_TICKS.forEach { drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it)), 1.dp.toPx()) }
                for (i in 0..hours.toInt() step if (scale <= 1.3f) 1 else 2) {
                    if (firstTick + i > hours) break
                    val at = x(firstTick + i)
                    drawLine(grid, Offset(at, top.toPx()), Offset(at, bottom), 1.dp.toPx())
                    val text = measurer.measure(tickLabel(i), label)
                    val left = (at - text.size.width / 2).coerceIn(0f, size.width - text.size.width)
                    drawText(text, topLeft = Offset(left, bottom + 5.dp.toPx()))
                }

                val parts = segments(sensor)
                val missing = measurer.measure(tr("Veri yok"), label)
                parts.zipWithNext { a, b ->
                    val (from, to) = x(a.last().hour) to x(b.first().hour)
                    if (to - from > missing.size.width + 16.dp.toPx())
                        drawText(missing, topLeft = Offset((from + to - missing.size.width) / 2, y(250) - missing.size.height / 2))
                }
                urgentLine(colors.fill(GlucoseLevel.URGENT), y(GlucoseLimits.URGENT))
                if (ahead.size > 1) {
                    val area = Path().apply {
                        ahead.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.hour), y(p.high)) else lineTo(x(p.hour), y(p.high)) }
                        ahead.asReversed().forEach { lineTo(x(it.hour), y(it.low)) }
                        close()
                    }
                    drawPath(area, colors.inRange, alpha = AHEAD_ALPHA)
                    val line = Path().apply { ahead.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.hour), y(p.value)) else lineTo(x(p.hour), y(p.value)) } }
                    drawPath(line, colors.inRange, style = Stroke(2.dp.toPx(), pathEffect = aheadDash()))
                }
                levelCurve(sensor, pieces(parts, limits), limits, colors, ::x) { y(it) }
                if (markLatest) sensor.lastOrNull()?.let {
                    val level = limits.level(it.value)
                    val side = if (level == GlucoseLevel.URGENT) 6.5.dp else 5.dp
                    drawCircle(ground, (side + 2.5.dp).toPx(), at(it))
                    drawCircle(colors.edge(level), side.toPx(), at(it))
                    if (level == GlucoseLevel.HIGH) drawCircle(colors.fill(level), 3.5.dp.toPx(), at(it))
                }
                sticks.forEach {
                    val side = 9.9.dp.toPx()
                    rotate(45f, at(it)) {
                        drawRect(ground, at(it) - Offset(side / 2, side / 2), Size(side, side))
                        drawRect(ink, at(it) - Offset(side / 2, side / 2), Size(side, side), style = Stroke(2.dp.toPx()))
                    }
                    val text = measurer.measure("${it.value}", strong)
                    val space = 11.dp.toPx()
                    val right = at(it).x + space
                    val left = if (right + text.size.width <= size.width) right else at(it).x - space - text.size.width
                    drawText(text, topLeft = Offset(left, at(it).y - text.size.height / 2f))
                }

                // Etiket işaretin soluna, yer yoksa sağına yazılır; ikisi de doluysa yazılmaz, miktar listede durur.
                fun lane(marks: List<Mark>, lane: Float, half: Float, draw: (Mark, Float) -> Unit) {
                    drawLine(grid, Offset(0f, lane), Offset(size.width, lane), 1.dp.toPx())
                    val centers = marks.runningFold(Float.NEGATIVE_INFINITY) { before, mark -> max(x(mark.hour), before + half * 2 + 3.dp.toPx()) }.drop(1)
                    val taken = centers.map { it - half..it + half }.toMutableList()
                    marks.zip(centers).forEach { (mark, center) ->
                        draw(mark, center)
                        if (mark.small) return@forEach
                        val text = measurer.measure(mark.label, strong)
                        val space = half + 4.dp.toPx()
                        val left = listOf(center - space - text.size.width, center + space).firstOrNull { from ->
                            from >= 0 && from + text.size.width <= size.width &&
                                taken.none { it.start < from + text.size.width && from < it.endInclusive }
                        } ?: return@forEach
                        taken += left..left + text.size.width
                        drawText(text, topLeft = Offset(left, lane - text.size.height - 1.dp.toPx()))
                    }
                }
                if (meals != null) lane(meals, mealLane.toPx(), 6.5.dp.toPx()) { mark, center ->
                    val at = Offset(center, mealLane.toPx())
                    drawCircle(if (mark.known) meal else ground, 5.5.dp.toPx(), at)
                    drawCircle(meal, 5.5.dp.toPx(), at, style = Stroke(2.dp.toPx()))
                }
                if (doses != null) lane(doses, doseLane.toPx(), 5.dp.toPx()) { mark, center ->
                    val lane = doseLane.toPx()
                    if (mark.small) drawCircle(insulin, 3.dp.toPx(), Offset(center, lane)) else {
                        val from = Offset(center - 4.dp.toPx(), lane - 9.dp.toPx())
                        val box = Size(8.dp.toPx(), 18.dp.toPx())
                        val round = CornerRadius(4.dp.toPx())
                        drawRoundRect(if (mark.known) insulin else ground, from, box, round)
                        drawRoundRect(insulin, from, box, round, style = Stroke(2.dp.toPx()))
                    }
                }
                selected?.let {
                    drawLine(ink, Offset(x(it.hour), top.toPx()), Offset(x(it.hour), bottom), 1.5.dp.toPx())
                    drawCircle(ink, 5.5.dp.toPx(), at(it))
                }
            }
        }
    }
    if (window != null && newest != null && end != null && viewport > 0) {
        // Her pikselde değil, görünen 5 dakika değişince yeniden çizilir.
        val seen by remember(hours, origin, density, viewport) {
            derivedStateOf {
                fun hour(at: Int) = ((at / density.density - StartPad.value) / HourWidth.value * 12).roundToInt() / 12f
                hour(scroll.value).coerceIn(0f, hours)..hour(scroll.value + viewport).coerceIn(0f, hours)
            }
        }
        window(seen, if (seen.endInclusive < newest - 0.5f) ({
            moves.launch {
                scroll.animateScrollTo(place(end))
                followed = scroll.value
            }
        }) else null)
    }
}

@Composable
private fun ChartTitle(title: String, unit: String?, readout: String?) = TitleRow(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Heading(title, style = Type.section)
        unit?.let { Small(it) }
    }
    Small(readout ?: tr("Değer için dokunun"), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun Legend(stick: Boolean, limits: GlucoseLimits, ahead: Boolean = false) = Column(Modifier.padding(horizontal = 16.dp).padding(top = 6.dp), Arrangement.spacedBy(4.dp)) {
    val glucose = Tint.glucose
    val ink = Tint.text
    val colors = levelColors()
    @Composable
    fun Entry(text: String, sign: @Composable () -> Unit) =
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { sign(); Small(text) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Entry(tr("Sensör")) {
            Canvas(Modifier.size(24.dp, 10.dp)) {
                drawLine(glucose, Offset(3.dp.toPx(), center.y), Offset(21.dp.toPx(), center.y), 1.5.dp.toPx())
                listOf(3, 12, 21).forEach { drawCircle(glucose, 2.5.dp.toPx(), Offset(it.dp.toPx(), center.y)) }
            }
        }
        if (stick) Entry(tr("Parmak ucu")) {
            Canvas(Modifier.size(14.dp)) {
                rotate(45f) { drawRect(ink, Offset(3.dp.toPx(), 3.dp.toPx()), Size(8.dp.toPx(), 8.dp.toPx()), style = Stroke(2.dp.toPx())) }
            }
        }
        if (ahead) Entry(tr("Tahmin")) {
            Canvas(Modifier.size(24.dp, 12.dp)) {
                drawRect(glucose, alpha = AHEAD_ALPHA)
                drawLine(glucose, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx(), pathEffect = aheadDash())
            }
        }
        Entry(limits.text) { Box(Modifier.size(16.dp, 12.dp).clip(RoundedCornerShape(3.dp)).background(Tint.line).padding(1.dp).background(Tint.glucoseBand)) }
        limits.levels.forEach { level ->
            Entry(level.text.orEmpty()) {
                Canvas(Modifier.size(14.dp)) {
                    val side = (if (level == GlucoseLevel.URGENT) 6.5.dp else 4.5.dp).toPx()
                    drawCircle(colors.edge(level), side)
                    if (level == GlucoseLevel.HIGH) drawCircle(colors.fill(level), side - 1.5.dp.toPx())
                }
            }
        }
    }
    Small(limits.note)
}

/** Canlı kaynağın son [hours] saati. */
@Composable
internal fun LiveChart(readings: List<GlucoseReading>, now: Instant, hours: Int, limits: GlucoseLimits = AppLimits.current, forecast: Forecast? = null) {
    var picked by remember { mutableStateOf<GlucoseReading?>(null) }
    // Bitiş 5 dakikaya yuvarlanır; eksen her yenilemede kıpırdamaz.
    val end = Instant.ofEpochSecond((now.epochSecond + 299) / 300 * 300)
    val start = end.minus(Duration.ofHours(hours.toLong()))
    fun hour(time: Instant) = Duration.between(start, time).toMillis() / 3_600_000f
    fun point(reading: GlucoseReading) = PlotPoint(hour(reading.time).coerceAtMost(hours.toFloat()), reading.mgdl)
    val ahead = forecast?.start?.takeIf { forecast.drawn }?.let { from ->
        val at = hour(instantOf(from.at))
        listOf(AheadPoint(at, from.mgDl, from.mgDl, from.mgDl)) + forecast.points.map { AheadPoint(at + it.minutes / 60f, it.mgDl, it.low, it.high) }
    }.orEmpty()
    val shown = readings.filter { it.time >= start }
    val selected = picked?.takeIf { it in shown }
    Column(Modifier.fillMaxWidth()) {
        ChartTitle(tr("Son {0} saat", hours), null, selected?.let { listOfNotNull(formatClock(it.time), it.valueText, limits.level(it.mgdl).text).joinToString(" · ") })
        if (shown.isEmpty()) {
            Small(tr("Son {0} saatte ölçüm yok.", hours), Modifier.padding(horizontal = 16.dp))
            return@Column
        }
        val low = shown.minBy { it.mgdl }
        val high = shown.maxBy { it.mgdl }
        val first = start.atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.HOURS).plusHours(1)
        GlucosePlot(
            sensor = shown.map(::point), hours = max(hours.toFloat(), ahead.lastOrNull()?.hour ?: 0f), ahead = ahead, origin = start.epochSecond,
            description = tr("Canlı şeker grafiği. Son {0} saatte {1} ölçüm, en düşük {2}, saat {3}; en yüksek {4}, saat {5}.", hours, shown.size, low.valueText, formatClock(low.time), high.valueText, formatClock(high.time)),
            firstTick = hour(first.toInstant()), tickLabel = { formatClock(first.plusHours(it.toLong()).toInstant()) },
            selected = selected?.let(::point), limits = limits, markLatest = true, ground = Tint.background,
            window = { seen, toLive ->
                fun time(hour: Float) = start.plusSeconds((hour * 3600).roundToLong())
                TitleRow(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) {
                    Small(formatSpan(time(seen.start), minOf(time(seen.endInclusive), end), now))
                    toLive?.let { TextButton(onClick = it) { Text(tr("Canlıya dön")) } }
                }
            },
            onTap = { at -> picked = shown.minBy { abs(hour(it.time) - at) }.takeIf { abs(hour(it.time) - at) <= TapReach } },
        )
        Legend(stick = false, limits, ahead = ahead.isNotEmpty())
    }
}

private fun summary(readings: List<CareEvent>): String {
    if (readings.isEmpty()) return tr("Şeker grafiği. Bu gün için şeker verisi yok.")
    val values = readings.mapNotNull { it.value }
    val last = readings.last()
    return tr("Şeker grafiği, mg/dL. En düşük {0}, en yüksek {1}, son {2}, saat {3}. Ölçümler, öğünler ve dozlar aşağıdaki listededir.", values.min(), values.max(), last.value, formatTime(last.effectiveAt))
}

/** Günün şekeri; altında aynı saat ekseninde öğünler ve dozlar. */
@Composable
internal fun GlucoseChart(view: DayView) {
    val readings = view.events.filter { it.isGlucose && it.value != null }
    var picked by remember(readings) { mutableStateOf<CareEvent?>(null) }
    fun point(event: CareEvent) = PlotPoint(dayHour(event), event.value ?: 0)
    fun points(type: String) = readings.filter { it.type == type }.map(::point)
    val meals = mealMarks(view.events)
    val doses = doseMarks(view.events)
    val lanes = "meals" !in view.hidden && "insulin" !in view.hidden
    val isToday = view.day == view.today
    val limits = GlucoseLimits.of(view.target)
    val last = (readings.map(::dayHour) + meals.map { it.hour } + doses.map { it.hour }).maxOrNull() ?: 0f

    Column(Modifier.fillMaxWidth()) {
        ChartTitle(tr("Şeker"), "mg/dL", picked?.let {
            listOfNotNull(formatTime(it.effectiveAt), glucoseText(it) + if (it.type == "fingerstick") tr(", parmak ucu") else "", it.value?.let(limits::level)?.text).joinToString(" · ")
        })
        if (readings.isEmpty()) Small(tr("Bu gün için şeker verisi yok."), Modifier.padding(horizontal = 16.dp))
        GlucosePlot(
            sensor = points("sensor"), sticks = points("fingerstick"),
            // Paylaşılmayan türün boş şeridi "kayıt yok" gibi okunmasın.
            meals = meals.takeIf { lanes }, doses = doses.takeIf { lanes },
            hours = if (isToday) max(dayFraction(view.now) * 24, last) else 24f, description = summary(readings),
            firstTick = 0f, tickLabel = { "%02d:00".format(it % 24) },
            selected = picked?.let(::point), limits = limits, markLatest = isToday, ground = Tint.surface,
            onTap = { at -> picked = readings.minByOrNull { abs(dayHour(it) - at) }?.takeIf { abs(dayHour(it) - at) <= TapReach } },
        )
        Legend(stick = true, limits)
    }
}
