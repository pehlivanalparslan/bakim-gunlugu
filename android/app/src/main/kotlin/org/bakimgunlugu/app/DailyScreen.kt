@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.max
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.CareEvent
import org.bakimgunlugu.core.DayOverview
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Filter
import org.bakimgunlugu.core.Fold
import org.bakimgunlugu.core.Item
import org.bakimgunlugu.core.SeparateChoice
import org.bakimgunlugu.core.addDays
import org.bakimgunlugu.core.ageMinutes
import org.bakimgunlugu.core.countedText
import org.bakimgunlugu.core.detailFields
import org.bakimgunlugu.core.duplicateText
import org.bakimgunlugu.core.folds
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.formatShortDay
import org.bakimgunlugu.core.formatTime
import org.bakimgunlugu.core.gapText
import org.bakimgunlugu.core.gapTitle
import org.bakimgunlugu.core.instantOf
import org.bakimgunlugu.core.separateChoice
import org.bakimgunlugu.core.toItems
import org.bakimgunlugu.core.tr

/** [automatic], bugünün altında kayıtların kendiliğinden nereden geldiğini gösterir. */
@Composable
fun DailyScreen(model: DayViewModel, sharing: SharingViewModel = viewModel(key = "sharing") { SharingViewModel(model) }, automatic: @Composable () -> Unit = {}) {
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var fold by remember { mutableStateOf<Boolean?>(null) }
    var open by remember { mutableStateOf<Item?>(null) }
    // Kayıt eklemek veya düzeltmek açık ayrıntıyı kapatır; kaydedince günün listesine dönülür.
    LaunchedEffect(model.draft?.id) {
        if (model.draft != null) {
            open = null
            fold = null
        }
    }

    Scaffold { insets ->
        val item = open
        val state = model.state
        val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
        if (model.personal && (state is DayState.Loaded || state is DayState.NotShared) && item == null && !model.formOpen) KeepFresh(model)
        when {
            model.connecting || state is DayState.SignedOut -> DiarySignIn(model, body)
            sharing.opened -> SharingScreen(sharing, body)
            model.advising -> NowScreen(model, body)
            model.draft != null -> EntryForm(model, model.draft!!, body)
            item != null -> {
                BackHandler { open = null }
                Details(item, (state as? DayState.Loaded)?.view, body, model.may("write"), model::setSeparate, model::edit) { open = null }
            }
            state is DayState.Loaded -> {
                val opened = folds(state.view, Filter.ALL).firstOrNull { it.sensor == fold }
                if (opened != null) {
                    BackHandler { fold = null }
                    FoldPage(opened, body, { open = it }) { fold = null }
                } else Day(model, sharing, state.view, filter, body, { filter = it }, { fold = it.sensor }, automatic) { open = it }
            }
            state is DayState.NotShared -> NotShared(model, sharing, body)
            state is DayState.Failed -> Failed(model, state.message, body)
            else -> Text(tr("Yükleniyor…"), body.padding(20.dp), color = Tint.muted)
        }
    }
}

@Composable
private fun Failed(model: DayViewModel, message: String, modifier: Modifier) = Column(modifier.verticalScroll(rememberScrollState())) {
    TopBar(tr("Günlük"))
    Column(Modifier.padding(20.dp), gap) {
        Notice {
            NoticeText(tr("Veri alınamadı. Bu, kayıt olmadığı anlamına gelmez."), strong = true)
            NoticeText(message)
        }
        MainButton(tr("Yeniden dene"), onClick = model::retry)
        SecondButton(tr("Bugüne dön")) { model.load("today") }
        if (model.personal) Disconnect(model) else SecondButton(tr("Kişisel günlüğe bağlan"), onClick = model::openConnect)
    }
}

@Composable
private fun NotShared(model: DayViewModel, sharing: SharingViewModel, modifier: Modifier) = Column(modifier.verticalScroll(rememberScrollState())) {
    TopBar(tr("Günlük"))
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), gap) {
        Text(tr("Şeker, insülin ve öğün kayıtları sizinle paylaşılmıyor."))
        if (model.seesCare) Small(tr("Size açılan bölümler Bakım sekmesindedir."))
        AccountSection(model, sharing)
        Disconnect(model)
    }
}

