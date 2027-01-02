@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.CardDraft
import org.bakimgunlugu.core.CareAdvice
import org.bakimgunlugu.core.CareDraft
import org.bakimgunlugu.core.CareKind
import org.bakimgunlugu.core.CareRecord
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.CheckDraft
import org.bakimgunlugu.core.Contact
import org.bakimgunlugu.core.careItems
import org.bakimgunlugu.core.carePlaces
import org.bakimgunlugu.core.contactRoles
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.turkeyDay
import org.bakimgunlugu.core.careSites
import org.bakimgunlugu.core.careTests
import org.bakimgunlugu.core.checkupStatus
import org.bakimgunlugu.core.deviceStatus
import org.bakimgunlugu.core.Recipe
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatFieldDate
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.formatPercent
import org.bakimgunlugu.core.medicineNames
import org.bakimgunlugu.core.supplyStatus

/** Cihaz değişimi, malzeme, hastalık günü, egzersiz, kontroller ve acil durum kartı. */
@Composable
fun CareScreen(model: CareViewModel, tasks: TaskViewModel, health: HealthViewModel, news: NewsViewModel, appointments: AppointmentsViewModel, recipes: RecipeViewModel, onRecipe: (Recipe) -> Unit) {
    val signedOut = model.day.state is DayState.SignedOut
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Süreler zamanla değişir; ekran görünürken dakikada bir yenilenir. Oturum kapalıyken istek gönderilmez.
    val formOpen = model.formOpen || tasks.formOpen || health.formOpen || appointments.formOpen
    LaunchedEffect(lifecycle, model.address, signedOut, formOpen) {
        if (!signedOut && !formOpen) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.load()
                tasks.load()
                health.load()
                appointments.load()
                delay(60_000)
            }
        }
    }
    Scaffold { insets ->
        val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
        val view = model.view
        val draft = model.draft
        val card = model.card
        val check = model.check
        val move = model.move
        val offline = model.offline
        val context = LocalContext.current
        // Günlüğe ulaşılamazken kartın telefondaki kopyası sunulur.
        val unknown = model.day.me == null && !model.day.mayAny("care", "card")
        val hasCard = remember(signedOut, model.failure, view, unknown) { (signedOut || model.failure != null || unknown) && OfflineCards.load(context, model.clockNow()) != null }
        when {
            offline != null -> OfflineCardPage(offline, model.clockNow(), body, model::closeOffline)
            signedOut -> Column(body) {
                if (hasCard) Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) { MainButton(tr("Acil durum kartını aç")) { model.openOffline(context) } }
                DiarySignIn(model.day, Modifier.weight(1f))
            }
            // Süren görüşme, başka uygulamadan belge paylaşılınca kesilmez.
            appointments.formOpen -> AppointmentScreen(appointments, body)
            // Paylaşılan belge, görev ekranı açıkken de gelebilir.
            health.formOpen -> HealthPage(health, body)
            tasks.opened && model.day.may("tasks") -> TaskScreen(tasks, body)
            news.opened -> NewsScreen(news, body)
            recipes.opened -> RecipeScreen(recipes, body, recipes::leave, onRecipe.takeIf { model.day.canAddMeal })
            view != null && draft != null -> RecordForm(model, view, draft, body)
            card != null -> CardForm(model, card, body)
            check != null -> CheckForm(model, check, body)
            move != null -> MoveForm(model, move, body)
            else -> Column(body.verticalScroll(rememberScrollState())) {
                TopBar(tr("Bakım"))
                Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp), gap) {
                    if (hasCard) MainButton(tr("Acil durum kartını aç")) { model.openOffline(context) }
                    model.failure?.let {
                        Notice {
                            NoticeText(tr("Veri alınamadı.{0}", view?.let { v -> tr(" Aşağıdakiler {0} durumudur.", formatDateTime(v.now)) }.orEmpty()), strong = true)
                            NoticeText(it)
                        }
                        SecondButton(tr("Yeniden dene"), onClick = model::load)
                    }
                    (health.notice ?: model.notice)?.let { Notice { NoticeText(it) } }
                    if (model.day.may("tasks")) TasksCard(tasks)
                    if (!model.day.mayAny("care", "card")) {
                        Small(if (unknown) tr("İzinleriniz sunucuya ulaşılınca görünecek.") else tr("Bakım kayıtları sizinle paylaşılmıyor."), Modifier.padding(horizontal = 8.dp))
                        if (model.day.may("health")) HealthSections(health)
                    } else if (view != null) Sections(model, health, view) else if (model.failure == null) Text(tr("Yükleniyor…"), Modifier.padding(8.dp), color = Tint.muted)
                    AppointmentsCard(appointments)
                    RecipesCard(recipes)
                    NewsCard(news)
                }
            }
        }
    }
}

