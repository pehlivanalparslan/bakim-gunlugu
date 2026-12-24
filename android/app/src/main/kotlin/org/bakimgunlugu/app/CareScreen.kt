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
import org.bakimgunlugu.core.turkeyDay
import org.bakimgunlugu.core.careSites
import org.bakimgunlugu.core.careTests
import org.bakimgunlugu.core.checkupStatus
import org.bakimgunlugu.core.deviceStatus
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatFieldDate
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.medicineNames
import org.bakimgunlugu.core.supplyStatus

/** Cihaz değişimi, malzeme, hastalık günü, egzersiz, kontroller ve acil durum kartı. */
@Composable
fun CareScreen(model: CareViewModel, tasks: TaskViewModel, health: HealthViewModel, news: NewsViewModel) {
    val signedOut = model.day.state is DayState.SignedOut
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Süreler zamanla değişir; ekran görünürken dakikada bir yenilenir. Oturum kapalıyken istek gönderilmez.
    val formOpen = model.formOpen || tasks.formOpen || health.formOpen
    LaunchedEffect(lifecycle, model.address, signedOut, formOpen) {
        if (!signedOut && !formOpen) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.load()
                tasks.load()
                health.load()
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
                if (hasCard) Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) { MainButton("Acil durum kartını aç") { model.openOffline(context) } }
                DiarySignIn(model.day, Modifier.weight(1f))
            }
            // Paylaşılan belge, görev ekranı açıkken de gelebilir.
            health.formOpen -> HealthPage(health, body)
            tasks.opened && model.day.may("tasks") -> TaskScreen(tasks, body)
            news.opened -> NewsScreen(news, body)
            view != null && draft != null -> RecordForm(model, view, draft, body)
            card != null -> CardForm(model, card, body)
            check != null -> CheckForm(model, check, body)
            move != null -> MoveForm(model, move, body)
            else -> Column(body.verticalScroll(rememberScrollState())) {
                TopBar("Bakım")
                Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp), gap) {
                    if (hasCard) MainButton("Acil durum kartını aç") { model.openOffline(context) }
                    model.failure?.let {
                        Notice {
                            NoticeText("Veri alınamadı.${view?.let { v -> " Aşağıdakiler ${formatDateTime(v.now)} durumudur." }.orEmpty()}", strong = true)
                            NoticeText(it)
                        }
                        SecondButton("Yeniden dene", onClick = model::load)
                    }
                    (health.notice ?: model.notice)?.let { Notice { NoticeText(it) } }
                    if (model.day.may("tasks")) TasksCard(tasks)
                    if (!model.day.mayAny("care", "card")) {
                        Small(if (unknown) "İzinleriniz sunucuya ulaşılınca görünecek." else "Bakım kayıtları sizinle paylaşılmıyor.", Modifier.padding(horizontal = 8.dp))
                        if (model.day.may("health")) HealthSections(health)
                    } else if (view != null) Sections(model, health, view) else if (model.failure == null) Text("Yükleniyor…", Modifier.padding(8.dp), color = Tint.muted)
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
    if (!model.day.personal) Small("Örnek veri. Gerçek sağlık verisi girmeyin.", Modifier.padding(horizontal = 8.dp))
    if ("care" in view.hidden) Small("Bakım kayıtları sizinle paylaşılmıyor.", Modifier.padding(horizontal = 8.dp))
    if ("card" in view.hidden) Small("Acil durum kartı sizinle paylaşılmıyor.", Modifier.padding(horizontal = 8.dp))
    if ("care" !in view.hidden) Records(model, view, write)
    if (model.day.may("health")) HealthSections(health)
    if ("card" !in view.hidden) EmergencyCard(model, view, write)
}

