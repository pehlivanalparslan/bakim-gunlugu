package org.bakimgunlugu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.bakimgunlugu.core.CareEvent
import org.bakimgunlugu.core.dayFraction
import org.bakimgunlugu.core.formatTime

internal val SensorColor = Color(0xFF2A78D6)
private val StickColor = Color(0xFFEB6834)
/** İki sensör örneği arası bundan uzunsa (gün kesri) çizgi kesilir. */
private const val BREAK = 11f / 1440f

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
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    // Eksen boşlukları yazı boyutu büyüdükçe büyür.
    val scale = LocalDensity.current.fontScale
    val description = summary(readings)

    Column {
        Text("● Sensör (çizgi)   ◆ Parmak ucu   Birim: mg/dL", style = MaterialTheme.typography.bodySmall)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height((180 + 40 * scale).dp)
                .semantics { contentDescription = description }
                .pointerInput(readings) {
                    detectTapGestures { tap ->
                        val left = (34 * scale).dp.toPx()
                        val fraction = (tap.x - left) / (size.width - left - 8.dp.toPx())
                        selected = readings.minByOrNull { abs(dayFraction(it.effectiveAt) - fraction) }
                    }
                },
        ) {
            val left = (34 * scale).dp.toPx()
            val right = 8.dp.toPx()
            val top = 10.dp.toPx()
            val bottom = (22 * scale).dp.toPx()
            val high = max(250, readings.maxOfOrNull { it.value ?: 0 } ?: 0)
            val low = min(50, readings.minOfOrNull { it.value ?: 50 } ?: 50)
            fun x(fraction: Float) = left + fraction * (size.width - left - right)
            fun y(value: Int) = top + (1f - (value - low).toFloat() / (high - low)) * (size.height - top - bottom)

            listOf(100, 150, 200, 250).forEach { v ->
                drawLine(grid, Offset(left, y(v)), Offset(size.width - right, y(v)))
                val text = measurer.measure("$v", label)
                drawText(text, topLeft = Offset(left - text.size.width - 4.dp.toPx(), y(v) - text.size.height / 2))
            }
            listOf(0, 6, 12, 18, 24).filter { scale <= 1.3f || it % 12 == 0 }.forEach { h ->
                val text = measurer.measure("%02d:00".format(h), label)
                val at = x(h / 24f) - text.size.width * (h / 24f)
                drawText(text, topLeft = Offset(at, size.height - text.size.height))
            }

            val sensor = readings.filter { it.type == "sensor" }
            val times = sensor.map { dayFraction(it.effectiveAt) }
            val path = Path()
            sensor.forEachIndexed { i, r ->
                val joinedBefore = i > 0 && times[i] - times[i - 1] <= BREAK
                val joinedAfter = i < sensor.lastIndex && times[i + 1] - times[i] <= BREAK
                val px = x(times[i])
                val py = y(r.value ?: return@forEachIndexed)
                if (joinedBefore) path.lineTo(px, py) else path.moveTo(px, py)
                if (!joinedBefore && !joinedAfter) drawCircle(SensorColor, 2.5.dp.toPx(), Offset(px, py))
            }
            drawPath(path, SensorColor, style = Stroke(2.dp.toPx()))

            readings.filter { it.type == "fingerstick" }.forEach { r ->
                val center = Offset(x(dayFraction(r.effectiveAt)), y(r.value ?: return@forEach))
                val side = 9.dp.toPx()
                rotate(45f, center) { drawRect(StickColor, center - Offset(side / 2, side / 2), Size(side, side)) }
            }
            selected?.let {
                val px = x(dayFraction(it.effectiveAt))
                drawLine(label.color, Offset(px, top), Offset(px, size.height - bottom))
            }
        }
        Text(
            when {
                readings.isEmpty() -> "Bu gün için glukoz verisi yok."
                else -> selected?.let {
                    "${formatTime(it.effectiveAt)} · ${it.value} mg/dL · ${if (it.type == "sensor") "Sensör" else "Parmak ucu"}"
                } ?: "Değer görmek için grafiğe dokunun. Çizgideki boşluk veri olmadığını gösterir."
            },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