/** Kimin girdiği, erişiminin ne zaman biteceği ve paylaşım. */
@Composable
private fun AccountSection(model: DayViewModel, sharing: SharingViewModel) {
    val me = model.me
    Column(Modifier.padding(horizontal = 8.dp).semantics(mergeDescendants = true) {}) {
        Text(tr("Kişisel günlük"), style = Type.bodyStrong)
        if (me != null) Small(me.until?.let { tr("{0} olarak girdiniz. Erişiminiz {1} zamanına kadar.", me.name, formatDateTime(it)) } ?: tr("{0} (günlük sahibi) olarak girdiniz.", me.name))
        Small(tr("Sunucu: {0}", model.login?.address))
    }
    if (me != null && model.may("sharing")) LinkCard(tr("Paylaşım"), tr("Kişiler, izinler ve erişim geçmişi"), sharing::open)
    SecondButton(tr("Çıkış yap"), onClick = model::signOut)
}

@Composable
private fun DayHeader(model: DayViewModel, view: DayView) {
    val isToday = view.day == view.today
    Column(Modifier.padding(horizontal = 6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (model.may("history")) SquareButton(Icons.back, tr("Önceki gün")) { model.load(addDays(view.day, -1)) }
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                val year = view.day.take(4).takeIf { it != view.today.take(4) }
                val date = listOfNotNull(formatShortDay(view.day), year).joinToString(" ")
                val name = if (isToday) tr("Bugün") else if (view.day == addDays(view.today, -1)) tr("Dün") else null
                Heading(name ?: date)
                if (name != null) Small(date)
            }
            if (model.may("history")) SquareButton(Icons.forward, tr("Sonraki gün"), enabled = !isToday) {
                val next = addDays(view.day, 1)
                model.load(if (next == view.today) "today" else next)
            }
        }
        Text(
            if (model.personal) tr("Kişisel günlük, {0} itibarıyla.", formatDateTime(view.now))
            else tr("Örnek veri. Gerçek sağlık verisi girmeyin."),
            Modifier.fillMaxWidth().padding(top = 8.dp), color = Tint.muted, style = Type.secondary, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun InsulinCard(view: DayView, onDuplicate: (CareEvent) -> Unit) = Panel {
    val summary = view.summary
    Heading(tr("Teyitli insülin"), style = Type.section)
    val total = summary.total
    if (total == null) Text(tr("Veri yok"), Modifier.padding(vertical = 6.dp), color = Tint.muted, style = Type.question)
    else FlowRow(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
        Text(formatNumber(total), Modifier.alignByBaseline(), style = Type.total)
        Text(if (view.day == view.today) tr("ünite, {0} itibarıyla", formatTime(view.now)) else tr("ünite"), Modifier.alignByBaseline(), color = Tint.muted)
    }
    if (total != null) {
        val parts = listOfNotNull(
            Triple(tr("Bolus"), summary.bolus, Tint.insulin), Triple(tr("Mikrobolus"), summary.microbolus, Tint.text),
            // Bazalı kalemle alan kişide pompa bazalı "bilinmiyor" değildir, yoktur.
            Triple(tr("Bazal"), summary.basal, Tint.insulinBasal).takeIf { summary.basal != null || summary.longActing == null },
            summary.longActing?.let { Triple(tr("Uzun etkili"), it, Tint.insulinBasal) },
        )
        val filled = parts.filter { (it.second ?: 0.0) > 0 }
        if (filled.isNotEmpty()) Row(Modifier.padding(top = 12.dp).fillMaxWidth().height(14.dp).clip(RoundedCornerShape(5.dp)), Arrangement.spacedBy(2.dp)) {
            // Çok küçük pay da görünür kalır; gerçek miktar altında yazar.
            filled.forEach { (_, units, color) -> Box(Modifier.weight(max(units!!.toFloat(), total.toFloat() * 0.015f)).fillMaxHeight().background(color)) }
        }
        FlowRow(Modifier.padding(top = 14.dp).fillMaxWidth(), Arrangement.spacedBy(28.dp), Arrangement.spacedBy(8.dp)) {
            parts.forEach { (name, units, color) ->
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
                        Text(name, color = Tint.muted, style = Type.secondary, maxLines = 1)
                    }
                    Text(units?.let(::formatNumber) ?: if (name == tr("Mikrobolus")) tr("kayıt yok") else tr("bilinmiyor"), style = Type.section)
                }
            }
        }
    }
    if (summary.estimated == true) Small(tr("Toplamın bir kısmı gece yarısını aşan bazaldan süreye göre tahmin edildi."), Modifier.padding(top = 10.dp))

    val (duplicate, others) = summary.gaps.partition { it.code == "POSSIBLE_DUPLICATE" }
    val events = view.events.filter { it.possibleDuplicateOf != null }
    if (others.isNotEmpty()) Notice(Modifier.padding(top = 16.dp)) {
        NoticeText(gapTitle(others), strong = true)
        others.forEach { NoticeText("• ${gapText(it)}") }
    }
    duplicate.forEach { gap ->
        Notice(Modifier.padding(top = 16.dp), events.firstOrNull()?.let { { onDuplicate(it) } }) {
            NoticeText(gapText(gap), strong = true)
            NoticeText(duplicateText(events))
        }
    }
    if (total != null && summary.gaps.isEmpty()) Small(tr("Kaynaklarda bilinen eksik yok."), Modifier.padding(top = 10.dp))
}

