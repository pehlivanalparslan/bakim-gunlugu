package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DoseChanges
import org.bakimgunlugu.core.DoseEstimate
import org.bakimgunlugu.core.DoseSettings
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatNumber

/** K/İ ve İDF'nin kayıtlardan tahmini. Kişi seçip uygulamadıkça hiçbir ayar değişmez. */
@Composable
internal fun EstimateScreen(model: DayViewModel, modifier: Modifier, onClose: () -> Unit, onChanged: (DoseSettings) -> Unit, onDraft: (List<DoseEstimate.Draft>) -> Unit) {
    val scope = rememberCoroutineScope()
    var estimate by remember { mutableStateOf<DoseEstimate?>(null) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }

    suspend fun load() {
        busy = true
        try {
            estimate = model.request { it.doseEstimate() }
        } catch (e: DiaryException) {
            estimate = null
            // Uygulama hatası varsa o görünür kalır.
            error = error ?: e.message
        }
        chosen = emptySet()
        busy = false
    }
    fun change(message: String, work: (Diary) -> DoseSettings) {
        if (busy) return
        busy = true
        error = null
        done = null
        scope.launch {
            try {
                onChanged(model.request(work))
                done = message
            } catch (e: DiaryException) {
                error = e.message
            }
            // Reddedildiyse de ekrandaki değerler eskimiştir.
            load()
        }
    }
    LaunchedEffect(Unit) { load() }

    BackHandler { if (!busy) onClose() }
    val shown = estimate
    val editable = model.may("settings")
    val offers = shown?.rows.orEmpty().filter { it.offer != null }
    val selected = offers.filter { it.id in chosen }
    FormPage(modifier, "Kayıtlardan K/İ ve İDF", !busy, onClose, actions = {
        Problem(error)
        when {
            shown == null -> if (!busy) MainButton("Yeniden dene") {
                error = null
                scope.launch { load() }
            }
            editable && offers.isNotEmpty() -> MainButton(if (selected.isEmpty()) "Uygulamak istediklerinizi seçin" else "Seçilenleri uygula (${selected.size})", !busy && selected.isNotEmpty()) {
                change("Seçtiğiniz değerler doz ayarlarınıza yazıldı.") { it.applyEstimate(DoseChanges.of(selected)) }
            }
            editable && shown.draft != null -> MainButton("Bu değerlerle doz ayarlarımı doldur", !busy) { onDraft(shown.draft!!) }
        }
    }) {
        done?.let { Notice { NoticeText(it) } }
        if (shown == null) {
            if (busy) Text("Hesaplanıyor…", color = Tint.muted)
            return@FormPage
        }
        if (shown.blocked != null) Notice { NoticeText(shown.blocked!!) }
        else {
            Text("Son ${shown.days} günde yazdığınız öğün, doz ve sensör değerlerinden hesaplandı. Uygulayıp uygulamamak size kalmış.")
            // Hiç uygun kaydı olmayan saatler ayrı kart yerine tek listede durur.
            val (empty, rows) = shown.rows.partition { it.empty }
            rows.forEach { row ->
                EstimateRow(row, row.id in chosen, editable, !busy) { chosen = if (row.id in chosen) chosen - row.id else chosen + row.id }
            }
            if (empty.isNotEmpty()) Panel {
                Column(verticalArrangement = gap) {
                    Heading("Henüz hesaplanamayanlar", style = Type.section)
                    empty.forEach { Text("${it.title}: ${it.text}") }
                }
            }
            if (offers.isNotEmpty() && !editable) Small("Bu ayarları değiştirme izniniz yok.")
            if (shown.skipped.isNotEmpty()) Panel {
                Expandable("Kullanılmayan kayıtlar (${shown.skipped.sumOf { it.count }})") { shown.skipped.forEach { Text("• ${it.text}: ${it.count}") } }
            }
            shown.notes.forEach { Small("• $it") }
        }
        val previous = shown.previous
        if (previous != null && editable) Panel {
            Column(verticalArrangement = gap) {
                Heading("Önceki değerler", style = Type.section)
                Small("${formatDateTime(previous.at)} tarihine kadar")
                previous.periods.forEach { Text("${it.from}: K/İ ${formatNumber(it.gramsPerUnit)} g, İDF ${formatNumber(it.mgDlPerUnit)} mg/dL") }
                SecondButton("Önceki değerlere dön", !busy) { change("Önceki değerlere dönüldü.") { it.restoreRatios() } }
            }
        }
    }
}

@Composable
private fun EstimateRow(row: DoseEstimate.Row, selected: Boolean, editable: Boolean, enabled: Boolean, onToggle: () -> Unit) = Panel {
    fun amount(value: Double) = "${formatNumber(value)} ${row.unit}"
    Column(verticalArrangement = gap) {
        Heading(row.title, style = Type.section)
        row.current?.let { Text("Ayarınız: ${amount(it)}", style = Type.label) }
        row.value?.let { Text("Kayıtlardan çıkan: ${amount(it)}", style = Type.label) }
        Text(row.text)
        val offer = row.offer
        val current = row.current
        if (offer != null && current != null) {
            if (editable) Row(
                Modifier.fillMaxWidth().toggleable(selected, enabled, Role.Checkbox) { onToggle() }.heightIn(min = 48.dp), gap, Alignment.CenterVertically,
            ) {
                Checkbox(selected, onCheckedChange = null)
                Text("${formatNumber(current)} yerine ${amount(offer)} kullan", style = Type.label)
            } else Text("Önerilen: ${amount(offer)}", style = Type.label)
        }
        if (row.records.isNotEmpty()) Expandable("Dayandığı kayıtlar (${row.records.size})") {
            row.records.forEach { r ->
                Small("• " + listOfNotNull(formatDateTime(r.at), r.name, r.carbsG?.let { "${formatNumber(it)} g" }, "${formatNumber(r.units)} ünite", "şeker ${r.startMgDl} → ${r.endMgDl}")
                    .joinToString(", ") + (r.value?.let { "; tek başına ${amount(it)}" } ?: ""))
            }
        }
    }
}

@Composable
private fun Expandable(title: String, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    SecondButton(if (open) "Gizle: $title" else title) { open = !open }
    if (open) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}