@Composable
internal fun Section(title: String, action: String?, onAction: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Panel {
    TitleRow {
        Text(title, style = Type.section)
        action?.let { TextButton(onAction) { Text(it, style = Type.label) } }
    }
    Column(verticalArrangement = gap, content = content)
}

internal class Line(val title: String, val about: String?, val value: String?, val status: String? = null, val urgent: Boolean = false, val onClick: (() -> Unit)? = null)

@Composable
internal fun Lines(lines: List<Line>) = Column {
    lines.forEachIndexed { index, line ->
        if (index > 0) HorizontalDivider(color = Tint.line)
        Row(
            Modifier.fillMaxWidth().then(line.onClick?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier).heightIn(min = 56.dp).padding(vertical = 8.dp),
            gap, Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1.2f)) {
                Text(line.title, style = Type.bodyStrong)
                line.about?.let { Small(it) }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                line.value?.let { Text(it, style = Type.bodyStrong, textAlign = TextAlign.End) }
                line.status?.let {
                    if (line.urgent) Text(it, Modifier.clip(IconShape).background(Tint.noticeBackground).padding(horizontal = 8.dp, vertical = 2.dp), Tint.noticeText, style = Type.label, textAlign = TextAlign.End)
                    else Small(it)
                }
            }
        }
    }
}

private fun day(date: String) = formatFieldDate(date)

@Composable
private fun Sections(model: CareViewModel, health: HealthViewModel, view: CareView) {
    val write = model.write
    if (!model.day.personal) Small(tr("Örnek veri. Gerçek sağlık verisi girmeyin."), Modifier.padding(horizontal = 8.dp))
    if ("care" in view.hidden) Small(tr("Bakım kayıtları sizinle paylaşılmıyor."), Modifier.padding(horizontal = 8.dp))
    if ("card" in view.hidden) Small(tr("Acil durum kartı sizinle paylaşılmıyor."), Modifier.padding(horizontal = 8.dp))
    if ("care" !in view.hidden) Records(model, view, write)
    if (model.day.may("health")) HealthSections(health)
    if ("card" !in view.hidden) EmergencyCard(model, view, write)
}

