package org.bakimgunlugu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.max
import org.bakimgunlugu.core.Sensitivity
import org.bakimgunlugu.core.formatDayMonth
import org.bakimgunlugu.core.tr

/** 1 ünitenin şekeri ne kadar düşürdüğü. Hiçbir ayarı değiştirmez. */
@Composable
internal fun SensitivityContent(report: Sensitivity, personal: Boolean) {
    Small(tr("{0} – {1}, {2} uygun düzeltme.", formatDayMonth(report.from), formatDayMonth(report.to), report.records) + if (personal) "" else tr(" Örnek veri."),
        Modifier.padding(horizontal = 8.dp))
    report.blocked?.let {
        Problem(it)
        return
    }
    val scale = report.scale
    Groups(tr("Günün saatlerine göre"), tr("1 ünite insülinin 4 saatte düşürdüğü şeker. Büyük değer, daha yüksek duyarlılık demektir."), report.hours, scale)
    Groups(tr("Zaman içinde"), null, report.periods, scale)
    report.links.forEach { Groups(it.title, it.text, it.groups, scale) }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(tr("Bu sonuç nasıl okunur?"), style = Type.section)
            report.notes.forEach { Small("• $it") }
            if (report.skipped.isNotEmpty()) {
                Text(tr("Kullanılmayan kayıtlar ({0})", report.skipped.sumOf { it.count }), style = Type.bodyStrong)
                report.skipped.forEach { Small("• ${it.text}: ${it.count}") }
            }
        }
    }
}

@Composable
private fun Groups(title: String, note: String?, groups: List<Sensitivity.Group>, scale: Double) = Panel {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Heading(title, style = Type.section)
        note?.let { Text(it) }
        groups.forEach { group ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
                TitleRow {
                    Text(group.title, style = Type.bodyStrong)
                    group.range?.let { Text(it, style = Type.bodyStrong) }
                }
                if (group.range != null) Span(group, scale)
                Small(group.text)
            }
        }
        if (groups.any { it.range != null && it.currentMgDl != null }) Small(tr("Dikey çizgi, girdiğiniz İDF."))
    }
}

@Composable
private fun Span(group: Sensitivity.Group, scale: Double) {
    val track = Tint.line
    val bar = Tint.insulin
    val own = Tint.text
    Canvas(Modifier.fillMaxWidth().height(18.dp)) {
        fun x(value: Number) = (value.toDouble() / scale * size.width).toFloat()
        val thick = 10.dp.toPx()
        val top = (size.height - thick) / 2
        val round = CornerRadius(4.dp.toPx())
        drawRoundRect(track, Offset(0f, top), Size(size.width, thick), round)
        drawRoundRect(bar, Offset(x(group.lowMgDl!!), top), Size(max(4.dp.toPx(), x(group.highMgDl!! - group.lowMgDl!!)), thick), round)
        group.currentMgDl?.let { drawLine(own, Offset(x(it), 0f), Offset(x(it), size.height), 2.dp.toPx()) }
    }
}
