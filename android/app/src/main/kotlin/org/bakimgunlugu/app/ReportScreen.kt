@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.Band
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.ENOUGH_COVERAGE
import org.bakimgunlugu.core.HourBand
import org.bakimgunlugu.core.Report
import org.bakimgunlugu.core.ReportDay
import org.bakimgunlugu.core.Target
import org.bakimgunlugu.core.changeText
import org.bakimgunlugu.core.dayText
import org.bakimgunlugu.core.formatDayMonth
import org.bakimgunlugu.core.formatPercent
import org.bakimgunlugu.core.hourText
import org.bakimgunlugu.core.perDay
import org.bakimgunlugu.core.reportPeriods
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.trKey
import org.bakimgunlugu.core.trOf

private enum class Section(private val labelKey: String) {
    GLUCOSE(trKey("Şeker")), MEALS(trKey("Öğünler")), INSULIN(trKey("İnsülin")), SLEEP(trKey("Uyku")), VISIT(trKey("Randevu"));

    val label get() = trOf(labelKey)
}

private class Loaded(val section: Section, val days: Int, val error: String? = null, val show: (@Composable (reload: () -> Unit) -> Unit)? = null)

private suspend fun DayViewModel.read(section: Section, days: Int): Loaded {
    return when (section) {
        Section.GLUCOSE -> request { it.report(days) }.let { Loaded(section, days) { reload -> Content(it, this, reload) } }
        Section.MEALS -> request { it.meals(days) }.let { Loaded(section, days) { _ -> MealsContent(it, personal) } }
        Section.INSULIN -> request { it.sensitivity() }.let { Loaded(section, days) { _ -> SensitivityContent(it, personal) } }
        Section.SLEEP -> request { it.sleep(days) }.let { Loaded(section, days) { reload -> SleepContent(it, this, reload) } }
        Section.VISIT -> request { it.visit(days) }.let { Loaded(section, days) { _ -> VisitContent(it, personal) } }
    }
}

@Composable
fun ReportScreen(model: DayViewModel) {
    var section by rememberSaveable { mutableStateOf(Section.GLUCOSE) }
    var days by rememberSaveable { mutableIntStateOf(14) }
    var attempt by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf<Loaded?>(null) }
    val signedOut = model.state is DayState.SignedOut
    // Uyku ve randevu özeti yalnız günlük sahibine açıktır.
    fun visible(s: Section) = when (s) {
        Section.GLUCOSE, Section.MEALS -> true
        Section.INSULIN -> model.may("dose", "history")
        Section.SLEEP, Section.VISIT -> model.owner
    }
    if (!visible(section)) section = Section.GLUCOSE
    LaunchedEffect(section, days, attempt, model.who, signedOut) {
        if (signedOut) return@LaunchedEffect
        loaded = try {
            model.read(section, days)
        } catch (e: DiaryException) {
            Loaded(section, days, e.message)
        }
    }
    Scaffold { insets ->
        val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
        if (signedOut || model.connecting) {
            DiarySignIn(model, body)
            return@Scaffold
        }
        Column(body.verticalScroll(rememberScrollState())) {
            TopBar(tr("Rapor"))
            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 24.dp), gap) {
                Choice(Section.entries.filter(::visible), section, { it.label }) { section = it }
                // Duyarlılık hep son 12 haftadan hesaplanır.
                if (section != Section.INSULIN) Choice(reportPeriods, reportPeriods.first { it.first == days }, { it.second }) { days = it.first }
                // Başka dönemin sonucu yeni başlık altında görünmez.
                val current = loaded?.takeIf { it.days == days && it.section == section }
                val show = current?.show
                when {
                    current == null -> Text(tr("Yükleniyor…"), Modifier.padding(8.dp), color = Tint.muted)
                    show == null -> {
                        Problem(tr("Rapor alınamadı. {0}", current.error))
                        SecondButton(tr("Yeniden dene")) { loaded = null; attempt++ }
                    }
                    else -> show { attempt++ }
                }
            }
        }
    }
}

@Composable
private fun bandColor(code: String) = when (code) {
    "VERY_LOW" -> Tint.rangeVeryLow
    "LOW" -> Tint.rangeLow
    "IN_RANGE" -> Tint.glucose
    "HIGH" -> Tint.rangeHigh
    else -> Tint.rangeVeryHigh
}