@Composable
private fun Records(model: CareViewModel, view: CareView, write: Boolean) {
    Panel {
        Text(tr("Yapılacaklar"), style = Type.section)
        Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
            if (view.todos.isEmpty()) Small(tr("Kayıtlarınıza göre bekleyen iş yok."))
            view.todos.forEach {
                Text(it.text, Modifier.fillMaxWidth().clip(ControlShape).background(Tint.noticeBackground).padding(14.dp), Tint.noticeText,
                    style = if (it.level == "caution") Type.label.copy(fontWeight = null) else Type.label)
            }
        }
    }

    RemindersCard(model.address, view, model.day.person)

    Section(tr("Sensör ve pompa"), tr("Değişim kaydet").takeIf { write }, { model.add(CareKind.CHANGE) }) {
        Lines(view.devices.map { d ->
            Line(careItems.getValue(d.item), d.changedAt?.let { tr("{0} takıldı{1}", formatDateTime(it), d.site?.let { s -> ", ${careSites[s]}" }.orEmpty()) } ?: tr("Değişimi kaydedince süresi izlenir"),
                d.dueAt?.let(::formatDateTime), deviceStatus[d.status], d.status == "due" || d.status == "soon", if (write) ({ model.edit(d.recordId) { model.add(CareKind.CHANGE, d.item) } }) else null)
        })
        Text(tr("Vücut bölgeleri"), style = Type.bodyStrong)
        Small(view.nextSite?.let { tr("En uzun süredir dinlenen: {0}", careSites[it]) } ?: tr("Takılan yeri yazınca en uzun süredir dinlenen bölge burada görünür."))
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = 2) {
            view.sites.forEach {
                val next = it.site == view.nextSite
                Column(Modifier.weight(1f).clip(ControlShape).border(if (next) 2.dp else 1.dp, if (next) Tint.accent else Tint.line, ControlShape).padding(12.dp)) {
                    Text(careSites.getValue(it.site), style = Type.bodyStrong)
                    Small(it.lastUsedAt?.let { at -> day(at.take(10)) } ?: tr("Kullanılmadı"))
                }
            }
        }
    }

    Section(tr("Malzeme"), tr("Malzeme ekle").takeIf { write }, { model.add(CareKind.SUPPLY) }) {
        if (view.supplies.isEmpty()) Small(tr("Sensör, set, glukagon ve diğer malzemeleri ekleyin; azalınca burada uyarı çıkar."))
        Lines(view.supplies.map { s ->
            val record = view.records.firstOrNull { write && it.id == s.recordId && it.editable == true }
            Line(s.name, listOfNotNull(carePlaces[s.place ?: "home"], s.daysLeft?.let { tr("Yaklaşık {0} gün yeter", it) }, s.expires?.let { tr("Son kullanma {0}", day(it)) }).joinToString("\n").ifEmpty { null },
                tr("{0} adet", s.remaining), supplyStatus[s.status], true, record?.let { { model.edit(it) } })
        })
        if (view.stocks.isNotEmpty()) Text(tr("Hepsi ne zaman biter?"), style = Type.bodyStrong)
        Lines(view.stocks.map { s ->
            val until = s.finishTo
            Line(s.name, s.finishFrom?.let { from -> until?.let { tr("Son 90 gündeki değişimlerinize göre {0} – {1} arası", day(from), day(it)) } } ?: s.note, tr("Toplam {0}", s.remaining))
        })
    }

    Section(tr("Hastalık ve keton"), tr("Keton ekle").takeIf { write }, { model.add(CareKind.KETONE) }) {
        val ketone = view.ketone
        if (ketone == null) Small(tr("Son 24 saatte ölçüm yok. Hastalıkta, kusmada veya şeker iki ölçümde 250 mg/dL'nin üstündeyse keton ölçün."))
        else {
            Text("${formatNumber(ketone.ketoneMmolL)} mmol/L", style = Type.section)
            Small(formatDateTime(ketone.at) + if (ketone.remeasureDue) tr(". Yeniden ölçme zamanı geldi") else "")
            AdviceBox(ketone.advice)
            view.records.firstOrNull { write && it.id == ketone.recordId && it.editable == true }?.let { SecondButton(tr("Ölçümü düzelt veya sil")) { model.edit(it) } }
        }
    }

    Section(tr("Egzersiz"), tr("Egzersiz kaydet").takeIf { write }, { model.add(CareKind.EXERCISE) }) {
        MainButton(tr("Başlamadan önce kontrol et"), onClick = model::openCheck)
        view.lowWatchUntil?.let { Notice { NoticeText(tr("Şeker {0} saatine kadar geç düşebilir. Yatmadan önce ve gece kontrol edin.", formatDateTime(it))) } }
        Lines(view.records.filter { it.kind == "exercise" }.take(3).map { r ->
            Line(r.name.orEmpty(), formatDateTime(r.at), tr("{0} dakika", r.minutes), onClick = if (write && r.editable == true) ({ model.edit(r) }) else null)
        })
    }

    fun edit(record: CareRecord) = if (write && record.editable == true) ({ model.edit(record) }) else null
    Section(tr("Düşük şeker belirtileri"), tr("Belirti ekle").takeIf { write }, { model.add(CareKind.HYPO) }) {
        val hypos = view.records.filter { it.kind == "hypo" }.take(3)
        if (hypos.isEmpty()) Small(tr("Titreme, terleme gibi belirtileri ve yapılanları kaydedin. Ağır olanlar randevu özetinde ayrıca sayılır."))
        Lines(hypos.map { Line(it.text ?: tr("Belirti yazılmadı"), formatDateTime(it.at), null, tr("Ağır").takeIf { _ -> it.severe == true }, true, edit(it)) })
    }

    Section(tr("İlaçlar"), tr("İlaç kaydet").takeIf { write }, { model.add(CareKind.MEDICINE) }) {
        val medicines = view.records.filter { it.kind == "medicine" }.take(5)
        if (medicines.isEmpty()) Small(tr("Verilen ilaç ve vitaminleri saatiyle kaydedin. İnsülin günlüğe yazılır."))
        Lines(medicines.map { Line(it.name.orEmpty(), listOfNotNull(formatDateTime(it.at), it.text).joinToString(" · "), null, onClick = edit(it)) })
    }

    Section(tr("Düzenli kontroller"), tr("Kontrol kaydet").takeIf { write }, { model.add(CareKind.CHECKUP) }) {
        val results = view.records.filter { it.valuePercent != null }.take(4).reversed()
        if (results.isNotEmpty()) Small("HbA1c: " + results.joinToString { "${formatPercent(it.valuePercent!!)} (${day(it.at.take(10))})" })
        Lines(view.checkups.map { c ->
            Line(careTests.getValue(c.test), c.last?.let { tr("Son: {0}", day(it)) } ?: tr("Genelde {0} ayda bir", c.everyMonths), c.next?.let(::day), checkupStatus[c.status],
                c.status == "due" || c.status == "soon", if (write) ({ model.edit(c.recordId) { model.add(CareKind.CHECKUP, test = c.test) } }) else null)
        })
        Small(tr("Böbrek, göz, sinir ve kan yağı kontrollerinin ne zaman başlayacağı yaşa ve tanı süresine göre değişir. Aralığı kayıtta değiştirebilirsiniz."))
    }
    if (model.day.owner) {
        TripsSection(model, view)
        NotesSection(model, view)
        SleepSection(model, view)
    }
}

