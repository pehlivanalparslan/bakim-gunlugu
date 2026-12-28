@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.bakimgunlugu.core.CHART_SCALE
import org.bakimgunlugu.core.CHART_TICKS
import org.bakimgunlugu.core.GlucoseLimits
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.Trend
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.lastReadingText
import org.bakimgunlugu.core.tr

/** Telefon açık temada olsa da ekran siyahtır; design/tokens.json'daki koyu renkler. */
private object Night {
    val text = Color(0xFFEAF1F4)
    val muted = Color(0xFF9FB2BC)
    val line = Color(0xFF2A3C46)
    val glucose = Color(0xFF35A9BA)
    val band = Color(0xFF10303A)
    val notice = Color(0xFFF6D78D)
    val high = Color(0xFFFFD54A)
    val low = Color(0xFFFF8A85)
    val urgent = Color(0xFFFF2E43)
}

private val NightHistory = Duration.ofHours(3)
/** "Loş" açıkken ekran parlaklığı; 0 bazı telefonlarda ekranı söndürür. */
private const val DimBrightness = 0.02f

/** Başucu ekranı: siyah zemin, uzaktan okunan değer, son 3 saat. Açık kaldığı sürece telefon uyumaz. */
@Composable
internal fun NightScreen(model: LiveViewModel, now: Instant, modifier: Modifier) {
    val close = { model.showNight = false }
    BackHandler(onBack = close)
    var dim by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val window = LocalActivity.current?.window
    DisposableEffect(window, dim) {
        fun brightness(value: Float) = window?.run { attributes = attributes.apply { screenBrightness = value } }
        if (dim) brightness(DimBrightness)
        onDispose { brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
    }
    // Parlak rakam hep aynı yerde durup iz bırakmasın.
    val step = (now.epochSecond / 300 % 4).toInt()

    Column(
        modifier.background(Color.Black).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp).offset((step % 2 * 6).dp, (step / 2 * 6).dp),
        Arrangement.spacedBy(20.dp),
    ) {
        val last = model.readings.lastOrNull()
        val stale = last?.isStale(now) == true
        Text(listOfNotNull(formatClock(now), model.person).joinToString(" · "), color = Night.muted, style = Type.title)
        if (last == null) Text(if (model.loaded || model.error != null) tr("Veri yok") else tr("Yükleniyor…"), color = Night.text, style = Type.question)
        else {
            val age = formatAge(last.ageMinutes(now))
            if (stale) {
                // Uzaktan bakan kişi eski değeri şimdiki sanmasın.
                Text(tr("Güncel değil"), color = Night.text, style = Type.style(72, 600, 1.0), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(24.sp, 72.sp, 2.sp))
                Text("${lastReadingText(last)} · $age", color = Night.text, style = Type.title)
                Text(staleText(last, now), color = Night.notice, style = Type.section)
            } else {
                NightValue(last)
                Text("$age · ${tr("Ölçüm {0}", formatClock(last.time))}", color = Night.text, style = Type.title)
            }
        }
        model.error?.let { Text(it.text(model.login!!.vendor), color = Night.notice, style = Type.section) }
        NightChart(model.readings, now)
        Text(tr("Bu ekran alarm vermez; sensörün kendi uygulamasını açık tutun."), color = Night.muted, style = Type.secondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NightButton(tr("Loş"), Modifier.semantics { selected = dim }, dim) { dim = !dim }
            NightButton(tr("Kapat"), onClick = close)
        }
    }
}

@Composable
private fun NightButton(label: String, modifier: Modifier = Modifier, on: Boolean = false, onClick: () -> Unit) = OutlinedButton(
    onClick, modifier.heightIn(min = tall(52)), shape = ButtonShape,
    colors = ButtonDefaults.outlinedButtonColors(contentColor = Night.text), border = BorderStroke(if (on) 2.dp else 1.dp, if (on) Night.text else Night.line),
) { Text(label, style = Type.bodyStrong) }

@Composable
private fun NightValue(last: GlucoseReading) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    val trend = last.trend
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val arrow = 72.dp
        // Rakam ekranı doldurur; ok yanına sığacak yer bırakılır.
        val most = (maxWidth - if (trend != null) arrow + 16.dp else 0.dp).coerceAtLeast(120.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                last.shortText, Modifier.weight(1f, fill = false).heightIn(max = 220.dp), Night.text, style = Type.live.copy(lineHeight = 1.em),
                maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(32.sp, (most.value / 1.6f).coerceAtMost(200f).coerceAtLeast(34f).sp, 2.sp),
            )
            trend?.let {
                val fast = it == Trend.DOUBLE_UP || it == Trend.DOUBLE_DOWN
                Icon(if (fast) Icons.rightDouble else Icons.right, null, Modifier.size(arrow).rotate(it.angle), Night.text)
            }
        }
    }
    Text(listOfNotNull(last.rangeText, trend?.spoken).joinToString(", "), color = Night.muted, style = Type.question)
}

@Composable
private fun NightChart(readings: List<GlucoseReading>, now: Instant) {
    val start = now.minus(NightHistory)
    val shown = readings.filter { it.time > start && it.time <= now }
    if (shown.isEmpty()) return
    val points = shown.map { PlotPoint(Duration.between(start, it.time).toMillis() / 3_600_000f, it.mgdl) }
    val limits = AppLimits.current
    // Gece ekranı her temada siyahtır; renkler de sabittir.
    val colors = LevelColors(Night.glucose, Night.high, Night.high, Night.low, Night.urgent)
    val measurer = rememberTextMeasurer()
    val label = Type.chart.copy(color = Night.muted)
    val summary = tr("Son 3 saat: en düşük {0}, en yüksek {1} mg/dL.", shown.minOf { it.mgdl }, shown.maxOf { it.mgdl })
    Canvas(Modifier.fillMaxWidth().height(220.dp).semantics { contentDescription = summary }) {
        val right = size.width - measurer.measure("400", label).size.width - 8.dp.toPx()
        val top = 8.dp.toPx()
        val bottom = size.height - measurer.measure("0", label).size.height - 4.dp.toPx()
        fun x(hour: Float) = hour / (NightHistory.toMinutes() / 60f) * right
        fun y(value: Double) = top + level(value, CHART_SCALE) * (bottom - top)
        drawRect(Night.band, Offset(0f, y(limits.high.toDouble())), Size(right, y(limits.low.toDouble()) - y(limits.high.toDouble())))
        CHART_TICKS.forEach { tick ->
            val v = tick.toDouble()
            drawLine(Night.line, Offset(0f, y(v)), Offset(right, y(v)), 1.dp.toPx())
            val text = measurer.measure("$tick", label)
            drawText(text, topLeft = Offset(right + 8.dp.toPx(), y(v) - text.size.height / 2f))
        }
        val hour = now.atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.HOURS)
        for (i in 0L..2L) {
            val time = hour.minusHours(i).toInstant()
            val at = x(Duration.between(start, time).toMillis() / 3_600_000f)
            if (at < 0) continue
            drawLine(Night.line, Offset(at, top), Offset(at, bottom), 1.dp.toPx())
            val text = measurer.measure(formatClock(time), label)
            drawText(text, topLeft = Offset((at - text.size.width / 2).coerceIn(0f, size.width - text.size.width), bottom + 4.dp.toPx()))
        }
        urgentLine(Night.urgent, y(GlucoseLimits.URGENT.toDouble()), right)
        levelCurve(points, pieces(segments(points), limits), limits, colors, ::x, ::y)
    }
    Text(limits.note, color = Night.muted, style = Type.secondary)
}
