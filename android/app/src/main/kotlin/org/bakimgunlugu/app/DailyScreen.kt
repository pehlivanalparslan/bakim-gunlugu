@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.CareEvent
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Filter
import org.bakimgunlugu.core.Item
import org.bakimgunlugu.core.SeparateChoice
import org.bakimgunlugu.core.addDays
import org.bakimgunlugu.core.ageMinutes
import org.bakimgunlugu.core.detailFields
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatDay
import org.bakimgunlugu.core.formatTime
import org.bakimgunlugu.core.formatUnits
import org.bakimgunlugu.core.gapText
import org.bakimgunlugu.core.separateChoice
import org.bakimgunlugu.core.toItems

internal val gap = Arrangement.spacedBy(12.dp)

@Composable
fun DailyScreen(model: DayViewModel) {
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var open by remember { mutableStateOf<Item?>(null) }

    Scaffold { insets ->
        val item = open
        val state = model.state
        val body = Modifier.fillMaxSize().padding(insets)
        if (model.personal && state is DayState.Loaded && item == null && !model.formOpen) KeepFresh(model)
        when {
            model.connecting || state is DayState.SignedOut -> DiaryForm(body) { DiarySignIn(model) }
            model.draft != null -> DiaryForm(body) { EntryForm(model, model.draft!!) }
            item != null -> {
                BackHandler { open = null }
                Details(item, (state as? DayState.Loaded)?.view?.events.orEmpty(), body, model::setSeparate,
                    onEdit = { open = null; model.edit(it) }) { open = null }
            }
            state is DayState.Loaded -> Day(model, state.view, filter, body, { filter = it }) { open = it }
            state is DayState.Failed -> Column(body.padding(16.dp), verticalArrangement = gap) {
                Text("Veri alınamadı. Bu, kayıt olmadığı anlamına gelmez.")
                Text(state.message)
                OutlinedButton(onClick = model::retry) { Text("Yeniden dene") }
                OutlinedButton(onClick = { model.load("today") }) { Text("Bugüne dön") }
                if (model.personal) Disconnect(model)
                else OutlinedButton(onClick = model::openConnect) { Text("Kişisel günlüğe bağlan") }
            }
            else -> Text("Yükleniyor…", body.padding(16.dp))
        }
    }
}

@Composable
internal fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })

@Composable
internal fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Card(modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { content() } }