@Composable
private fun EmergencyCard(model: CareViewModel, view: CareView, write: Boolean) = Section(tr("Acil durum kartı"), tr("Düzenle").takeIf { write }, model::editCard) {
    CardContent(view.card, view.card.status)
    val address = model.address
    if (address == null) {
        Small(tr("Örnek kart telefonda saklanmaz. Kişisel günlükte kartı internetsiz de açabilirsiniz."))
        return@Section
    }
    val context = LocalContext.current
    var kept by remember { mutableStateOf(OfflineCards.isOnFor(context, address)) }
    if (kept) {
        Small(tr("Bu telefonda internetsiz de açılır.{0}", view.card.offlineUntil?.let { tr(" Yenilenmezse kopya {0} saatinde silinir.", formatDateTime(it)) }.orEmpty()))
        SecondButton(tr("İnternetsiz kopyayı sil")) { OfflineCards.turnOff(context); kept = false }
    } else {
        if (model.day.person != null) Small(tr("Bu telefonda tek günlüğün kartı saklanır; açarsanız öncekinin yerine geçer."))
        Small(tr("Kartı internet olmadan ve giriş yapmadan açabilmek için telefonda şifreli bir kopya saklayabilirsiniz. Kilidi açık telefonu eline alan herkes kartı görebilir. Belge ve notlar kopyaya girmez."))
        SecondButton(tr("İnternetsiz de açılsın")) { OfflineCards.turnOn(context, address, view, model.day.person); kept = OfflineCards.isOn(context) }
    }
}

/** Numarayı telefonun arama ekranında açar; kendiliğinden aramaz. */
@Composable
internal fun Call(name: String, phone: String) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clip(ControlShape).clickable(role = Role.Button) {
            runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone.filter { it.isDigit() || it == '+' }, null))) }
        }.heightIn(min = 48.dp),
        gap, Alignment.CenterVertically,
    ) {
        Icon(Icons.phone, null, Modifier.size(20.dp), Tint.accent)
        Text("$name: $phone", color = Tint.accent, style = Type.bodyStrong)
    }
}

@Composable
private fun AdviceBox(advice: CareAdvice) = Column(
    Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.clip(ControlShape)
        .background(if (advice.level == "ok") Tint.accentSoft else Tint.noticeBackground).padding(14.dp),
    Arrangement.spacedBy(8.dp),
) {
    val color = if (advice.level == "ok") Tint.text else Tint.noticeText
    Text(advice.title, color = color, style = if (advice.level == "emergency") Type.section else Type.bodyStrong)
    advice.steps.forEach { Text("• $it", color = color) }
}

