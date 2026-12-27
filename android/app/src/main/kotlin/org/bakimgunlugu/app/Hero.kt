package org.bakimgunlugu.app

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.CurvePoint
import org.bakimgunlugu.core.DayPart

/** Ekranın üst bölümünün rengi; üstteki düğme satırı ve durum çubuğu aynı renkte devam eder. Üst bölümü olmayan ekranda boştur. */
internal val LocalTop = compositionLocalOf { mutableStateOf<Color?>(null) }

@Composable
internal fun TopColor(color: Color) {
    val top = LocalTop.current
    DisposableEffect(color, top) {
        top.value = color
        onDispose { if (top.value == color) top.value = null }
    }
}

/** Çizimin içindeki yazı en çok [max] katına büyür; aynı bilgi çizimin dışında tam büyür. */
@Composable
internal fun TextStyle.capped(max: Float = 1f): TextStyle = with(LocalDensity.current) {
    if (fontScale <= max) this@capped else copy(fontSize = (fontSize.value * max).dp.toSp(), lineHeight = (lineHeight.value * max).dp.toSp())
}

/** Eğrinin altına yazılan saatler; [x] yatay yerdir, yazı oraya ortalanır ve kenardan taşmaz. */
@Composable
internal fun HourLabels(marks: List<Pair<Double, String>>, color: Color, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxWidth().height(18.dp).clearAndSetSemantics {}) {
    marks.forEach { (x, text) ->
        Text(text, Modifier.layout { measurable, limits ->
            val label = measurable.measure(limits.copy(minWidth = 0))
            layout(limits.maxWidth, label.height) { label.place((x * limits.maxWidth - label.width / 2).toInt().coerceIn(0, maxOf(0, limits.maxWidth - label.width)), 0) }
        }, color, style = Type.style(13, 600).capped(), maxLines = 1)
    }
}

internal val dayHours = listOf(0.25 to "06:00", 0.5 to "12:00", 0.75 to "18:00")
internal fun partHours(part: DayPart) = listOf(1, 2).map { it / 3.0 to "%02d:00".format(part.ordinal * 6 + it * 2) }

/** Eğrinin sığacağı üst sınır. */
internal fun List<CurvePoint>.top(least: Double = 230.0, room: Int = 15) = maxOf(least, (maxOfOrNull { it.value } ?: 0.0) + room)