/** Günün sensör ve öğün özeti. Sunucu hesaplar; burada yorum veya uyarı rengi yoktur. */
@Composable
private fun Overview(o: DayOverview) {
    if (o.readings == null && o.meals == null) return
    @Composable
    fun FlowRowScope.Tile(name: String, value: String?, unit: String, missing: String, about: String? = null) =
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Small(name)
            Text(buildAnnotatedString {
                if (value == null) append(missing) else {
                    append(value)
                    withStyle(SpanStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal)) { append(" $unit") }
                }
            }, style = if (value == null) Type.section else Type.question)
            about?.let { Small(it) }
        }
    Panel {
        Heading(tr("Günün özeti"), style = Type.section)
        FlowRow(Modifier.padding(top = 10.dp).fillMaxWidth(), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(14.dp), maxItemsInEachRow = if (largeText()) 1 else 2) {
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
}

private val hiddenNames get() = mapOf("glucose" to tr("şeker değerleri"), "insulin" to tr("insülin kayıtları"), "meals" to tr("öğünler"))

private fun Filter.shownIn(view: DayView) = when (this) {
    Filter.ALL -> true
    Filter.GLUCOSE -> "glucose" !in view.hidden
    Filter.MEAL -> "meals" !in view.hidden
    Filter.INSULIN -> "insulin" !in view.hidden
}

@Composable
private fun Day(
    model: DayViewModel, sharing: SharingViewModel, view: DayView, filter: Filter, modifier: Modifier,
    onFilter: (Filter) -> Unit, onFold: (Fold) -> Unit, automatic: @Composable () -> Unit, onOpen: (Item) -> Unit,
) {
    val rows = toItems(view.events, filter)
    val folds = folds(view, filter)
    val count = rows.size + folds.size
    LazyColumn(modifier, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 24.dp)) {
        item {
            Column(verticalArrangement = gap) {
                DayHeader(model, view)
                model.noticeText?.let {
                    Text(it, Modifier.fillMaxWidth().clip(ControlShape).background(Tint.accentSoft).padding(horizontal = 16.dp, vertical = 14.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, style = Type.label.copy(fontWeight = null))
                }
                if (view.hidden.isNotEmpty()) Small(tr("Sizinle paylaşılmayanlar: {0}.", view.hidden.joinToString { hiddenNames[it] ?: it }), Modifier.padding(horizontal = 8.dp))
                view.overview?.let { Overview(it) }
                if ("glucose" !in view.hidden) Panel(padding = PaddingValues(top = 16.dp, bottom = 16.dp)) { GlucoseChart(view) }
                if (view.day == view.today && model.may("dose")) SecondButton(tr("Şimdi ne yapmalı?"), onClick = model::advise)
                if ("insulin" !in view.hidden) InsulinCard(view) { onOpen(Item(it.id, listOf(it))) }
                if (view.day == view.today) automatic()
                Heading(tr("Kayıtlar"), Modifier.padding(start = 8.dp, top = 16.dp))
                Choice(Filter.entries.filter { it.shownIn(view) }, filter, { it.label }, track = false, onSelect = onFilter)
                if (count == 0) {
                    Small(tr("Bu gün ve süzgeç için kayıt yok. ") + if ("insulin" in view.hidden || "meals" in view.hidden) tr("Paylaşılmayan kayıtlar burada görünmez.")
                        else tr("Kayıt olmaması, insülin verilmediği veya öğün yenmediği anlamına gelmez."),
                        Modifier.padding(horizontal = 8.dp))
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
        itemsIndexed(rows, key = { _, it -> it.key }) { i, item -> EntryRow(item, i, count) { onOpen(item) } }
        itemsIndexed(folds, key = { _, it -> it.title }) { i, fold ->
            val (icon, color, ground) = if (fold.sensor) Triple(Icons.live, Tint.glucose, Tint.accentSoft) else Triple(Icons.drop, Tint.insulin, Tint.insulinSoft)
            ListRow(rows.size + i, count, "${fold.title}, ${fold.amount}, ${fold.note}", { onFold(fold) }, { IconBox(icon, color, ground) },
                fold.title, fold.note, null, fold.amount, Tint.text)
        }
        item {
            Column(Modifier.padding(top = 28.dp), gap) {
                if (model.personal) AccountSection(model, sharing) else LinkCard(tr("Kişisel günlüğe bağlan"), tr("Kendi bilgisayarınızda duran günlük"), model::openConnect)
            }
        }
    }
}

@Composable
private fun EntryRow(item: Item, index: Int, count: Int, onClick: () -> Unit) {
    val row = item.row
    val line = row.line
    ListRow(index, count, row.spoken, onClick, { EventIcon(item.events.first()) }, line.title, "${row.time} · ${line.note}", line.more, line.amount,
        if (line.counted) Tint.text else Tint.muted)
}

@Composable
private fun EventIcon(event: CareEvent) = when (event.type) {
    "meal" -> IconBox(Icons.meal, Tint.meal, Tint.mealSoft)
    "insulin" -> IconBox(Icons.drop, Tint.insulin, Tint.insulinSoft)
    "sensor" -> IconBox(Icons.live, Tint.glucose, Tint.accentSoft)
    else -> IconBox(Icons.diamond, Tint.glucose, Tint.accentSoft)
}

/** Ekran okuyucu satırı tek cümle ([spoken]) olarak okur. */
@Composable
private fun ListRow(
    index: Int, count: Int, spoken: String, onClick: () -> Unit, icon: @Composable () -> Unit,
    title: String, note: String, more: String?, amount: String, color: Color,
) = Column(Modifier.fillMaxWidth().clip(rowShape(index, count)).background(Tint.surface).outlined(rowShape(index, count)).clickable(role = Role.Button, onClick = onClick)) {
    if (index > 0) HorizontalDivider(color = Tint.line)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 66.dp).padding(horizontal = 16.dp, vertical = 10.dp).clearAndSetSemantics { contentDescription = spoken },
        gap, Alignment.CenterVertically,
    ) {
        icon()
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.bodyStrong)
            Small(note)
            more?.let { Small(it) }
        }
        Text(amount, color = color, style = Type.section, maxLines = 1)
    }
}

