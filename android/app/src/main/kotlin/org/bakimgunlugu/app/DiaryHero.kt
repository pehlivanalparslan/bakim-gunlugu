@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.bakimgunlugu.core.DayOverview
import org.bakimgunlugu.core.DayPart
import org.bakimgunlugu.core.DayPartItems
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.GlucoseLimits
import org.bakimgunlugu.core.dayCurve
import org.bakimgunlugu.core.tr

/** Günlüğün üst bölümü: gün, günün eğrisi ve sunucunun hesapladığı özet. Bilgi üç tasarımda aynıdır. [header] günü ve gezinmeyi yazar. */
@Composable
internal fun DiaryHero(view: DayView, header: @Composable (front: Color, muted: Color) -> Unit) {
    val design = AppDesign.current
    val back = if (design == Design.DAMLA) Tint.background else Tint.sky
    val front = if (design == Design.DAMLA) Tint.text else Tint.onSky
    val muted = if (design == Design.DAMLA) Tint.muted else Tint.onSkyMuted
    val curve = dayCurve(view)
    val limits = GlucoseLimits.of(view.target)
    val today = view.day == view.today
    val wide = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 20.dp)
    TopColor(back)
    @Composable
    fun Facts(front: Color, muted: Color) {
        view.overview?.takeIf { it.readings != null || it.meals != null }?.let { Overview(it, front, muted, wide) }
    }
    Column(Modifier.fillMaxWidth().background(back), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(wide.padding(top = 8.dp)) { header(front, muted) }
        when (design) {
            Design.UFUK -> {
                if (curve.isNotEmpty()) Terrain(curve, limits, Modifier.padding(top = 8.dp).height(150.dp), lineWidth = 3.dp, marksLatest = today)
                Column(
                    Modifier.padding(top = if (curve.isEmpty()) 16.dp else 0.dp).fillMaxWidth().background(Tint.ground).padding(top = if (curve.isEmpty()) 16.dp else 6.dp, bottom = 20.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
                ) {
                    if (curve.isNotEmpty()) HourLabels(dayHours, Tint.onGroundMuted)
                    Facts(Tint.onGround, Tint.onGroundMuted)
                }
            }
            Design.KADRAN -> Column(Modifier.padding(top = 16.dp, bottom = 20.dp), gap, Alignment.CenterHorizontally) {
                if (curve.isNotEmpty()) DialFace(front, Modifier.size(256.dp).clearAndSetSemantics {}) {
                    Dial(curve, limits, Modifier.size(208.dp), 4.dp, marksLatest = today)
                    view.overview?.averageMgDl?.let {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("$it", color = Tint.onGround, style = Type.style(44, 600, 1.0, number = true).capped(), maxLines = 1)
                            Text(tr("ortalama"), color = Tint.onGround, style = Type.style(14, 600).capped(), maxLines = 1)
                        }
                    }
                }
                Facts(front, muted)
            }
            Design.DAMLA -> Column(Modifier.padding(top = 14.dp).fillMaxWidth().background(Tint.sky, LayerShape).padding(vertical = 18.dp), gap, Alignment.CenterHorizontally) {
                if (curve.isNotEmpty()) Column(wide, Arrangement.spacedBy(4.dp)) {
                    DotCurve(curve, limits, Modifier.height(120.dp), dot = 1.4.dp, marksLatest = today)
                    HourLabels(dayHours, Tint.onSky)
                }
                Facts(Tint.onSky, Tint.onSkyMuted)
            }
        }
    }
}

/** Günün sensör ve öğün özeti. Sunucu hesaplar; burada yorum veya uyarı rengi yoktur. */
@Composable
private fun Overview(o: DayOverview, front: Color, muted: Color, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(10.dp)) {
    @Composable
    fun FlowRowScope.Tile(name: String, value: String?, unit: String, missing: String, about: String? = null) =
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(name, color = muted, style = Type.secondary)
            Text(buildAnnotatedString {
                if (value == null) append(missing) else {
                    append(value)
                    withStyle(SpanStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, fontFamily = Type.secondary.fontFamily)) { append(" $unit") }
                }
            }, color = front, style = if (value == null) Type.section else Type.style(28, 600, 1.2, number = true))
            about?.let { Text(it, color = muted, style = Type.secondary) }
        }
    Heading(tr("Günün özeti"), style = Type.section, color = front)
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(14.dp), maxItemsInEachRow = if (largeText()) 1 else 2) {
        o.readings?.let { count ->
            Tile(tr("Ortalama şeker"), o.averageMgDl?.toString(), "mg/dL", tr("Ölçüm yok"), tr("{0} sensör ölçümü", count).takeIf { count > 0 })
            Tile(tr("En düşük – en yüksek"), "${o.lowestMgDl}–${o.highestMgDl}".takeIf { count > 0 }, "mg/dL", tr("Ölçüm yok"))
        }
        o.meals?.let { count ->
            val unknown = o.mealsWithoutCarbs ?: 0
            Tile(tr("Karbonhidrat"), o.carbs, "g", if (count > 0) tr("Bilinmiyor") else tr("Kayıt yok"), tr("{0} öğünün miktarı yazılmadı", unknown).takeIf { unknown > 0 && o.carbs != null })
            Tile(tr("Öğün"), count.takeIf { it > 0 }?.toString(), tr("kayıt"), tr("Kayıt yok"))
        }
    }
}