@Composable
private fun Content(report: Report, model: DayViewModel, reload: () -> Unit) {
    val target = report.target
    Small(tr("{0} – {1}. Ölçülen süre {2}, {3} günde veri var.", formatDayMonth(report.from), formatDayMonth(report.to), formatPercent(report.coveragePercent), report.daysWithData) +
        if (model.personal) "" else tr(" Örnek veri."), Modifier.padding(horizontal = 8.dp))
    if (report.coveragePercent < ENOUGH_COVERAGE && report.bands.isNotEmpty()) {
        Problem(tr("Bu dönemin yalnız bir kısmı ölçüldü. Yüzdeler ölçülen süreye göredir; ölçülmeyen süre hiçbir aralığa yazılmadı."))
    }
    Panel {
        Heading(tr("Hedef aralıkta geçen süre"), style = Type.section)
        val inRange = report.inRange
        if (inRange == null) Text(tr("Veri yok"), Modifier.padding(vertical = 6.dp), color = Tint.muted, style = Type.question) else {
            Text(formatPercent(inRange.percent), style = Type.total)
            Small(tr("Günde ortalama {0}. {1}–{2} mg/dL, hedef en az %{3}.", perDay(inRange.percent), target.lowMgDl, target.highMgDl, target.goalPercent))
            changeText(report)?.let { Small("$it.") }
            Row(Modifier.padding(top = 14.dp, bottom = 6.dp).fillMaxWidth().height(28.dp), Arrangement.spacedBy(2.dp)) {
                report.bands.filter { it.percent > 0 }.forEach {
                    Box(Modifier.weight(max(it.percent, 1.0).toFloat()).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(bandColor(it.code)))
                }
            }
            report.bands.reversed().forEachIndexed { i, band ->
                if (i > 0) HorizontalDivider(color = Tint.line)
                BandRow(band)
            }
        }
        TargetForm(target, model, reload)
    }
    Panel {
        Heading(tr("Ne yapabilirsiniz?"), style = Type.section)
        Small(tr("Son {0} güne göre, önem sırasıyla.", report.adviceDays))
        report.advice.forEach { advice ->
            val color = when (advice.kind) { "LOW" -> Tint.rangeLow; "GOAL" -> Tint.glucose; "DATA" -> Tint.muted; else -> Tint.rangeHigh }
            Row(Modifier.padding(top = 14.dp).height(IntrinsicSize.Min).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(color))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(advice.title, style = Type.bodyStrong)
                    Small(advice.finding)
                    Text(advice.action)
                }
            }
        }
        if (report.advice.any { it.kind == "LOW" || it.kind == "HIGH" }) {
            Small(tr("Bir seferde tek ayarı, küçük bir adımla değiştirin ve sonucu en az 3 gün izleyin. Hastalık, egzersiz veya set sorunu gibi nedenleri siz ayırın."),
                Modifier.padding(top = 14.dp))
        }
    }
    if (report.hours.isNotEmpty()) Panel {
        Heading(tr("Günün saatlerine göre"), style = Type.section)
        HoursPlot(report.hours, target)
    }
    if (report.bands.isNotEmpty()) Panel {
        Heading(tr("Gün gün hedef aralıkta geçen süre"), style = Type.section)
        DaysPlot(report.daily, target.goalPercent)
    }
    report.averageMgDl?.let { average ->
        Panel {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Figure(tr("Ortalama şeker"), "${average.roundToInt()} mg/dL")
                report.deviationMgDl?.let { Figure(tr("Standart sapma"), "${it.roundToInt()} mg/dL") }
                report.variationPercent?.let { Figure(tr("Değişkenlik (en çok %36)"), formatPercent(it)) }
                Figure(tr("Tahmini A1c"), report.estimatedA1cPercent?.let(::formatPercent) ?: tr("Yeterli veri yok"))
                report.lowEpisodes?.let { Figure(tr("Düşük dönem"), tr("{0} kez", it)) }
                report.highEpisodes?.let { Figure(tr("Yüksek dönem"), tr("{0} kez", it)) }
            }
            if (report.lowEpisodes != null) Small(tr("En az 15 dakika hedefin altında veya üstünde kalınan her dönem bir kez sayılır."), Modifier.padding(top = 10.dp))
            Small(tr("Tahmini A1c en az 14 günün %70'i ölçülünce hesaplanır; laboratuvar sonucunun yerini tutmaz."), Modifier.padding(top = 10.dp))
        }
    }
    Small(tr("{0}. Parmak ucu ölçümleri rapora katılmaz.", (report.sources.joinToString("; ") { tr("{0}: {1} ölçüm", it.name, it.readings) }.ifEmpty { tr("Bu dönemde sensör ölçümü yok") })), Modifier.padding(horizontal = 8.dp))
}

@Composable
private fun Figure(label: String, value: String) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Small(label)
    Text(value, style = Type.section)
}

@Composable
private fun BandRow(band: Band) = Row(
    Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp),
) {
    Box(Modifier.padding(top = 5.dp).size(12.dp).clip(RoundedCornerShape(3.dp)).background(bandColor(band.code)))
    Column(Modifier.weight(1f)) {
        Text(band.title, style = Type.bodyStrong)
        Small(tr("{0}, günde {1}", band.limits, perDay(band.percent)))
    }
    Text(formatPercent(band.percent), style = Type.section)
}