@Composable
private fun FoldPage(fold: Fold, modifier: Modifier, onOpen: (Item) -> Unit, onClose: () -> Unit) = Column(modifier) {
    TopBar(fold.title, onClose = onClose)
    LazyColumn(contentPadding = PaddingValues(12.dp)) {
        itemsIndexed(fold.items, key = { _, it -> it.key }) { i, item -> EntryRow(item, i, fold.items.size) { onOpen(item) } }
    }
}

@Composable
private fun Details(
    item: Item, view: DayView?, modifier: Modifier, write: Boolean,
    onSeparate: suspend (String, SeparateChoice) -> Boolean, onEdit: (CareEvent) -> Unit, onClose: () -> Unit,
) = Column(modifier) {
    val event = item.events.first()
    val choice = separateChoice(event, view?.events.orEmpty()).takeIf { write }
    TopBar(if (choice?.separate == true) tr("Olası kopya") else item.row.line.title, onClose = onClose)
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp), verticalArrangement = gap) {
        if (choice != null) item {
            Compare(event, choice, view?.summary?.total, { onSeparate(event.id, choice) }, onClose)
            Heading(tr("Kayıt bilgileri"), Modifier.padding(top = 32.dp), Type.section)
        }
        items(item.events, key = { it.id }) { shown ->
            Panel {
                detailFields(shown).forEach { (label, value) ->
                    Column(Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
                        Small(label)
                        Text(value)
                    }
                }
            }
        }
        if (event.editable == true && write) item { SecondButton(tr("Düzelt veya sil")) { onEdit(event) } }
    }
}

