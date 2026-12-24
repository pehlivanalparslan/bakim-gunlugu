@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import org.bakimgunlugu.core.MealOutcome
import org.bakimgunlugu.core.MealOutcomes
import org.bakimgunlugu.core.Target
import org.bakimgunlugu.core.bolusText
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatDayMonth
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.mealRuns
import org.bakimgunlugu.core.tr

private const val PAGE = 20

/** Her öğünden sonra şekerin gidişi ve bolusun zamanı. */
@Composable
internal fun MealsContent(outcomes: MealOutcomes, personal: Boolean) {
    var highestFirst by rememberSaveable { mutableStateOf(false) }
    var shown by remember(outcomes.days, highestFirst) { mutableIntStateOf(PAGE) }
    Small(tr("{0} – {1}, {2} öğün.", formatDayMonth(outcomes.from), formatDayMonth(outcomes.to), outcomes.meals.size) + if (personal) "" else tr(" Örnek veri."), Modifier.padding(horizontal = 8.dp))
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Bolusu ne zaman yaptınız?"), style = Type.section)
            val timing = outcomes.timing
            val early = timing.early
            val late = timing.late
            if (early != null && late != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(tr("En az 10 dakika önce") to early, tr("Daha geç") to late).forEach { (label, group) ->
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        Small(label)
                        Text("+${group.medianRiseMgDl} mg/dL", style = Type.section)
                        Small(tr("{0} öğün", group.meals))
                    }
                }
            }
            Text(timing.text)
            Small(timing.note)
        }
    }
    if (outcomes.similar.isNotEmpty()) Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Benzer öğünler"), style = Type.section)
            Small(tr("Aynı adla kaydettiğiniz öğünler. Karşılaştırmak istediklerinize aynı adı verin."))
            Lines(outcomes.similar.map { Line(it.name, it.text, it.rise, it.range) })
            Small(tr("Fark tek başına öğünden kaynaklanmayabilir; porsiyon, bolus zamanı, egzersiz ve hastalık da değiştirir."))
        }
    }
    if (outcomes.meals.isEmpty()) {
        Small(tr("Bu dönemde öğün kaydı yok. Öğünleri + düğmesiyle ekleyebilirsiniz."), Modifier.padding(horizontal = 8.dp))
        return
    }
    Choice(listOf(false, true), highestFirst, { if (it) tr("En çok yükselten") else tr("En yeni") }) { highestFirst = it }
    val list = if (highestFirst) outcomes.highestFirst else outcomes.meals
    if (list.isEmpty()) Small(tr("Yükselişi hesaplanabilen öğün yok."), Modifier.padding(horizontal = 8.dp))
    list.take(shown).forEach { MealCard(it, outcomes.target) }
    if (list.size > shown) SecondButton(tr("Daha fazla göster ({0})", list.size - shown)) { shown += PAGE }
}

@Composable
private fun MealCard(meal: MealOutcome, target: Target) = Panel {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Small(formatDateTime(meal.at) + meal.carbsG?.let { ", " + tr("{0} g karbonhidrat", formatNumber(it)) }.orEmpty())
        Heading(meal.name ?: tr("Öğün"), style = Type.bodyStrong)
        if (meal.riseMgDl != null) {
            Text("+${meal.riseMgDl} mg/dL", style = Type.section)
            Small(tr("{0} → {1}, tepe {2}. dakikada", meal.startMgDl, meal.peakMgDl, meal.peakMinute))
        } else meal.startMgDl?.let { Text(tr("Başlangıç {0} mg/dL", it)) }
        meal.lowestMgDl?.let { Text(tr("Düşük: {0}. dakikada {1} mg/dL", meal.lowestMinute, it), color = Tint.rangeLow, style = Type.bodyStrong) }
        meal.bolus?.let { Text((if (it.minutesBefore <= BEFORE) "● " else "") + bolusText(it)) }
        if (meal.points.size > 1) MealPlot(meal, target)
        meal.notes.forEach { Small(it) }
        meal.same?.let { Small(tr("Bu adla {0} öğün var; ortanca yükseliş {1} mg/dL.", it.meals, it.medianRiseMgDl)) }
    }
}

/** Grafik öğünden yarım saat önce başlar, 4 saat sonra biter. */
private const val BEFORE = 30
private const val AFTER = 240

@Composable
private fun MealPlot(meal: MealOutcome, target: Target) {
    val measurer = rememberTextMeasurer()
    val label = Type.chart.copy(color = Tint.muted)
    val band = Tint.glucoseBand
    val glucose = Tint.glucose
    val muted = Tint.muted
    val ink = Tint.text
    val scale = LocalDensity.current.fontScale
    val low = meal.points.minOf { it.mgDl }
    val high = meal.points.maxOf { it.mgDl }
    val bottomValue = min(60, low)
    val topValue = max(200, high)
    Canvas(
        Modifier.padding(top = 8.dp).fillMaxWidth().height(96.dp + 24.dp * scale)
            .semantics { contentDescription = tr("Öğün çevresinde şeker: en düşük {0}, en yüksek {1} mg/dL.", low, high) },
    ) {
        val left = 36.dp.toPx() * scale
        val start = 8.dp.toPx()
        val bottom = 96.dp.toPx()
        fun x(minute: Int) = left + (minute + BEFORE).toFloat() / (BEFORE + AFTER) * (size.width - left)
        fun y(value: Int) = start + (topValue - value).toFloat() / (topValue - bottomValue) * (bottom - start)
        drawRect(band, Offset(left, y(target.highMgDl)), Size(size.width - left, y(target.lowMgDl) - y(target.highMgDl)))
        listOf(target.lowMgDl, target.highMgDl).forEach {
            val text = measurer.measure("$it", label)
            drawText(text, topLeft = Offset(left - 8.dp.toPx() - text.size.width, y(it) - text.size.height / 2))
        }
        drawLine(muted, Offset(x(0), start), Offset(x(0), bottom), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        mealRuns(meal.points).forEach { run ->
            run.zipWithNext { a, b -> drawLine(glucose, Offset(x(a.minute), y(a.mgDl)), Offset(x(b.minute), y(b.mgDl)), 2.dp.toPx(), StrokeCap.Round) }
        }
        meal.bolus?.takeIf { it.minutesBefore <= BEFORE }?.let { drawCircle(ink, 4.dp.toPx(), Offset(x(-it.minutesBefore), bottom)) }
        val hours = if (scale <= 1.3f) listOf(60 to tr("1 sa"), 120 to tr("2 sa"), 180 to tr("3 sa"), 240 to tr("4 sa")) else listOf(120 to tr("2 sa"), 240 to tr("4 sa"))
        (listOf(0 to tr("öğün")) + hours).forEach { (minute, name) ->
            val text = measurer.measure(name, label)
            drawText(text, topLeft = Offset((x(minute) - text.size.width / 2).coerceIn(0f, size.width - text.size.width), bottom + 6.dp.toPx()))
        }
    }
}
