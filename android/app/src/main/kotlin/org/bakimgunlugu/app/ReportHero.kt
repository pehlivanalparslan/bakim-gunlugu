package org.bakimgunlugu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.bakimgunlugu.core.CurvePoint
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.Report
import org.bakimgunlugu.core.changeText
import org.bakimgunlugu.core.formatPercent
import org.bakimgunlugu.core.hundredShares
import org.bakimgunlugu.core.perDay
import org.bakimgunlugu.core.tr

@Composable
internal fun bandColor(code: String) = when (code) {
    "VERY_LOW" -> Tint.rangeVeryLow
    "LOW" -> Tint.rangeLow
    "IN_RANGE" -> Tint.glucose
    "HIGH" -> Tint.rangeHigh
    else -> Tint.rangeVeryHigh
}

/** Raporun üst bölümü: başlık, seçimler ve hedef aralıkta geçen süre. Resim üç tasarımda farklıdır; sayılar ve yazılar aynıdır. [report] şeker raporu yüklenmediyse null. */
@Composable
internal fun ReportHero(report: Report?, pickers: @Composable () -> Unit) {
    val design = AppDesign.current
    val back = if (design == Design.DAMLA) Tint.blockB else Tint.sky
    val front = if (design == Design.DAMLA) Tint.text else Tint.onSky
    val muted = if (design == Design.DAMLA) Tint.text else Tint.onSkyMuted
    TopColor(back)
    Column(Modifier.fillMaxWidth().background(back), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 616.dp).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 16.dp), gap) {
            Heading(tr("Rapor"), Modifier.padding(horizontal = 8.dp, vertical = 8.dp), color = front)
            pickers()
            if (report != null) Column(Modifier.padding(horizontal = 8.dp).padding(top = 8.dp)) {
                Heading(tr("Hedef aralıkta geçen süre"), style = Type.section, color = front)
                val inRange = report.inRange
                if (inRange == null) Text(tr("Veri yok"), color = front, style = Type.question) else Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(formatPercent(inRange.percent), color = front, style = Type.style(72, 600, 1.1, -2.0, number = true).capped(1.6f), maxLines = 1)
                    Text(tr("Günde ortalama {0}. {1}–{2} mg/dL, hedef en az %{3}.", perDay(inRange.percent), report.target.lowMgDl, report.target.highMgDl, report.target.goalPercent), color = muted)
                    changeText(report)?.let { Text("$it.", color = muted) }
                }
            }
        }
        if (report?.inRange != null) when (design) {
            Design.UFUK -> TypicalDay(report)
            Design.KADRAN -> DayRings(report)
            Design.DAMLA -> Drops(report, front)
        }
    }
}

@Composable
private fun Note(text: String, color: Color) = Text(text, Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 20.dp), color, style = Type.style(13))

/** Dönemin tipik günü. Ölçümü olmayan saatte çizgi kesilir. */
@Composable
private fun TypicalDay(report: Report) {
    var segment = 0
    val points = report.hours.mapIndexed { i, h ->
        if (i > 0 && report.hours[i - 1].hour != h.hour - 1) segment++
        CurvePoint((h.hour + 0.5) / 24, h.median.toDouble(), segment)
    }
    if (points.isEmpty()) return
    Terrain(points, Modifier.height(150.dp), 30.0..points.top(), marksLatest = false, bounds = report.target.lowMgDl.toDouble()..report.target.highMgDl.toDouble())
    Column(Modifier.fillMaxWidth().background(Tint.ground).padding(top = 6.dp, bottom = 18.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        HourLabels(dayHours, Tint.onGroundMuted)
        Note(tr("Tipik gün: her saatin ortanca değeri. Noktalı çizgiler hedefinizin sınırlarıdır."), Tint.onGroundMuted)
    }
}

/** Son günlerin halkaları. */
@Composable
private fun DayRings(report: Report) = Column(Modifier.padding(bottom = 20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
    val shown = report.daily.takeLast(14)
    val (ring, front) = Tint.ridge to Tint.onSky
    Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 20.dp).clearAndSetSemantics {}, Arrangement.spacedBy(10.dp)) {
        shown.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                week.forEach { day ->
                    val share = day.inRangePercent
                    Box(Modifier.weight(1f).aspectRatio(1f), Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val width = 5.dp.toPx()
                            inset(width / 2 + 1) {
                                drawCircle(ring, style = Stroke(width))
                                share?.let { drawArc(front, -90f, (it * 3.6).toFloat(), false, style = Stroke(width)) }
                            }
                        }
                        Text(share?.roundToInt()?.toString() ?: "–", color = front, style = Type.style(16, 700).capped(), maxLines = 1)
                    }
                }
                repeat(7 - week.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
    Note(tr("Her halka bir gün: hedef aralıkta geçen süre, yüzde. Son {0} gün, soldan sağa eskiden yeniye.", shown.size), front)
}

/** Dönemin 100 parçaya bölünmüş hali; renkler aşağıdaki listede adıyla yazar. */
@Composable
private fun Drops(report: Report, front: Color) = Column(Modifier.padding(bottom = 20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
    val colors = hundredShares(report.bands).map { bandColor(it) }
    Canvas(
        Modifier.padding(horizontal = 12.dp).widthIn(max = 480.dp).fillMaxWidth().background(Tint.surface, CardShape).padding(12.dp).height(110.dp).clearAndSetSemantics {},
    ) {
        val step = Offset(size.width / 20, size.height / 5)
        val height = 18.dp.toPx()
        colors.forEachIndexed { i, color -> drop(color, Offset(step.x * (i % 20) + (step.x - height * 104 / 125) / 2, step.y * (i / 20) + (step.y - height) / 2), height) }
    }
    Note(tr("Her damla ölçülen sürenin yüzde biridir. Renklerin adı aşağıdaki listede yazar."), front)
}