@Composable
private fun DoseCard(event: CareEvent) = Row(
    Modifier.fillMaxWidth().clip(ButtonShape).background(Tint.surface).outlined(ButtonShape).padding(16.dp).semantics(mergeDescendants = true) {},
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    EventIcon(event)
    Column(Modifier.weight(1f)) {
        Text("${formatTime(event.effectiveAt)} · ${Item(event.id, listOf(event)).row.line.title}", style = Type.bodyStrong)
        Small(event.source.name)
        Small(countedText(event))
    }
    Text(buildAnnotatedString {
        append(event.deliveredUnits?.let(::formatNumber) ?: "?")
        withStyle(SpanStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium)) { append(" " + tr("ünite")) }
    }, style = Type.dose, maxLines = 1)
}

/** Olası kopyayı ayrı doz olarak onaylama veya onayı geri alma. */
@Composable
private fun Compare(event: CareEvent, choice: SeparateChoice, total: Double?, send: suspend () -> Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Column {
        Heading(if (choice.separate) tr("Bu iki kayıt aynı doz mu, yoksa ikisi de verildi mi?") else tr("Bu iki kayıt ayrı doz olarak onaylandı."),
            Modifier.padding(bottom = 20.dp), Type.question)
        val other = choice.other
        val doses = listOfNotNull(event, other).sortedBy { instantOf(it.effectiveAt) }
        DoseCard(doses.first())
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Box(Modifier.width(36.dp), Alignment.Center) { Box(Modifier.size(2.dp, 22.dp).background(Tint.line)) }
            Small(if (other == null) tr("Diğer kayıt bu günün listesinde değil: {0}", choice.otherId)
                else tr("{0} dakika arayla, {1}", ageMinutes(doses[0].effectiveAt, doses[1].effectiveAt), formatDateTime(event.effectiveAt).substringBeforeLast(' ')))
        }
        if (other != null) DoseCard(doses.last())
        HorizontalDivider(Modifier.padding(vertical = 20.dp), color = Tint.line)
        if (total != null) FlowRow(Modifier.fillMaxWidth().padding(bottom = 24.dp), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(8.dp)) {
            @Composable
            fun Total(label: String, units: Double, color: Color) = Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Small(label)
                Text(formatNumber(units), color = color, style = Type.compare)
                Small(tr("ünite"))
            }
            Total(tr("Şu anki toplam"), total, Tint.text)
            if (choice.separate) event.deliveredUnits?.let { Total(tr("Onaylarsanız"), total + it, Tint.insulin) }
        }
        Text(choice.text, Modifier.padding(bottom = 12.dp), color = Tint.muted, style = Type.label.copy(fontWeight = null))
        Column(verticalArrangement = gap) {
            if (failed) Problem(tr("İşlem tamamlanamadı. Geri dönüp günü yenileyin ve kaydın durumunu kontrol edin."))
            MainButton(choice.button, enabled = !saving) {
                saving = true
                failed = false
                scope.launch {
                    if (send()) onDone() else failed = true
                    saving = false
                }
            }
            SecondButton(if (choice.separate) tr("Şimdilik böyle kalsın") else tr("Günlüğe dön"), enabled = !saving, onClick = onDone)
        }
    }
}