@Composable
private fun Records(model: CareViewModel, view: CareView, write: Boolean) {
    Panel {
        Text("Yapılacaklar", style = Type.section)
        Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
            if (view.todos.isEmpty()) Small("Kayıtlarınıza göre bekleyen iş yok.")
            view.todos.forEach {
                Text(it.text, Modifier.fillMaxWidth().clip(ControlShape).background(Tint.noticeBackground).padding(14.dp), Tint.noticeText,
                    style = if (it.level == "caution") Type.label.copy(fontWeight = null) else Type.label)
            }
        }
    }

    RemindersCard(model.address, view)

    Section("Sensör ve pompa", "Değişim kaydet".takeIf { write }, { model.add(CareKind.CHANGE) }) {
        Lines(view.devices.map { d ->
            Line(careItems.getValue(d.item), d.changedAt?.let { "${formatDateTime(it)} takıldı${d.site?.let { s -> ", ${careSites[s]}" }.orEmpty()}" } ?: "Değişimi kaydedince süresi izlenir",
                d.dueAt?.let(::formatDateTime), deviceStatus[d.status], d.status == "due" || d.status == "soon", if (write) ({ model.edit(d.recordId) { model.add(CareKind.CHANGE, d.item) } }) else null)
        })
        Text("Vücut bölgeleri", style = Type.bodyStrong)
        Small(view.nextSite?.let { "En uzun süredir dinlenen: ${careSites[it]}" } ?: "Takılan yeri yazınca en uzun süredir dinlenen bölge burada görünür.")
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = 2) {
            view.sites.forEach {
                val next = it.site == view.nextSite
                Column(Modifier.weight(1f).clip(ControlShape).border(if (next) 2.dp else 1.dp, if (next) Tint.accent else Tint.line, ControlShape).padding(12.dp)) {
                    Text(careSites.getValue(it.site), style = Type.bodyStrong)
                    Small(it.lastUsedAt?.let { at -> day(at.take(10)) } ?: "Kullanılmadı")
                }
            }
        }
    }

    Section("Malzeme", "Malzeme ekle".takeIf { write }, { model.add(CareKind.SUPPLY) }) {
        if (view.supplies.isEmpty()) Small("Sensör, set, glukagon ve diğer malzemeleri ekleyin; azalınca burada uyarı çıkar.")
        Lines(view.supplies.map { s ->
            val record = view.records.firstOrNull { write && it.id == s.recordId && it.editable == true }
            Line(s.name, listOfNotNull(carePlaces[s.place ?: "home"], s.daysLeft?.let { "Yaklaşık $it gün yeter" }, s.expires?.let { "Son kullanma ${day(it)}" }).joinToString("\n").ifEmpty { null },
                "${s.remaining} adet", supplyStatus[s.status], true, record?.let { { model.edit(it) } })
        })
        if (view.stocks.isNotEmpty()) Text("Hepsi ne zaman biter?", style = Type.bodyStrong)
        Lines(view.stocks.map { s ->
            val until = s.finishTo
            Line(s.name, s.finishFrom?.let { from -> until?.let { "Son 90 gündeki değişimlerinize göre ${day(from)} – ${day(it)} arası" } } ?: s.note, "Toplam ${s.remaining}")
        })
    }

    Section("Hastalık ve keton", "Keton ekle".takeIf { write }, { model.add(CareKind.KETONE) }) {
        val ketone = view.ketone
        if (ketone == null) Small("Son 24 saatte ölçüm yok. Hastalıkta, kusmada veya şeker iki ölçümde 250 mg/dL'nin üstündeyse keton ölçün.")
        else {
            Text("${formatNumber(ketone.ketoneMmolL)} mmol/L", style = Type.section)
            Small(formatDateTime(ketone.at) + if (ketone.remeasureDue) ". Yeniden ölçme zamanı geldi" else "")
            AdviceBox(ketone.advice)
            view.records.firstOrNull { write && it.id == ketone.recordId && it.editable == true }?.let { SecondButton("Ölçümü düzelt veya sil") { model.edit(it) } }
        }
    }

    Section("Egzersiz", "Egzersiz kaydet".takeIf { write }, { model.add(CareKind.EXERCISE) }) {
        MainButton("Başlamadan önce kontrol et", onClick = model::openCheck)
        view.lowWatchUntil?.let { Notice { NoticeText("Şeker ${formatDateTime(it)} saatine kadar geç düşebilir. Yatmadan önce ve gece kontrol edin.") } }
        Lines(view.records.filter { it.kind == "exercise" }.take(3).map { r ->
            Line(r.name.orEmpty(), formatDateTime(r.at), "${r.minutes} dakika", onClick = if (write && r.editable == true) ({ model.edit(r) }) else null)
        })
    }

    fun edit(record: CareRecord) = if (write && record.editable == true) ({ model.edit(record) }) else null
    Section("Düşük şeker belirtileri", "Belirti ekle".takeIf { write }, { model.add(CareKind.HYPO) }) {
        val hypos = view.records.filter { it.kind == "hypo" }.take(3)
        if (hypos.isEmpty()) Small("Titreme, terleme gibi belirtileri ve yapılanları kaydedin. Ağır olanlar randevu özetinde ayrıca sayılır.")
        Lines(hypos.map { Line(it.text ?: "Belirti yazılmadı", formatDateTime(it.at), null, "Ağır".takeIf { _ -> it.severe == true }, true, edit(it)) })
    }

    Section("İlaçlar", "İlaç kaydet".takeIf { write }, { model.add(CareKind.MEDICINE) }) {
        val medicines = view.records.filter { it.kind == "medicine" }.take(5)
        if (medicines.isEmpty()) Small("Verilen ilaç ve vitaminleri saatiyle kaydedin. İnsülin günlüğe yazılır.")
        Lines(medicines.map { Line(it.name.orEmpty(), listOfNotNull(formatDateTime(it.at), it.text).joinToString(" · "), null, onClick = edit(it)) })
    }

    Section("Düzenli kontroller", "Kontrol kaydet".takeIf { write }, { model.add(CareKind.CHECKUP) }) {
        val results = view.records.filter { it.valuePercent != null }.take(4).reversed()
        if (results.isNotEmpty()) Small("HbA1c: " + results.joinToString { "%${formatNumber(it.valuePercent!!)} (${day(it.at.take(10))})" })
        Lines(view.checkups.map { c ->
            Line(careTests.getValue(c.test), c.last?.let { "Son: ${day(it)}" } ?: "Genelde ${c.everyMonths} ayda bir", c.next?.let(::day), checkupStatus[c.status],
                c.status == "due" || c.status == "soon", if (write) ({ model.edit(c.recordId) { model.add(CareKind.CHECKUP, test = c.test) } }) else null)
        })
        Small("Böbrek, göz, sinir ve kan yağı kontrollerinin ne zaman başlayacağı yaşa ve tanı süresine göre değişir. Aralığı kayıtta değiştirebilirsiniz.")
    }
    if (model.day.owner) {
        TripsSection(model, view)
        NotesSection(model, view)
        SleepSection(model, view)
    }
}

