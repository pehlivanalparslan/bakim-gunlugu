@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.CareTask
import org.bakimgunlugu.core.Outcome
import org.bakimgunlugu.core.ReportDraft
import org.bakimgunlugu.core.TaskAction
import org.bakimgunlugu.core.TaskDraft
import org.bakimgunlugu.core.TaskKind
import org.bakimgunlugu.core.TasksView
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.formatUnits
import org.bakimgunlugu.core.taskKind

/** Bakım sekmesindeki giriş kartı; açık görev sayısı sekmeye bakınca görülür. */
@Composable
internal fun TasksCard(model: TaskViewModel) {
    val open = model.view?.tasks?.count { !it.closed }
    LinkCard("Kim ilgileniyor?", when {
        model.failure != null -> "Görevler alınamadı"
        open == null -> "Bakım görevleri ve devri"
        open == 0 -> "Açık görev yok"
        else -> "$open açık görev"
    }, model::open)
}

/** Bakım devri: kim okudu, kim üstlendi, ne bildirildi ve cihaz neyi teyit etti. */
@Composable
internal fun TaskScreen(model: TaskViewModel, modifier: Modifier) {
    val view = model.view
    val draft = model.draft
    val report = model.report
    val cancel = model.cancel
    when {
        view != null && draft != null -> NewTask(model, view, draft, modifier)
        report != null -> ReportForm(model, report, modifier)
        cancel != null -> CancelForm(model, cancel, modifier)
        else -> {
            BackHandler(onBack = model::leave)
            Column(modifier.verticalScroll(rememberScrollState())) {
                TopBar("Kim ilgileniyor?", onClose = model::leave)
                Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp), gap) {
                    if (!model.day.personal) Small("Örnek kip. Gerçek sağlık verisi girmeyin.", Modifier.padding(horizontal = 8.dp))
                    model.failure?.let {
                        Notice {
                            NoticeText("Görevler alınamadı.${view?.let { v -> " Aşağıdakiler ${formatDateTime(v.now)} durumudur; başkası bu arada üstlenmiş olabilir." }.orEmpty()}", strong = true)
                            NoticeText(it)
                        }
                        SecondButton("Yeniden dene", onClick = model::load)
                    }
                    model.notice?.let { Notice { NoticeText(it) } }
                    if (view == null) {
                        if (model.failure == null) Text("Yükleniyor…", Modifier.padding(8.dp), color = Tint.muted)
                    } else List(model, view)
                }
            }
        }
    }
}

@Composable
private fun List(model: TaskViewModel, view: TasksView) {
    val (closed, open) = view.tasks.partition { it.closed }
    MainButton("Görev ekle", onClick = model::add)
    if (open.isEmpty()) Small("Açık görev yok.", Modifier.padding(horizontal = 8.dp))
    open.forEach { TaskCard(model, it) }
    if (closed.isNotEmpty()) {
        Heading("Son 7 günde kapananlar", Modifier.padding(start = 8.dp, top = 12.dp), Type.section)
        closed.forEach { TaskCard(model, it) }
    }
    Small("Bu ekran telefona bildirim göndermez; yeni görevi görmek için ekranı açmak gerekir. Acil durumda telefonla arayın.", Modifier.padding(horizontal = 8.dp))
}

@Composable
private fun TaskCard(model: TaskViewModel, task: CareTask) {
    val open = model.expanded == task.id
    Column(Modifier.fillMaxWidth().clip(CardShape).background(Tint.surface)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Kapat" else "Aç", role = Role.Button) { model.expand(task) }
                .semantics { stateDescription = if (open) "Ayrıntı açık" else "Ayrıntı kapalı" }
                .heightIn(min = 66.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            gap, Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(task.title, style = Type.bodyStrong)
                Small(listOfNotNull(taskKind(task.kind).title, task.dueAt?.let(::formatDateTime)).joinToString(" · "))
                Text(task.statusText)
            }
            if (task.late) Tag("Gecikti")
            Icon(Icons.forward, null, Modifier.size(18.dp).rotate(if (open) 90f else 0f), Tint.muted)
        }
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), gap) { Body(model, task) }
    }
}

