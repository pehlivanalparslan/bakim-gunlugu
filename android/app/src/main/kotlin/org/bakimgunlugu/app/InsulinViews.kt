package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.Instant
import org.bakimgunlugu.core.Basal
import org.bakimgunlugu.core.Bolus
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

/** Canlı ekrandaki özet: son bolus, süren geçici bazal ve bütün kayıtlara geçiş. */
@Composable
internal fun InsulinSummary(model: LiveViewModel, vendor: Vendor, now: Instant) {
    val log = model.insulin
    Heading(tr("İnsülin"), style = Type.section)
    model.insulinError?.let {
        Problem(
            if (it == SourceError.BAD_LOGIN) tr("{0} insülin kayıtlarını okuma izni vermedi. Erişim anahtarının yetkisini kontrol edin.", vendor.title)
            else tr("İnsülin kayıtları okunamadı. {0}", it.text(vendor)),
        )
    }
    if (log == null) {
        if (model.insulinError == null) Small(tr("Yükleniyor…"))
        return
    }
    Panel {
        val last = log.boluses.firstOrNull()
        if (last != null) BolusRow(last, tr("Son bolus")) else Text(tr("Son 24 saatte bolus kaydı yok. Kaynağa yazılmamış bir doz burada görünmez."))
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Tint.line)
        val basal = log.currentBasal(now)
        if (basal != null) BasalRow(basal, tr("Süren bazal")) else Small(tr("Süren geçici bazal kaydı yok. Programlı bazal burada görünmez."))
        model.insulinReadAt?.let { Small(tr("{0} {1} saatinde okundu", vendor.title, formatClock(it)), Modifier.padding(top = 12.dp)) }
    }
    SecondButton(tr("Son 24 saatin insülin kayıtları")) { model.showInsulin = true }
}

@Composable
internal fun InsulinHistory(model: LiveViewModel, modifier: Modifier) {
    val log = model.insulin ?: return
    val close = { model.showInsulin = false }
    BackHandler(onBack = close)
    Column(modifier) {
        TopBar(tr("İnsülin kayıtları"), onClose = close)
        LazyColumn(contentPadding = PaddingValues(20.dp)) {
            item {
                Column(Modifier.padding(bottom = 20.dp), gap) {
                    Small(tr("Kayıtlar kaynaktaki gibi gösterilir; toplam hesaplanmaz. Süren veya yarıda kesilen bolusun miktarı sonradan düzelebilir. Aynı dozu iki uygulama yazdıysa iki kez görünür."))
                    if (log.incomplete) Problem(tr("Bazı kayıtlar alınamadı. Liste eksik."))
                }
            }
            section(tr("Boluslar"), log.boluses) { BolusRow(it, it.title) }
            section(tr("Geçici bazallar"), log.basals) { BasalRow(it, tr("Geçici bazal")) }
            item { Small(tr("Hız, verilen miktar değildir. Programlı bazal burada görünmez.")) }
        }
    }
}

private fun <T> LazyListScope.section(title: String, rows: List<T>, row: @Composable (T) -> Unit) {
    item { Heading(title, Modifier.padding(bottom = 10.dp), Type.section) }
    if (rows.isEmpty()) item { Small(tr("Kayıt yok")) }
    itemsIndexed(rows) { i, it ->
        Column(Modifier.fillMaxWidth().clip(rowShape(i, rows.size)).background(Tint.surface).outlined(rowShape(i, rows.size))) {
            if (i > 0) HorizontalDivider(color = Tint.line)
            Column(Modifier.padding(16.dp, 12.dp)) { row(it) }
        }
    }
    item { Column(Modifier.padding(bottom = 24.dp)) {} }
}

@Composable
private fun BolusRow(bolus: Bolus, label: String) = Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
    Small("${formatClock(bolus.time)} · $label")
    Text(bolus.amountText, style = Type.bodyStrong)
    bolus.enteredBy?.let { Small(it) }
}

@Composable
private fun BasalRow(basal: Basal, label: String) = Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
    Small("${formatClock(basal.start)}–${basal.end?.let { formatClock(it) } ?: tr("sürüyor")} · $label")
    Text(basal.rate.text, style = Type.bodyStrong)
}