@Composable
private fun EmergencyCard(model: CareViewModel, view: CareView, write: Boolean) = Section("Acil durum kartı", "Düzenle".takeIf { write }, model::editCard) {
    CardContent(view.card, view.card.status)
    val address = model.address
    if (address == null) {
        Small("Örnek kart telefonda saklanmaz. Kişisel günlükte kartı internetsiz de açabilirsiniz.")
        return@Section
    }
    val context = LocalContext.current
    var kept by remember { mutableStateOf(OfflineCards.isOn(context)) }
    if (kept) {
        Small("Bu telefonda internetsiz de açılır." + view.card.offlineUntil?.let { " Yenilenmezse kopya ${formatDateTime(it)} saatinde silinir." }.orEmpty())
        SecondButton("İnternetsiz kopyayı sil") { OfflineCards.turnOff(context); kept = false }
    } else {
        Small("Kartı internet olmadan ve giriş yapmadan açabilmek için telefonda şifreli bir kopya saklayabilirsiniz. Kilidi açık telefonu eline alan herkes kartı görebilir. Belge ve notlar kopyaya girmez.")
        SecondButton("İnternetsiz de açılsın") { OfflineCards.turnOn(context, address, view); kept = OfflineCards.isOn(context) }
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
    FormPage(modifier, if (draft.editing) "Kaydı düzelt" else draft.kind.title, enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else "Kaydet", enabled, model::save)
    }) {
        if (!model.day.personal) Small("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.")
        when (draft.kind) {
            CareKind.CHANGE -> {
                Text("Değişen parça", style = Type.label)
                Choice(careItems.keys.toList(), draft.item, { careItems.getValue(it!!) }, track = false, enabled = enabled, perRow = 2) { set(draft.withItem(it, view)) }
                if (draft.onBody) {
                    Text("Takıldığı yer", style = Type.label)
                    view.nextSite?.let { Small("En uzun süredir dinlenen: ${careSites[it]}") }
                    Choice(careSites.keys.toList(), draft.site, { careSites.getValue(it!!) }, track = false, enabled = enabled, perRow = 2) {
                        set(draft.copy(site = it.takeIf { site -> site != draft.site }))
                    }
                }
                Field("Kaç gün kullanılacak?", draft.days, enabled, KeyboardType.Number) { set(draft.copy(days = it)) }
                Small("Cihazın kılavuzundaki süreyi yazın; model değişirse süre de değişir.")
                if (view.supplies.any { it.item == draft.item }) {
                    Text("Parça nereden alındı?", style = Type.label)
                    Choice(carePlaces.keys.toList(), draft.place, { carePlaces.getValue(it!!) }, track = false, enabled = enabled, perRow = 2) { set(draft.copy(place = it.takeIf { place -> place != draft.place })) }
                    Small("Seçmezseniz önce evdekinden düşer.")
                }
            }
            CareKind.KETONE -> {
                Field("Kandaki keton (mmol/L)", draft.ketone, enabled, KeyboardType.Decimal) { set(draft.copy(ketone = it)) }
                Tick("Kusma var", draft.vomiting, enabled) { set(draft.copy(vomiting = it)) }
            }
            CareKind.EXERCISE -> {
                Field("Ne yapıldı?", draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(name = it.take(100))) }
                Field("Süre (dakika)", draft.minutes, enabled, KeyboardType.Number) { set(draft.copy(minutes = it)) }
            }
            CareKind.CHECKUP -> {
                Text("Kontrol", style = Type.label)
                Choice(careTests.keys.toList(), draft.test, { careTests.getValue(it) }, track = false, enabled = enabled, perRow = 2) { set(draft.withTest(it, view)) }
                if (draft.test == "hba1c") Field("Sonuç (%)", draft.value, enabled, KeyboardType.Decimal) { set(draft.copy(value = it)) }
                Field("Kaç ayda bir?", draft.months, enabled, KeyboardType.Number) { set(draft.copy(months = it)) }
            }
            CareKind.SUPPLY -> {
                Field("Malzemenin adı", draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(name = it.take(100))) }
                Text("Hangi parçanın stoğu?", style = Type.label)
                Choice(careItems.keys.toList() + null, draft.item, { careItems[it] ?: "Diğer" }, track = false, enabled = enabled, perRow = 2) { set(draft.withItem(it, view)) }
                Small(if (draft.item == null) "Diğer malzemeler elle sayılır." else "Bundan sonra kaydettiğiniz her değişim tek bir kutudan bir adet düşer. Ev, okul ve çantadakini ayrı ayrı ekleyin; aynı kutuyu iki yere yazmayın.")
                Text("Nerede duruyor?", style = Type.label)
                Choice(carePlaces.keys.toList(), draft.place, { carePlaces.getValue(it!!) }, track = false, enabled = enabled, perRow = 2) { set(draft.copy(place = it)) }
                Field("Şu an kaç adet var?", draft.count, enabled, KeyboardType.Number) { set(draft.copy(count = it)) }
                PickField("Son kullanma tarihi", draft.expires?.let(::day) ?: "Yazılmadı", enabled, Modifier.fillMaxWidth()) {
                    pickDate(context, draft.expires ?: draft.date) { set(draft.copy(expires = it)) }
                }
                if (draft.editing) SecondButton("Başka yere taşı", enabled, model::openMove)
            }
            CareKind.SLEEP -> PickField("Uyanma saati", draft.until ?: "Saat seçin", enabled, Modifier.fillMaxWidth()) {
                pickTime(context, draft.until ?: "07:00") { set(draft.copy(until = it)) }
            }
            CareKind.NOTE, CareKind.QUESTION -> {
                val note = draft.kind == CareKind.NOTE
                Field(if (note) "Bugün beni zorlayan neydi?" else "Ne sormak istiyorsunuz?", draft.text, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(text = it.take(500))) }
                Tick("Randevu özetine ekle", draft.share, enabled) { set(draft.copy(share = it)) }
                Small((if (note) "Seçmezseniz not özete girmez." else "Özete en çok 3 soru girer.") + " Uygulama hiçbir yere göndermez.")
            }
            CareKind.MEDICINE -> {
                Field("İlacın adı", draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(name = it.take(100))) }
                if (view.medicineNames.isNotEmpty()) Chips(view.medicineNames, { it == draft.name }, { it }, enabled) { set(draft.copy(name = it)) }
                Field("Not (isteğe bağlı)", draft.text, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(text = it.take(500))) }
                Small("İnsülini buraya değil İnsülin kaydına yazın; buradaki kayıt doz hesabına katılmaz.")
            }
            CareKind.HYPO -> {
                Notice { NoticeText("Şeker şu an düşükse kaydı sonraya bırakın, önce düşüğü düzeltin.") }
                Tick("Bilinç kaybı veya nöbet oldu ya da başkasının yardımı gerekti", draft.severe, enabled) { set(draft.copy(severe = it)) }
                Field("Belirtiler ve yapılanlar (isteğe bağlı)", draft.text, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(text = it.take(500))) }
                Small("Ölçtüğünüz değeri ayrıca Şeker kaydı olarak ekleyin.")
            }
            CareKind.TRIP -> {
                Field("Seyahatin adı", draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { set(draft.copy(name = it.take(100))) }
                PickField("Gidiş", draft.startsOn?.let(::day) ?: "Gün seçin", enabled, Modifier.fillMaxWidth()) { pickDate(context, draft.startsOn ?: draft.date) { set(draft.copy(startsOn = it)) } }
                PickField("Dönüş", draft.endsOn?.let(::day) ?: "Gün seçin", enabled, Modifier.fillMaxWidth()) { pickDate(context, draft.endsOn ?: draft.startsOn ?: draft.date) { set(draft.copy(endsOn = it)) } }
            }
        }
        if (draft.kind == CareKind.SLEEP) Small("Aşağıya uyuduğunuz günü ve saati yazın.")
        if (draft.kind != CareKind.SUPPLY && draft.kind != CareKind.TRIP) WhenFields(draft.date, draft.time, enabled, { set(draft.copy(date = it)) }, model.formNow, { date, time -> set(draft.copy(date = date, time = time)) }) { set(draft.copy(time = it)) }
        if (draft.editing) SecondButton("Kaydı sil", enabled) { asking = true }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Kayıt silinsin mi?") },
        text = { Text("Bu kayıt kalıcı olarak silinir ve geri alınamaz.") },
        confirmButton = { TextButton(onClick = { asking = false; model.delete() }) { Text("Evet, sil") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Hayır, kalsın") } },
    )
}