@Composable
internal fun Tag(text: String) =
    Text(text, Modifier.clip(IconShape).background(Tint.noticeBackground).padding(horizontal = 8.dp, vertical = 2.dp), Tint.noticeText, style = Type.label)

/** Durum renkle birlikte işaretle gösterilir, ekran okuyucuya sözle söylenir. */
@Composable
internal fun Mark(state: String, title: String, text: String?) {
    val (sign, spoken) = when (state) {
        "done" -> "✓" to "Tamam"
        "review" -> "!" to "İnceleme gerekir"
        "off" -> "–" to "Yok"
        else -> "" to "Bekliyor"
    }
    val (back, front) = when (state) {
        "done" -> Tint.accent to Tint.onAccent
        "review" -> Tint.noticeBackground to Tint.noticeText
        else -> Tint.surface to Tint.muted
    }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = spoken }, Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(back).border(1.dp, if (state == "done") back else front, CircleShape).clearAndSetSemantics {}, Alignment.Center) {
            Text(sign, color = front, style = Type.label)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.bodyStrong)
            text?.let { Small(it) }
        }
    }
}

@Composable
private fun ColumnScope.Body(model: TaskViewModel, task: CareTask) {
    var history by remember { mutableStateOf(false) }
    val enabled = !model.busy
    fun act(action: String, eventId: String? = null, replace: Boolean? = null, separate: Boolean? = null) =
        model.act(task, TaskAction(action, task.version, eventId = eventId, replace = replace, separate = separate))

    task.plannedUnits?.let {
        Column {
            Text("Yazılan miktar: ${formatUnits(it)}", style = Type.bodyStrong)
            Small("${task.createdBy} yazdı, uygulama hesaplamadı")
        }
    }
    task.note?.let { Text(it) }
    task.stages.forEach { Mark(it.state, it.name, it.text) }
    if (task.candidates.isNotEmpty() && task.can("link")) Notice {
        NoticeText("Yakın saatte doz kaydı var. Bildirilen dozla aynı mı?", strong = true)
        task.candidates.forEach { c ->
            NoticeText("${formatDateTime(c.at)}, ${formatUnits(c.units)}, ${c.source}${if (c.device) "" else " (elle girilmiş)"}")
            SecondButton("Aynı doz, eşleştir", enabled) { act("link", eventId = c.eventId) }
        }
    }
    Problem(model.message)
    if (task.can("take")) MainButton(if (task.taken) "Görevi devral" else "Ben ilgileniyorum", enabled) { act("take", replace = true.takeIf { task.taken }) }
    if (task.can("report")) {
        val label = if (task.closed || task.status == "review") "Bildirimi düzelt" else "Sonucu bildir"
        if (task.can("take")) SecondButton(label, enabled) { model.report(task) } else MainButton(label, enabled) { model.report(task) }
    }
    if (task.can("record")) SecondButton(if (task.candidates.isEmpty()) "Dozu günlüğe ekle" else "Ayrı doz, günlüğe ekle", enabled) { act("record", separate = true.takeIf { task.candidates.isNotEmpty() }) }
    if (task.can("unlink")) SecondButton("Eşleştirmeyi kaldır", enabled) { act("unlink") }
    if (task.can("release")) SecondButton("Görevi bırak", enabled) { act("release") }
    if (task.can("cancel")) SecondButton("Görevi iptal et", enabled) { model.cancel(task) }
    Small("Görebilenler: ${task.audience.joinToString()}")
    SecondButton(if (history) "Geçmişi gizle" else "Geçmişi göster") { history = !history }
    if (history) task.history.forEach { Small("${formatDateTime(it.at)}: ${it.person} ${it.text}") }
}

