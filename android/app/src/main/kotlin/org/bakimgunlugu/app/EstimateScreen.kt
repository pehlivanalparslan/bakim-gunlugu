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
import org.bakimgunlugu.core.AiAnswer
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DoseChanges
import org.bakimgunlugu.core.DoseEstimate
import org.bakimgunlugu.core.DoseSettings
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.tr

/** Seçilen değeri kimin önerdiği. */
private enum class Source { APP, AI }

/** K/İ ve İDF'nin kayıtlardan tahmini. Kişi seçip uygulamadıkça hiçbir ayar değişmez. */
@Composable
internal fun EstimateScreen(model: DayViewModel, modifier: Modifier, onClose: () -> Unit, onChanged: (DoseSettings) -> Unit, onDraft: (List<DoseEstimate.Draft>) -> Unit) {
    val scope = rememberCoroutineScope()
    var estimate by remember { mutableStateOf<DoseEstimate?>(null) }
    var chosen by remember { mutableStateOf(emptyMap<String, Source>()) }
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
        chosen = emptyMap()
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
    val ai = rememberAiComment(model) { diary, again -> diary.askAiEstimate(again) }
    LaunchedEffect(shown) { ai.update(shown, null) }
    // Yeni yorumun değeri, önceki seçimle kendiliğinden uygulanmasın.
    ai.asking = { chosen = chosen.filterValues { it == Source.APP } }
    fun proposal(row: DoseEstimate.Row) = ai.answer?.proposals?.firstOrNull { it.id == row.id && it.from == row.current && row.offer != null }
    val selected = offers.mapNotNull { row ->
        val current = row.current ?: return@mapNotNull null
        when (chosen[row.id]) {
            Source.APP -> DoseChanges.Change(row.id, current, row.offer!!)
            Source.AI -> proposal(row)?.let { DoseChanges.Change(row.id, it.from, it.to, true) }
            null -> null
        }
    }
    FormPage(modifier, tr("Kayıtlardan K/İ ve İDF"), !busy, onClose, actions = {
        Problem(error)
        when {
            shown == null -> if (!busy) MainButton(tr("Yeniden dene")) {
                error = null
                scope.launch { load() }
            }
            editable && offers.isNotEmpty() -> MainButton(if (selected.isEmpty()) tr("Uygulamak istediklerinizi seçin") else tr("Seçilenleri uygula ({0})", selected.size), !busy && selected.isNotEmpty()) {
                change(tr("Seçtiğiniz değerler doz ayarlarınıza yazıldı.")) { it.applyEstimate(DoseChanges(selected)) }
            }
            editable && shown.draft != null -> MainButton(tr("Bu değerlerle doz ayarlarımı doldur"), !busy) { onDraft(shown.draft!!) }
        }
    }) {
        done?.let { Notice { NoticeText(it) } }
        if (shown == null) {
            if (busy) Text(tr("Hesaplanıyor…"), color = Tint.muted)
            return@FormPage
        }
        if (shown.blocked != null) Notice { NoticeText(shown.blocked!!) }
        else {
            Text(tr("Son {0} günde yazdığınız öğün, doz ve sensör değerlerinden hesaplandı. Uygulayıp uygulamamak size kalmış.", shown.days))
            // Hiç uygun kaydı olmayan saatler ayrı kart yerine tek listede durur.
            val (empty, rows) = shown.rows.partition { it.empty }
            rows.forEach { row ->
                EstimateRow(row, proposal(row), chosen[row.id], editable, !busy) { chosen = if (chosen[row.id] == it) chosen - row.id else chosen + (row.id to it) }
            }
            if (empty.isNotEmpty()) Panel {
                Column(verticalArrangement = gap) {
                    Heading(tr("Henüz hesaplanamayanlar"), style = Type.section)
                    empty.forEach { Text("${it.title}: ${it.text}") }
                }
            }
            AiPanel(ai)
            if (offers.isNotEmpty() && !editable) Small(tr("Bu ayarları değiştirme izniniz yok."))
            if (shown.skipped.isNotEmpty()) Panel {
                Expandable(tr("Kullanılmayan kayıtlar ({0})", shown.skipped.sumOf { it.count })) { shown.skipped.forEach { Text("• ${it.text}: ${it.count}") } }
            }
            shown.notes.forEach { Small("• $it") }
        }
        val previous = shown.previous
        if (previous != null && editable) Panel {
            Column(verticalArrangement = gap) {
                Heading(tr("Önceki değerler"), style = Type.section)
                Small(tr("{0} tarihine kadar", formatDateTime(previous.at)))
                previous.periods.forEach { Text(tr("{0}: K/İ {1} g, İDF {2} mg/dL", it.from, formatNumber(it.gramsPerUnit), formatNumber(it.mgDlPerUnit))) }
                SecondButton(tr("Önceki değerlere dön"), !busy) { change(tr("Önceki değerlere dönüldü.")) { it.restoreRatios() } }
            }
        }
    }
}

@Composable
private fun EstimateRow(
    row: DoseEstimate.Row, proposal: AiAnswer.Proposal?, selected: Source?, editable: Boolean, enabled: Boolean, onToggle: (Source) -> Unit,
) = Panel {
    fun amount(value: Double) = "${formatNumber(value)} ${row.unit}"
    Column(verticalArrangement = gap) {
        Heading(row.title, style = Type.section)
        row.current?.let { Text(tr("Ayarınız: {0}", amount(it)), style = Type.label) }
        row.value?.let { Text(tr("Kayıtlardan çıkan: {0}", amount(it)), style = Type.label) }
        Text(row.text)
        val offer = row.offer
        val current = row.current
        if (offer != null && current != null) {
            if (editable) Choose(tr("{0} yerine {1} kullan", formatNumber(current), amount(offer)), selected == Source.APP, enabled) { onToggle(Source.APP) }
            else Text(tr("Önerilen: {0}", amount(offer)), style = Type.label)
            if (proposal != null) {
                Text((if (proposal.to == offer) tr("Yapay zeka da bu değeri öneriyor:") else tr("Yapay zekanın önerisi {0}:", amount(proposal.to))) + " " + proposal.reason)
                if (proposal.to != offer && editable) {
                    Choose(tr("{0} yerine {1} kullan (yapay zeka)", formatNumber(current), amount(proposal.to)), selected == Source.AI, enabled) { onToggle(Source.AI) }
                }
            }
        }
        if (row.records.isNotEmpty()) Expandable(tr("Dayandığı kayıtlar ({0})", row.records.size)) {
            row.records.forEach { r ->
                Small("• " + listOfNotNull(formatDateTime(r.at), r.name, r.carbsG?.let { "${formatNumber(it)} g" }, tr("{0} ünite", formatNumber(r.units)), tr("şeker {0} → {1}", r.startMgDl, r.endMgDl))
                    .joinToString(", ") + (r.value?.let { tr("; tek başına {0}", amount(it)) } ?: ""))
            }
        }
    }
}

@Composable
private fun Choose(label: String, selected: Boolean, enabled: Boolean, onToggle: () -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(selected, enabled, Role.Checkbox) { onToggle() }.heightIn(min = 48.dp), gap, Alignment.CenterVertically,
) {
    Checkbox(selected, onCheckedChange = null)
    Text(label, style = Type.label)
}

@Composable
private fun Expandable(title: String, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    SecondButton(if (open) tr("Gizle: {0}", title) else title) { open = !open }
    if (open) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}