@Composable
private fun CardForm(model: CareViewModel, card: CardDraft, modifier: Modifier) {
    val enabled = !model.busy
    @Composable
    fun text(label: String, value: String, onChange: (String) -> Unit) = Field(label, value, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { onChange(it.take(500)) }
    BackHandler(onBack = model::close)
    FormPage(modifier, "Acil durum kartı", enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else "Kaydet", enabled, model::save)
    }) {
        if (!model.day.personal) Small("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.")
        text("Çocuğun adı", card.name) { model.change(card.copy(name = it.take(100))) }
        Field("Kilo (kg)", card.weight, enabled, KeyboardType.Decimal) { model.change(card.copy(weight = it)) }
        Small("Düşük şekerde verilecek şeker miktarı buna göre yazılır. Kilo değişince güncelleyin.")
        text("Üzerindeki cihazlar", card.devices) { model.change(card.copy(devices = it)) }
        text("Glukagon nerede, ne kadar?", card.glucagon) { model.change(card.copy(glucagon = it)) }
        text("Malzeme nerede?", card.supplies) { model.change(card.copy(supplies = it)) }
        card.contacts.forEachIndexed { index, contact ->
            fun put(next: Contact) = model.change(card.copy(contacts = card.contacts.toMutableList().also { it[index] = next }))
            text("${index + 1}. aranacak kişi", contact.name) { put(contact.copy(name = it.take(100))) }
            Field("${index + 1}. kişinin telefonu", contact.phone, enabled, KeyboardType.Phone) { put(contact.copy(phone = it.take(25))) }
            if (contact.name.isNotBlank()) Choice(contactRoles.keys.toList(), contact.role, { contactRoles.getValue(it!!) }, track = false, enabled = enabled) { put(contact.copy(role = it.takeIf { role -> role != contact.role })) }
        }
        text("Not", card.notes) { model.change(card.copy(notes = it)) }
        Small("Kartı okul da görür. Engellilik raporu, sigorta ve aile notları karta kendiliğinden eklenmez; buraya da yazmayın.")
        text("Klinik planını kim onayladı?", card.approvedBy) { model.change(card.copy(approvedBy = it.take(100))) }
        val context = LocalContext.current
        val today = turkeyDay(model.clockNow())
        PickField("Planın onay tarihi", card.approvedOn?.let(::day) ?: "Yazılmadı", enabled, Modifier.fillMaxWidth()) { pickDate(context, card.approvedOn ?: today) { model.change(card.copy(approvedOn = it)) } }
        PickField("Planın geçerlilik sonu", card.validUntil?.let(::day) ?: "Yazılmadı", enabled, Modifier.fillMaxWidth()) { pickDate(context, card.validUntil ?: today) { model.change(card.copy(validUntil = it)) } }
    }
}

@Composable
private fun CheckForm(model: CareViewModel, check: CheckDraft, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::close)
    FormPage(modifier, "Egzersiz öncesi kontrol", enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Kontrol ediliyor…" else "Kontrol et", enabled, model::save)
    }) {
        // Yanıt en üstte durur ki klavye ve form onu gizlemesin.
        model.advice?.let { AdviceBox(it) }
        Field("Şu anki şeker (mg/dL)", check.glucose, enabled, KeyboardType.Number) { model.change(check.copy(glucose = it)) }
        Field("Keton (mmol/L), ölçüldüyse", check.ketone, enabled, KeyboardType.Decimal) { model.change(check.copy(ketone = it)) }
        Column {
            Tick("Şeker düşüyor (ok aşağı)", check.falling, enabled) { model.change(check.copy(falling = it)) }
            Tick("Pompa otomatik modda", check.loop, enabled) { model.change(check.copy(loop = it)) }
            Tick("Son 24 saatte ağır düşük şeker oldu", check.severeLow, enabled) { model.change(check.copy(severeLow = it)) }
        }
    }
}