@Composable
private fun NewTask(model: TaskViewModel, view: TasksView, draft: TaskDraft, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::close)
    FormPage(modifier, "Görev ekle", enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else "Kaydet", enabled, model::save)
    }) {
        if (!model.day.personal) Small("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.")
        Choice(TaskKind.main, if (draft.kind.isInsulin) TaskKind.INSULIN else draft.kind, { it.title }, enabled = enabled) { model.change(draft.copy(kind = it)) }
        if (draft.kind.isInsulin) InsulinChoice(draft.kind == TaskKind.LONG_INSULIN, enabled) { model.change(draft.copy(kind = if (it) TaskKind.LONG_INSULIN else TaskKind.INSULIN)) }
        Field("Ne yapılacak?", draft.title, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences, "Öğle dozu") { model.change(draft.copy(title = it.take(80))) }
        if (draft.kind.isInsulin) Column {
            Field("Miktar (ünite)", draft.units, enabled, KeyboardType.Decimal) { model.change(draft.copy(units = it)) }
            Small("Yazdığınız miktar aynen gösterilir; uygulama hesaplamaz. Bilmiyorsanız boş bırakın.")
        }
        WhenFields(draft.date, draft.time, enabled, { model.change(draft.copy(date = it)) }) { model.change(draft.copy(time = it)) }
        if (draft.time == null) Small("Saat isteğe bağlıdır.") else SecondButton("Saati kaldır", enabled) { model.change(draft.copy(time = null)) }
        Field("Not (isteğe bağlı)", draft.note, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { model.change(draft.copy(note = it.take(300))) }
        Column {
            Heading("Kim görecek?", style = Type.label)
            view.people.forEach { p ->
                // Günlük sahibi her görevi görür.
                val owner = p.id == "owner"
                Tick(p.name, owner || p.id in draft.audience, enabled && !owner) { on ->
                    model.change(draft.copy(audience = if (on) draft.audience + p.id else draft.audience - p.id))
                }
            }
        }
        Small("Görevi, notu ve yapılan işlemleri görecekler: ${view.people.filter { it.id == "owner" || it.id in draft.audience }.joinToString { it.name }}. Görevi siz de görürsünüz.")
    }
}

@Composable
private fun ReportForm(model: TaskViewModel, form: ReportDraft, modifier: Modifier) {
    val enabled = !model.busy
    val task = form.task
    val insulin = taskKind(task.kind).isInsulin
    BackHandler(onBack = model::close)
    FormPage(modifier, if (task.correcting) "Bildirimi düzelt" else "Sonucu bildir", enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else "Bildir", enabled, model::save)
    }) {
        Text(task.title + task.plannedUnits?.let { " · yazılan miktar ${formatNumber(it)} ünite" }.orEmpty(), style = Type.bodyStrong)
        Choice(Outcome.entries, form.outcome, { it!!.title }, enabled = enabled) { model.change(form.copy(outcome = it)) }
        if (form.outcome != null && form.outcome != Outcome.NOT_DONE) {
            if (insulin) Column {
                Field("Gerçekte verilen miktar (ünite)", form.units, enabled, KeyboardType.Decimal) { model.change(form.copy(units = it)) }
                Small("Bilmiyorsanız boş bırakın; sıfır değil “bilinmiyor” sayılır.")
            }
            WhenFields(form.date, form.time, enabled, { model.change(form.copy(date = it)) }) { model.change(form.copy(time = it)) }
        }
        if (task.correcting) Field("Neden düzeltiyorsunuz?", form.reason, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { model.change(form.copy(reason = it.take(300))) }
        Field("Not (isteğe bağlı)", form.note, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { model.change(form.copy(note = it.take(300))) }
        Small("Görecekler: ${task.audience.joinToString()}." +
            (if (insulin) " Bildirim insülin toplamını değiştirmez; toplama yalnız cihaz kaydı veya günlüğe eklenen doz girer." else "") +
            if (task.correcting) " İlk bildirim geçmişte kalır." else "")
    }
}

@Composable
private fun CancelForm(model: TaskViewModel, form: CancelDraft, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::close)
    FormPage(modifier, "Görevi iptal et", enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else "İptal et", enabled, model::save)
    }) {
        Text(form.task.title, style = Type.bodyStrong)
        if (form.task.taken) Text("${form.task.statusText}; iptal ettiğinizi ayrıca haber verin.")
        Text("Uygulanmış olabilirse sonucu yine de bildirilebilir.")
        Field("Neden (isteğe bağlı)", form.reason, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { model.change(form.copy(reason = it.take(300))) }
    }
}