@Composable
private fun RecordForm(model: CareViewModel, view: CareView, draft: CareDraft, modifier: Modifier) {
    var asking by remember { mutableStateOf(false) }
    val enabled = !model.busy
    val context = LocalContext.current
    fun set(next: CareDraft) = model.change(next)
    BackHandler(onBack = model::close)
    FormPage(modifier, if (draft.editing) tr("Kaydı düzelt") else draft.kind.title, enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else tr("Kaydet"), enabled, model::save)
    }) {
        if (!model.day.personal) Small(tr("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin."))
        when (draft.kind) {
            CareKind.CHANGE -> {
                Text(tr("Değişen parça"), style = Type.label)
                Choice(careItems.keys.toList(), draft.item, { careItems.getValue(it!!) }, track = false, enabled = enabled, perRow = 2) { set(draft.withItem(it, view)) }
                if (draft.onBody) {
                    Text(tr("Takıldığı yer"), style = Type.label)
                    view.nextSite?.let { Small(tr("En uzun süredir dinlenen: {0}", careSites[it])) }
                    Choice(careSites.keys.toList(), draft.site, { careSites.getValue(it!!) }, track = false, enabled = enabled, perRow = 2) {
                        set(draft.copy(site = it.takeIf { site -> site != draft.site }))
                    }
                }
                Field(tr("Kaç gün kullanılacak?"), draft.days, enabled, KeyboardType.Number) { set(draft.copy(days = it)) }
                Small(tr("Cihazın kılavuzundaki süreyi yazın; model değişirse süre de değişir."))
                if (view.supplies.any { it.item == draft.item }) {
                    Text(tr("Parça nereden alındı?"), style = Type.label)
                    Choice(carePlaces.keys.toList(), draft.place, { carePlaces.getValue(it!!) }, track = false, enabled = enabled, perRow = 2) { set(draft.copy(place = it.takeIf { place -> place != draft.place })) }
                    Small(tr("Seçmezseniz önce evdekinden düşer."))
                }
            }
            CareKind.KETONE -> {
                Field(tr("Kandaki keton (mmol/L)"), draft.ketone, enabled, KeyboardType.Decimal) { set(draft.copy(ketone = it)) }
                Tick(tr("Kusma var"), draft.vomiting, enabled) { set(draft.copy(vomiting = it)) }
            }
            CareKind.EXERCISE -> {
                Field(tr("Ne yapıldı?"), draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(name = it.take(100))) }
                Field(tr("Süre (dakika)"), draft.minutes, enabled, KeyboardType.Number) { set(draft.copy(minutes = it)) }
            }
            CareKind.CHECKUP -> {
                Text(tr("Kontrol"), style = Type.label)
                Choice(careTests.keys.toList(), draft.test, { careTests.getValue(it) }, track = false, enabled = enabled, perRow = 2) { set(draft.withTest(it, view)) }
                if (draft.test == "hba1c") Field(tr("Sonuç (%)"), draft.value, enabled, KeyboardType.Decimal) { set(draft.copy(value = it)) }
                Field(tr("Kaç ayda bir?"), draft.months, enabled, KeyboardType.Number) { set(draft.copy(months = it)) }
            }
            CareKind.SUPPLY -> {
                Field(tr("Malzemenin adı"), draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(name = it.take(100))) }
                Text(tr("Hangi parçanın stoğu?"), style = Type.label)
                Choice(careItems.keys.toList() + null, draft.item, { careItems[it] ?: tr("Diğer") }, track = false, enabled = enabled, perRow = 2) { set(draft.withItem(it, view)) }
                Small(if (draft.item == null) tr("Diğer malzemeler elle sayılır.") else tr("Bundan sonra kaydettiğiniz her değişim tek bir kutudan bir adet düşer. Ev, okul ve çantadakini ayrı ayrı ekleyin; aynı kutuyu iki yere yazmayın."))
                Text(tr("Nerede duruyor?"), style = Type.label)
                Choice(carePlaces.keys.toList(), draft.place, { carePlaces.getValue(it!!) }, track = false, enabled = enabled, perRow = 2) { set(draft.copy(place = it)) }
                Field(tr("Şu an kaç adet var?"), draft.count, enabled, KeyboardType.Number) { set(draft.copy(count = it)) }
                PickField(tr("Son kullanma tarihi"), draft.expires?.let(::day) ?: tr("Yazılmadı"), enabled, Modifier.fillMaxWidth()) {
                    pickDate(context, draft.expires ?: draft.date) { set(draft.copy(expires = it)) }
                }
                if (draft.editing) SecondButton(tr("Başka yere taşı"), enabled, model::openMove)
            }
            CareKind.SLEEP -> PickField(tr("Uyanma saati"), draft.until ?: tr("Saat seçin"), enabled, Modifier.fillMaxWidth()) {
                pickTime(context, draft.until ?: "07:00") { set(draft.copy(until = it)) }
            }
            CareKind.NOTE, CareKind.QUESTION -> {
                val note = draft.kind == CareKind.NOTE
                NoteField(if (note) tr("Bugün beni zorlayan neydi?") else tr("Ne sormak istiyorsunuz?"), draft.text, enabled, 500) { set(draft.copy(text = it)) }
                Tick(tr("Randevu özetine ekle"), draft.share, enabled) { set(draft.copy(share = it)) }
                Small(tr("{0} Uygulama hiçbir yere göndermez.", (if (note) tr("Seçmezseniz not özete girmez.") else tr("Özete en çok 3 soru girer."))))
            }
            CareKind.MEDICINE -> {
                Field(tr("İlacın adı"), draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(name = it.take(100))) }
                if (view.medicineNames.isNotEmpty()) Chips(view.medicineNames, { it == draft.name }, { it }, enabled) { set(draft.copy(name = it)) }
                NoteField(tr("Not (isteğe bağlı)"), draft.text, enabled, 500) { set(draft.copy(text = it)) }
                Small(tr("İnsülini buraya değil İnsülin kaydına yazın; buradaki kayıt doz hesabına katılmaz."))
            }
            CareKind.HYPO -> {
                Notice { NoticeText(tr("Şeker şu an düşükse kaydı sonraya bırakın, önce düşüğü düzeltin.")) }
                Tick(tr("Bilinç kaybı veya nöbet oldu ya da başkasının yardımı gerekti"), draft.severe, enabled) { set(draft.copy(severe = it)) }
                NoteField(tr("Belirtiler ve yapılanlar (isteğe bağlı)"), draft.text, enabled, 500) { set(draft.copy(text = it)) }
                Small(tr("Ölçtüğünüz değeri ayrıca Şeker kaydı olarak ekleyin."))
            }
            CareKind.TRIP -> {
                Field(tr("Seyahatin adı"), draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(name = it.take(100))) }
                PickField(tr("Gidiş"), draft.startsOn?.let(::day) ?: tr("Gün seçin"), enabled, Modifier.fillMaxWidth()) { pickDate(context, draft.startsOn ?: draft.date) { set(draft.copy(startsOn = it)) } }
                PickField(tr("Dönüş"), draft.endsOn?.let(::day) ?: tr("Gün seçin"), enabled, Modifier.fillMaxWidth()) { pickDate(context, draft.endsOn ?: draft.startsOn ?: draft.date) { set(draft.copy(endsOn = it)) } }
                TripPlanFields(model, draft, enabled, ::set)
            }
        }
        if (draft.kind == CareKind.SLEEP) Small(tr("Aşağıya uyuduğunuz günü ve saati yazın."))
        if (draft.kind != CareKind.SUPPLY && draft.kind != CareKind.TRIP) WhenFields(draft.date, draft.time, enabled, { set(draft.copy(date = it)) }, model.formNow, { date, time -> set(draft.copy(date = date, time = time)) }) { set(draft.copy(time = it)) }
        if (draft.editing) SecondButton(tr("Kaydı sil"), enabled) { asking = true }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Kayıt silinsin mi?")) },
        text = { Text(tr("Bu kayıt kalıcı olarak silinir ve geri alınamaz.")) },
        confirmButton = { TextButton(onClick = { asking = false; model.delete() }) { Text(tr("Evet, sil")) } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(tr("Hayır, kalsın")) } },
    )
}