@Composable
private fun TargetForm(target: Target, model: DayViewModel, onSaved: () -> Unit) {
    if (!model.may("settings")) return
    var open by rememberSaveable { mutableStateOf(false) }
    if (!open) {
        Box(Modifier.padding(top = 12.dp)) { SecondButton(tr("Hedefi değiştir")) { open = true } }
        return
    }
    val scope = rememberCoroutineScope()
    var low by rememberSaveable { mutableStateOf("${target.lowMgDl}") }
    var high by rememberSaveable { mutableStateOf("${target.highMgDl}") }
    var goal by rememberSaveable { mutableStateOf("${target.goalPercent}") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(top = 16.dp), gap) {
        Field(tr("Alt sınır (mg/dL)"), low, !busy, KeyboardType.Number) { low = it }
        Field(tr("Üst sınır (mg/dL)"), high, !busy, KeyboardType.Number) { high = it }
        Field(tr("En az süre (%)"), goal, !busy, KeyboardType.Number) { goal = it }
        Small(tr("Çoğu yetişkin için yaygın hedef 70–180 mg/dL aralığında en az %70'tir. Gebelikte ve ileri yaşta farklıdır."))
        Problem(error)
        MainButton(tr("Hedefi kaydet"), !busy) {
            val next = listOf(low, high, goal).map { it.trim().toIntOrNull() }
            if (next.any { it == null }) {
                error = tr("Üç alana da tam sayı yazın.")
                return@MainButton
            }
            busy = true
            error = null
            scope.launch {
                try {
                    model.request { it.saveTarget(Target(next[0]!!, next[1]!!, next[2]!!)) }
                    open = false
                    onSaved()
                } catch (e: DiaryException) {
                    error = e.message
                } finally {
                    busy = false
                }
            }
        }
        SecondButton(tr("Vazgeç"), !busy) { open = false }
    }
}

private val AxisWidth = 40.dp

/** Saat saat tipik değer ve yayılım. Ölçümü olmayan saatte çizgi kesilir. */
@Composable
private fun HoursPlot(hours: List<HourBand>, target: Target) {
    var picked by remember(hours) { mutableStateOf<HourBand?>(null) }
    val measurer = rememberTextMeasurer()
    val label = Type.chart.copy(color = Tint.muted)
    val (grid, band, ink) = Triple(Tint.line, Tint.glucoseBand, Tint.text)
    val glucose = Tint.glucose
    val scale = LocalDensity.current.fontScale
    val top = min(50, hours.minOf { it.p10 }) to max(250, hours.maxOf { it.p90 })
    val high = hours.maxBy { it.median }
    val low = hours.minBy { it.median }
    Canvas(
        Modifier.padding(top = 12.dp).fillMaxWidth().height(200.dp + 24.dp * scale)
            .semantics { contentDescription = tr("Saatlere göre tipik şeker. En yüksek saat {0}, {1} mg/dL. En düşük saat {2}, {3} mg/dL.", high.hour, high.median, low.hour, low.median) }
            .pointerInput(hours) {
                detectTapGestures { at ->
                    val left = AxisWidth.toPx() * scale
                    val hour = (at.x - left) / (size.width - left) * 24 - 0.5f
                    picked = hours.minBy { abs(it.hour - hour) }
                }
            },
    ) {
        val left = AxisWidth.toPx() * scale
        val bottom = 200.dp.toPx()
        val start = 8.dp.toPx()
        fun x(hour: Int) = left + (hour + 0.5f) / 24 * (size.width - left)
        fun y(value: Int) = start + (top.second - value).toFloat() / (top.second - top.first) * (bottom - start)
        drawRect(band, Offset(left, y(target.highMgDl)), Size(size.width - left, y(target.lowMgDl) - y(target.highMgDl)))
        listOf(target.lowMgDl, target.highMgDl, 250).forEach {
            drawLine(grid, Offset(left, y(it)), Offset(size.width, y(it)), 1.dp.toPx())
            val text = measurer.measure("$it", label)
            drawText(text, topLeft = Offset(left - 8.dp.toPx() - text.size.width, y(it) - text.size.height / 2))
        }
        val runs = mutableListOf<MutableList<HourBand>>()
        hours.forEach { if (runs.lastOrNull()?.last()?.hour == it.hour - 1) runs.last() += it else runs += mutableListOf(it) }
        fun area(run: List<HourBand>, from: (HourBand) -> Int, to: (HourBand) -> Int) = Path().apply {
            run.forEachIndexed { i, h -> if (i == 0) moveTo(x(h.hour), y(to(h))) else lineTo(x(h.hour), y(to(h))) }
            run.reversed().forEach { lineTo(x(it.hour), y(from(it))) }
            close()
        }
        runs.forEach { run ->
            drawPath(area(run, { it.p10 }, { it.p90 }), glucose, 0.14f)
            drawPath(area(run, { it.p25 }, { it.p75 }), glucose, 0.3f)
            run.zipWithNext { a, b -> drawLine(glucose, Offset(x(a.hour), y(a.median)), Offset(x(b.hour), y(b.median)), 2.dp.toPx(), StrokeCap.Round) }
            if (run.size == 1) drawCircle(glucose, 4.dp.toPx(), Offset(x(run[0].hour), y(run[0].median)))
        }
        for (hour in 0..24 step if (scale <= 1.3f) 6 else 12) {
            val text = measurer.measure("%02d:00".format(hour), label)
            val at = left + hour / 24f * (size.width - left)
            drawText(text, topLeft = Offset((at - text.size.width / 2).coerceIn(left, size.width - text.size.width), bottom + 6.dp.toPx()))
        }
        picked?.let { drawLine(ink, Offset(x(it.hour), start), Offset(x(it.hour), bottom), 1.5.dp.toPx()) }
    }
    Readout(picked?.let(::hourText) ?: tr("Çizgi tipik (ortanca) değer; koyu alan sürenin yarısı, açık alan yüzde 80'i. Değer için dokunun."))
}