@Composable
private fun Day(
    model: DayViewModel, view: DayView, filter: Filter, modifier: Modifier,
    onFilter: (Filter) -> Unit, onOpen: (Item) -> Unit,
) {
    val isToday = view.day == view.today
    val readings = view.events.filter { it.isGlucose }
    val last = readings.lastOrNull()
    val summary = view.summary
    val lastBolus = view.events.firstOrNull { it.id == summary.lastBolusId }
    val rows = toItems(view.events, filter)

    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = gap) {
        item {
            Column(verticalArrangement = gap) {
                Heading("Bakım Günlüğü")
                Small(if (model.personal) "Kişisel günlük. Saat: ${formatDateTime(view.now)} (Türkiye). Tedavi önerisi vermez."
                    else "Sentetik örnek veri. Örnek saat: ${formatDateTime(view.now)} (Türkiye). Tedavi önerisi vermez. Gerçek sağlık verisi girmeyin.")
                if (model.personal) OutlinedButton(onClick = model::signOut) { Text("Çıkış yap") }
                else OutlinedButton(onClick = model::openConnect) { Text("Kişisel günlüğe bağlan") }
                model.noticeText?.let { Panel { Text(it) } }
                Text((if (isToday) "Bugün · " else "") + formatDay(view.day), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = gap) {
                    OutlinedButton(onClick = { model.load(addDays(view.day, -1)) }) { Text("‹ Önceki gün") }
                    OutlinedButton(enabled = !isToday, onClick = {
                        val next = addDays(view.day, 1)
                        model.load(if (next == view.today) "today" else next)
                    }) { Text("Sonraki gün ›") }
                }
                Button(onClick = model::add) { Text("+ Kayıt ekle") }
                Panel {
                    Small(if (isToday) "Son glukoz" else "Günün son glukozu")
                    if (last == null) Text("Veri yok") else {
                        Text("${last.value} mg/dL", style = MaterialTheme.typography.headlineMedium)
                        Small("${if (last.type == "sensor") "Sensör" else "Parmak ucu"} · ${formatTime(last.effectiveAt)}")
                        val age = ageMinutes(last.effectiveAt, view.now)
                        Small(if (isToday) formatAge(age) + (if (age > 15) " · Güncel değil" else "") else "Geçmiş ölçüm")
                        Small(last.source.name)
                    }
                }
                Panel {
                    Small("Teyitli insülin")
                    Text(summary.total?.let { formatUnits(it) } ?: "Veri yok", style = MaterialTheme.typography.headlineMedium)
                    if (summary.total != null) {
                        val state = if (summary.gaps.isEmpty()) "Kaynaklarda bilinen eksik yok" else "Kısmi toplam"
                        Small(state + if (isToday) " · ${formatTime(view.now)} itibarıyla" else "")
                    }
                    if (summary.estimated == true) Small("Toplamın bir kısmı gece yarısını aşan bazaldan süreye göre tahmin edildi")
                    Small("Bolus: ${formatUnits(summary.bolus)}")
                    Small("Mikrobolus: ${summary.microbolus?.let { formatUnits(it) } ?: "kayıt yok"}")
                    Small("Bazal: ${formatUnits(summary.basal)}")
                    lastBolus?.let {
                        Small("Son teyitli bolus: ${formatTime(it.effectiveAt)}, ${formatUnits(it.countedUnits)}, ${it.source.name}")
                    }
                    summary.gaps.forEach { Text("Eksik: ${gapText(it)}", color = MaterialTheme.colorScheme.error) }
                }
                Panel { GlucoseChart(readings) }
                Heading("Zaman çizelgesi")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Filter.entries.forEach {
                        FilterChip(selected = filter == it, onClick = { onFilter(it) },
                            label = { Text((if (filter == it) "✓ " else "") + it.label) })
                    }
                }
                if (rows.isEmpty()) {
                    Small("Bu gün ve filtre için kayıt yok. Kayıt olmaması, insülin verilmediği veya öğün yenmediği anlamına gelmez.")
                }
            }
        }
        items(rows, key = { it.key }) { entry ->
            val row = entry.row
            Card(onClick = { onOpen(entry) }, modifier = Modifier.fillMaxWidth()) {
                // Ekran okuyucu satırı tek cümle olarak okur.
                Column(Modifier.padding(12.dp).clearAndSetSemantics { contentDescription = row.spoken }) {
                    Text("${row.time} · ${row.title}", style = MaterialTheme.typography.titleSmall)
                    Text(row.value)
                    row.status?.let { Small(it) }
                    Small("Kaynak: ${row.source}")
                }
            }
        }
    }
}

@Composable
private fun Details(
    item: Item, events: List<CareEvent>, modifier: Modifier,
    onSeparate: suspend (String, SeparateChoice) -> Boolean, onEdit: (CareEvent) -> Unit, onClose: () -> Unit,
) {
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = gap) {
        item {
            Column(verticalArrangement = gap) {
                FlowRow(horizontalArrangement = gap) {
                    OutlinedButton(onClick = onClose) { Text("Kapat") }
                    val event = item.events.first()
                    if (event.editable == true) OutlinedButton(onClick = { onEdit(event) }) { Text("Düzelt veya sil") }
                }
                Heading(item.row.title)
                item.events.forEach { event ->
                    separateChoice(event, events)?.let { choice ->
                        SeparatePanel(choice, { onSeparate(event.id, choice) }, onClose)
                    }
                }
            }
        }
        items(item.events, key = { it.id }) { event ->
            Panel {
                detailFields(event).forEach { (label, value) ->
                    Column(Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
                        Small(label)
                        Text(value)
                    }
                }
            }
        }
    }
}

/** Olası kopyayı ayrı doz olarak onaylama veya onayı geri alma. */
@Composable
private fun SeparatePanel(choice: SeparateChoice, send: suspend () -> Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Panel {
        Text(choice.text)
        OutlinedButton(enabled = !saving, onClick = {
            saving = true
            failed = false
            scope.launch {
                if (send()) onDone() else failed = true
                saving = false
            }
        }) { Text(choice.button) }
        if (failed) Text(
            "İşlem tamamlanamadı. Kapatıp günü yenileyin ve kaydın durumunu kontrol edin.",
            color = MaterialTheme.colorScheme.error,
        )
    }
}