@Composable
private fun CardForm(model: CareViewModel, card: CardDraft, modifier: Modifier) {
    val enabled = !model.busy
    @Composable
    fun text(label: String, value: String, onChange: (String) -> Unit) = NoteField(label, value, enabled, 500, onChange)
    BackHandler(onBack = model::close)
    FormPage(modifier, tr("Acil durum kartı"), enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else tr("Kaydet"), enabled, model::save)
    }) {
        if (!model.day.personal) Small(tr("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin."))
        text(tr("Çocuğun adı"), card.name) { model.change(card.copy(name = it.take(100))) }
        Field(tr("Kilo (kg)"), card.weight, enabled, KeyboardType.Decimal) { model.change(card.copy(weight = it)) }
        Small(tr("Düşük şekerde verilecek şeker miktarı buna göre yazılır. Kilo değişince güncelleyin."))
        text(tr("Üzerindeki cihazlar"), card.devices) { model.change(card.copy(devices = it)) }
        text(tr("Glukagon nerede, ne kadar?"), card.glucagon) { model.change(card.copy(glucagon = it)) }
        text(tr("Malzeme nerede?"), card.supplies) { model.change(card.copy(supplies = it)) }
        card.contacts.forEachIndexed { index, contact ->
            fun put(next: Contact) = model.change(card.copy(contacts = card.contacts.toMutableList().also { it[index] = next }))
            text(tr("{0}. aranacak kişi", index + 1), contact.name) { put(contact.copy(name = it.take(100))) }
            Field(tr("{0}. kişinin telefonu", index + 1), contact.phone, enabled, KeyboardType.Phone) { put(contact.copy(phone = it.take(25))) }
            if (contact.name.isNotBlank()) Choice(contactRoles.keys.toList(), contact.role, { contactRoles.getValue(it!!) }, track = false, enabled = enabled) { put(contact.copy(role = it.takeIf { role -> role != contact.role })) }
        }
        text(tr("Not"), card.notes) { model.change(card.copy(notes = it)) }
        Small(tr("Kartı okul da görür. Engellilik raporu, sigorta ve aile notları karta kendiliğinden eklenmez; buraya da yazmayın."))
        text(tr("Klinik planını kim onayladı?"), card.approvedBy) { model.change(card.copy(approvedBy = it.take(100))) }
        val context = LocalContext.current
        val today = turkeyDay(model.clockNow())
        PickField(tr("Planın onay tarihi"), card.approvedOn?.let(::day) ?: tr("Yazılmadı"), enabled, Modifier.fillMaxWidth()) { pickDate(context, card.approvedOn ?: today) { model.change(card.copy(approvedOn = it)) } }
        PickField(tr("Planın geçerlilik sonu"), card.validUntil?.let(::day) ?: tr("Yazılmadı"), enabled, Modifier.fillMaxWidth()) { pickDate(context, card.validUntil ?: today) { model.change(card.copy(validUntil = it)) } }
    }
}

@Composable
private fun CheckForm(model: CareViewModel, check: CheckDraft, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::close)
    FormPage(modifier, tr("Egzersiz öncesi kontrol"), enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Kontrol ediliyor…") else tr("Kontrol et"), enabled, model::save)
    }) {
        // Yanıt en üstte durur ki klavye ve form onu gizlemesin.
        model.advice?.let { AdviceBox(it) }
        Field(tr("Şu anki şeker (mg/dL)"), check.glucose, enabled, KeyboardType.Number) { model.change(check.copy(glucose = it)) }
        Field(tr("Keton (mmol/L), ölçüldüyse"), check.ketone, enabled, KeyboardType.Decimal) { model.change(check.copy(ketone = it)) }
        Column {
            Tick(tr("Şeker düşüyor (ok aşağı)"), check.falling, enabled) { model.change(check.copy(falling = it)) }
            Tick(tr("Pompa otomatik modda"), check.loop, enabled) { model.change(check.copy(loop = it)) }
            Tick(tr("Son 24 saatte ağır düşük şeker oldu"), check.severeLow, enabled) { model.change(check.copy(severeLow = it)) }
        }
    }
}