/** Her gün bir sütun; ölçülmeyen gün boş kalır, yarıdan az ölçülen gün soluk çizilir. */
@Composable
private fun DaysPlot(daily: List<ReportDay>, goal: Int) {
    var picked by remember(daily) { mutableStateOf<ReportDay?>(null) }
    val measurer = rememberTextMeasurer()
    val label = Type.chart.copy(color = Tint.muted)
    val (grid, ink, muted) = Triple(Tint.line, Tint.text, Tint.muted)
    val glucose: Color = Tint.glucose
    val scale = LocalDensity.current.fontScale
    val measured = daily.mapNotNull { it.inRangePercent }
    Canvas(
        Modifier.padding(top = 12.dp).fillMaxWidth().height(140.dp + 24.dp * scale)
            .semantics { contentDescription = tr("Ölçülen {0} günden {1} tanesinde hedefe ulaşıldı.", measured.size, measured.count { it >= goal }) }
            .pointerInput(daily) {
                detectTapGestures { at ->
                    val left = AxisWidth.toPx() * scale
                    picked = daily[((at.x - left) / (size.width - left) * daily.size).toInt().coerceIn(daily.indices)]
                }
            },
    ) {
        val left = AxisWidth.toPx() * scale
        val bottom = 140.dp.toPx()
        val start = 8.dp.toPx()
        val slot = (size.width - left) / daily.size
        val bar = (slot - 2.dp.toPx()).coerceIn(1.dp.toPx(), 24.dp.toPx())
        fun y(percent: Double) = bottom - (percent / 100).toFloat() * (bottom - start)
        listOf(0, 50, 100).forEach {
            val at = y(it.toDouble())
            drawLine(grid, Offset(left, at), Offset(size.width, at), 1.dp.toPx())
            val text = measurer.measure(tr("%{0}", it), label)
            drawText(text, topLeft = Offset(left - 6.dp.toPx() - text.size.width, at - text.size.height / 2))
        }
        daily.forEachIndexed { i, day ->
            val percent = day.inRangePercent ?: return@forEachIndexed
            val from = left + i * slot + (slot - bar) / 2
            val corner = CornerRadius(min(4.dp.toPx(), bar / 2))
            val shape = Path().apply { addRoundRect(RoundRect(Rect(from, y(percent), from + bar, bottom), topLeft = corner, topRight = corner)) }
            drawPath(shape, glucose, if (day.measuredMinutes < 720) 0.4f else 1f)
        }
        drawLine(muted, Offset(left, y(goal.toDouble())), Offset(size.width, y(goal.toDouble())), 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        drawText(measurer.measure(formatDayMonth(daily.first().day), label), topLeft = Offset(left, bottom + 6.dp.toPx()))
        val last = measurer.measure(formatDayMonth(daily.last().day), label)
        drawText(last, topLeft = Offset(size.width - last.size.width, bottom + 6.dp.toPx()))
        picked?.let {
            val at = left + (daily.indexOf(it) + 0.5f) * slot
            drawLine(ink, Offset(at, start), Offset(at, bottom), 1.5.dp.toPx())
        }
    }
    Readout(picked?.let(::dayText) ?: tr("Kesikli çizgi hedefiniz (%{0}). Soluk sütun yarıdan az ölçülen, boş yer ölçülmeyen gündür. Gün için dokunun.", goal))
}

@Composable
private fun Readout(text: String) = Small(text, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