@Composable
internal fun partColor(part: DayPart): Color = when (AppDesign.current) {
    Design.UFUK -> when (part) { DayPart.NIGHT -> Tint.blockD; DayPart.MORNING -> Tint.blockB; DayPart.AFTERNOON -> Tint.blockA; DayPart.EVENING -> Tint.blockC }
    Design.KADRAN -> Tint.background
    Design.DAMLA -> when (part) { DayPart.NIGHT -> Tint.blockB; DayPart.MORNING -> Tint.blockC; DayPart.AFTERNOON -> Tint.blockA; DayPart.EVENING -> Tint.blockD }
}

/**
 * Kayıtların bir gün bölümü: Ufuk'ta saatin gökyüzü, Kadran'da saat çizgisi, Damla'da renkli kat.
 * [over]: Damla'da köşelerin arkasında görünen, önceki katın rengi.
 */
@Composable
internal fun DayPartSection(shown: DayPartItems, limits: GlucoseLimits, over: Color, rows: @Composable () -> Unit) {
    val part = shown.part
    val curve = shown.curve
    val back = partColor(part)
    val front = when (AppDesign.current to part) { Design.UFUK to DayPart.NIGHT, Design.DAMLA to DayPart.EVENING -> Tint.onBlockD; else -> Tint.text }
    @Composable
    fun Title(modifier: Modifier) = Column(modifier.semantics(mergeDescendants = true) { heading() }) {
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(part.label, Modifier.alignByBaseline(), front, style = Type.question)
            Text(part.hours, Modifier.alignByBaseline(), front, style = Type.secondary)
        }
        shown.range?.let { Text(tr("Sensör {0}", it), color = front, style = Type.secondary) }
    }
    when (AppDesign.current) {
        Design.UFUK -> Column(Modifier.fillMaxWidth().background(back)) {
            Title(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = if (curve.isEmpty()) 10.dp else 0.dp))
            if (curve.isNotEmpty()) Terrain(curve, limits, Modifier.height(88.dp), lineWidth = 3.dp, marksLatest = false, limit = front)
            Column(
                Modifier.fillMaxWidth().background(if (curve.isEmpty()) back else Tint.ground).padding(top = if (curve.isEmpty()) 0.dp else 4.dp, bottom = if (shown.items.isEmpty()) 8.dp else 16.dp),
                Arrangement.spacedBy(10.dp),
            ) {
                if (curve.isNotEmpty()) HourLabels(partHours(part), Tint.onGroundMuted)
                if (shown.items.isNotEmpty()) Column(Modifier.padding(horizontal = 12.dp)) { rows() }
            }
        }
        Design.KADRAN -> Row(Modifier.padding(horizontal = 12.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.padding(top = 6.dp).size(18.dp).border(4.dp, Tint.accent, CircleShape))
                Box(Modifier.width(3.dp).weight(1f).background(Tint.accent))
            }
            Column(Modifier.weight(1f).padding(bottom = 18.dp), gap) {
                Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
                    Title(Modifier.weight(1f))
                    if (curve.isNotEmpty()) Dial(curve.map { it.copy(x = (part.ordinal + it.x) / 4) }, limits, Modifier.size(68.dp), 2.6.dp, ticks = false, marksLatest = false)
                }
                if (shown.items.isNotEmpty()) Column { rows() }
            }
        }
        Design.DAMLA -> Column(Modifier.fillMaxWidth().background(over).background(back, LayerShape).padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 20.dp), Arrangement.spacedBy(10.dp)) {
            Title(Modifier.padding(horizontal = 8.dp))
            if (curve.isNotEmpty()) Column(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(2.dp)) {
                DotCurve(curve, limits, Modifier.height(88.dp), dot = 1.8.dp, marksLatest = false, band = Tint.surface.copy(alpha = 0.45f), line = front)
                HourLabels(partHours(part), front)
            }
            if (shown.items.isNotEmpty()) Column { rows() }
        }
    }
}
