package org.bakimgunlugu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.bakimgunlugu.core.CareEvent
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.dayFraction
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.formatTime

private val SensorColor = Color(0xFF2A78D6)
private val StickColor = Color(0xFFEB6834)
/** Saat başına genişlik: 5 dakikalık iki ölçümün arası 6 dp olur, noktalar birbirine değmez. */
private val HourWidth = 72.dp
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

/**
 * Yana kaydırılan grafik; en yeni ölçümde açılır, soldaki mg/dL etiketleri yerinde kalır.
 * [firstTick]: ilk tam saatin konumu; [tickLabel]: o saatten [Int] saat sonrasının etiketi.
 */
@Composable
private fun GlucosePlot(
    sensor: List<PlotPoint>, hours: Int, range: IntRange, levels: List<Int>, description: String,
    firstTick: Float, tickLabel: (Int) -> String,
    sticks: List<PlotPoint> = emptyList(), selected: Float? = null, onTap: (Float) -> Unit = {},
) {
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    // Eksen boşlukları yazı boyutu büyüdükçe büyür.
    val density = LocalDensity.current
    val scale = density.fontScale
    val height = (180 + 40 * scale).dp
    val scroll = rememberScrollState()
    val pad = 8.dp
    val newest = (sensor + sticks).maxOfOrNull { it.hour }
    fun DrawScope.y(value: Int): Float {
        val top = 10.dp.toPx()
        val bottom = (22 * scale).dp.toPx()
        val part = (value.coerceIn(range) - range.first).toFloat() / (range.last - range.first)
        return top + (1f - part) * (size.height - top - bottom)
    }

    Row(Modifier.semantics { contentDescription = description }) {
        Canvas(Modifier.width((34 * scale).dp).height(height)) {
            levels.forEach { v ->
                val text = measurer.measure("$v", label)
                drawText(text, topLeft = Offset(size.width - text.size.width - 4.dp.toPx(), y(v) - text.size.height / 2))
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val viewport = constraints.maxWidth
            LaunchedEffect(viewport, hours) {
                // Son ölçümün sağında saat etiketine yer kalır.
                if (newest != null) scroll.scrollTo(with(density) { (HourWidth * newest + pad + 24.dp).toPx() }.toInt() - viewport)
            }
            Canvas(
                Modifier.horizontalScroll(scroll).width(HourWidth * hours + pad * 2).height(height)
                    .pointerInput(onTap) { detectTapGestures { onTap((it.x - pad.toPx()) / HourWidth.toPx()) } },
            ) {
                fun x(hour: Float) = pad.toPx() + hour * HourWidth.toPx()
                fun at(point: PlotPoint) = Offset(x(point.hour), y(point.value))
                levels.forEach { drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it))) }
                for (i in 0..hours step if (scale <= 1.3f) 1 else 2) {
                    if (firstTick + i > hours) break
                    val text = measurer.measure(tickLabel(i), label)
                    val left = (x(firstTick + i) - text.size.width / 2).coerceIn(0f, size.width - text.size.width)
                    drawText(text, topLeft = Offset(left, size.height - text.size.height))
                }
                segments(sensor).forEach { part ->
                    part.zipWithNext { a, b -> drawLine(SensorColor, at(a), at(b), 1.5.dp.toPx()) }
                    part.forEach { drawCircle(SensorColor, 2.dp.toPx(), at(it)) }
                }
                sticks.forEach {
                    val side = 9.dp.toPx()
                    rotate(45f, at(it)) { drawRect(StickColor, at(it) - Offset(side / 2, side / 2), Size(side, side)) }
                }
                selected?.let { drawLine(label.color, Offset(x(it), 0f), Offset(x(it), y(range.first))) }
            }
        }
    }
}

/** Canlı kaynağın son [hours] saati. */
@Composable
internal fun LiveChart(readings: List<GlucoseReading>, now: Instant, hours: Int) {
    val start = now.minus(Duration.ofHours(hours.toLong()))
    fun hour(time: Instant) = Duration.between(start, time).toMillis() / 3_600_000f
    val shown = readings.filter { it.time >= start }
    if (shown.isEmpty()) {
        Text("Son $hours saatte ölçüm yok.")
        return
    }
    val low = shown.minBy { it.mgdl }
    val high = shown.maxBy { it.mgdl }
    val first = start.atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.HOURS).plusHours(1)
    GlucosePlot(
        sensor = shown.map { PlotPoint(hour(it.time).coerceAtMost(hours.toFloat()), it.mgdl) },
        hours = hours, range = 0..420, levels = listOf(0, 100, 200, 300, 400),
        description = "Canlı şeker grafiği. Son $hours saatte ${shown.size} ölçüm, " +
            "en düşük ${low.valueText}, saat ${formatClock(low.time)}; en yüksek ${high.valueText}, saat ${formatClock(high.time)}.",
        firstTick = hour(first.toInstant()), tickLabel = { formatClock(first.plusHours(it.toLong()).toInstant()) },
    )
}

private fun summary(readings: List<CareEvent>): String {
    if (readings.isEmpty()) return "Glukoz grafiği. Bu gün için glukoz verisi yok."
    val values = readings.mapNotNull { it.value }
    val last = readings.last()
    return "Glukoz grafiği, mg/dL. En düşük ${values.min()}, en yüksek ${values.max()}, " +
        "son ${last.value}, saat ${formatTime(last.effectiveAt)}. Ölçümlerin listesi zaman çizelgesindedir."
}

@Composable
fun GlucoseChart(readings: List<CareEvent>) {
    var selected by remember(readings) { mutableStateOf<CareEvent?>(null) }
    fun hour(event: CareEvent) = dayFraction(event.effectiveAt) * 24
    fun points(type: String) = readings.filter { it.type == type }.mapNotNull { e -> e.value?.let { PlotPoint(hour(e), it) } }

    Column {
        Text("● Sensör   ◆ Parmak ucu   Birim: mg/dL", style = MaterialTheme.typography.bodySmall)
        GlucosePlot(
            sensor = points("sensor"), sticks = points("fingerstick"), hours = 24,
            range = min(50, readings.minOfOrNull { it.value ?: 50 } ?: 50)..max(250, readings.maxOfOrNull { it.value ?: 0 } ?: 0),
            levels = listOf(100, 150, 200, 250), description = summary(readings),
            firstTick = 0f, tickLabel = { "%02d:00".format(it) }, selected = selected?.let(::hour),
            onTap = { tapped -> selected = readings.minByOrNull { abs(hour(it) - tapped) } },
        )
        Text(
            when {
                readings.isEmpty() -> "Bu gün için glukoz verisi yok."
                else -> selected?.let {
                    "${formatTime(it.effectiveAt)} · ${it.value} mg/dL · ${if (it.type == "sensor") "Sensör" else "Parmak ucu"}"
                } ?: "Değer görmek için grafiğe dokunun, önceki saatler için kaydırın. Çizgideki boşluk veri olmadığını gösterir."
            },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
