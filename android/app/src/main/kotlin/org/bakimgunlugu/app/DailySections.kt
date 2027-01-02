package org.bakimgunlugu.app

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.CareDraft
import org.bakimgunlugu.core.CareKind
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.MoveDraft
import org.bakimgunlugu.core.SleepHours
import org.bakimgunlugu.core.SleepReport
import org.bakimgunlugu.core.TripGuide
import org.bakimgunlugu.core.VisitSummary
import org.bakimgunlugu.core.carePlaces
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatDayMonth
import org.bakimgunlugu.core.countryName
import org.bakimgunlugu.core.search
import org.bakimgunlugu.core.tr

@Composable
internal fun TripsSection(model: CareViewModel, view: CareView) = Section(tr("Seyahat hazırlığı"), tr("Seyahat ekle"), { model.add(CareKind.TRIP) }) {
    if (view.trips.isEmpty()) Small(tr("Nereye ve ne zaman gideceğinizi yazın; yapılacaklar günlere bölünür, gereken malzeme iki katıyla hesaplanır."))
    view.trips.forEach { trip ->
        val record = view.records.firstOrNull { it.id == trip.recordId && it.editable == true }
        val enabled = record != null && !model.busy
        val toggle = { code: String -> record?.let { model.toggle(it, code) } }
        Text(listOfNotNull(trip.name, trip.countryName).joinToString(", "), style = Type.bodyStrong)
        Small(tr("{0} – {1}, {2} gün. {3}/{4} hazır.", formatDayMonth(trip.startsOn), formatDayMonth(trip.endsOn), trip.days, trip.doneCount, trip.size))
        if (trip.steps.isNotEmpty()) {
            Text(tr("Yola çıkmadan ve yolda"), style = Type.label)
            Column {
                trip.steps.forEach { step ->
                    val day = if (step.due) tr("Günü geldi, {0}", formatDayMonth(step.on)) else formatDayMonth(step.on)
                    Tick("$day: ${step.text}", step.done, enabled) { toggle(step.code) }
                }
            }
        }
        Text(tr("Çanta"), style = Type.label)
        Column {
            trip.items.forEach { item ->
                val label = item.text + item.need?.let { ": " + tr("{0} adet", it) }.orEmpty() + item.inBag?.let { " " + tr("(çantada {0})", it) }.orEmpty()
                Tick(label, item.done, enabled) { toggle(item.code) }
            }
        }
        if (trip.guides.isNotEmpty()) {
            Text(tr("Bilmeniz gerekenler"), style = Type.label)
            Column { trip.guides.forEach { TripGuideRow(it) } }
        }
        // Ülke sorulmadan önce yazılmış seyahatte nereye gidildiği bilinmez; numara tahmin edilmez.
        val country = trip.country ?: "TR".takeIf { view.records.any { it.id == trip.recordId && it.plan != null } }
        var help by rememberSaveable(trip.recordId) { mutableStateOf(false) }
        SecondButton(country?.let { tr("Acil yardım: {0}", countryName(it)) } ?: tr("Acil yardım")) { help = true }
        if (help) HelpSheet(country, { kind, here -> model.day.request { it.places(kind, here) } }) { help = false }
        trip.note?.let { Small(it) }
        if (record == null) Small(tr("Örnek seyahat; işaretlenemez.")) else SecondButton(tr("Seyahati düzenle")) { model.edit(record) }
    }
}

/** Başlığa dokununca açılır; kuralların altında kaynakları vardır. */
@Composable
private fun TripGuideRow(guide: TripGuide) {
    var open by rememberSaveable(guide.title) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = tall(48)).semantics { stateDescription = if (open) tr("Açık") else tr("Kapalı") },
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Text(guide.title, Modifier.weight(1f), style = Type.bodyStrong)
        Icon(Icons.forward, null, Modifier.size(18.dp).rotate(if (open) 90f else 0f), Tint.muted)
    }
    if (open) Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
        guide.lines.forEach { Text("• $it") }
        Small(tr("Kaynaklar:"))
        guide.sources.forEach { Out(it.name, it.url) }
    }
}

@Composable
internal fun TripPlanFields(model: CareViewModel, draft: CareDraft, enabled: Boolean, set: (CareDraft) -> Unit) {
    LaunchedEffect(draft.id) { model.loadCountries() }
    val countries = model.countries
    Field(tr("Hangi ülkeye?"), draft.countryText, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { set(draft.withCountryText(it.take(60))) }
    val found = if (draft.country == null) countries.orEmpty().search(draft.countryText) else emptyList()
    if (found.isNotEmpty()) Chips(found, { false }, { it.name }, enabled) { set(draft.withCountry(it)) }
    Small(if (countries?.isEmpty() == true) tr("Ülke listesi alınamadı. Seyahati şimdi kaydedip ülkeyi sonra seçebilirsiniz.") else tr("Yazıp listeden seçin. Türkiye içindeyse boş bırakın."))
    val zones = countries?.firstOrNull { it.code == draft.country }?.zones.orEmpty()
    if (zones.size > 1) {
        Text(tr("Saati hangi yerle aynı?"), style = Type.label)
        Chips(zones, { it.id == draft.zone }, { it.name }, enabled) { set(draft.copy(zone = it.id.takeIf { id -> id != draft.zone })) }
    }
    Tick(tr("Uçakla gidiyoruz"), draft.flight, enabled) { set(draft.copy(flight = it)) }
    Field(tr("Günde toplam kaç ünite insülin? (isteğe bağlı)"), draft.insulin, enabled, KeyboardType.Number) { set(draft.copy(insulin = it.take(3))) }
    Small(tr("Yalnız yanınıza kaç kalem alacağınızı saymak içindir; doz önerisi değildir."))
}

/** Yük notu ve doktora sorular. Paylaşım kişinin seçimidir; puan veya yorum yoktur. */
@Composable
internal fun NotesSection(model: CareViewModel, view: CareView) = Section(tr("Notlar ve sorular"), tr("Soru ekle"), { model.add(CareKind.QUESTION) }) {
    fun lines(kind: String) = view.records.filter { it.kind == kind }.take(5).map { r ->
        Line(r.text.orEmpty(), formatDayMonth(r.at.take(10)), null, if (r.share == true) tr("Özete girecek") else tr("Yalnız burada"), onClick = if (r.editable == true) ({ model.edit(r) }) else null)
    }
    Text(tr("Doktora sorularım"), style = Type.bodyStrong)
    Lines(lines("question"))
    Text(tr("Bugün beni zorlayan neydi?"), style = Type.bodyStrong)
    Lines(lines("note"))
    SecondButton(tr("Not ekle")) { model.add(CareKind.NOTE) }
    Small(tr("İsteğe bağlıdır. Randevu özetine yalnız seçtikleriniz girer; özet Rapor sekmesindeki Randevu bölümündedir."))
}

@Composable
internal fun MoveForm(model: CareViewModel, move: MoveDraft, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::close)
    FormPage(modifier, tr("Başka yere taşı"), enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else tr("Taşı"), enabled, model::save)
    }) {
        Text(carePlaces[move.place] + ": " + tr("{0} adet", move.left))
        Field(tr("Kaç adet?"), move.count, enabled, KeyboardType.Number) { model.change(move.copy(count = it)) }
        Text(tr("Nereye?"), style = Type.label)
        Choice(carePlaces.keys.filter { it != move.place }, move.to, { carePlaces.getValue(it) }, track = false, enabled = enabled) { model.change(move.copy(to = it)) }
    }
}

/** Şekerin takvim günü yerine kişinin uykusuna göre dağılımı; vardiyalı çalışan için. */
@Composable
internal fun SleepContent(report: SleepReport, model: DayViewModel, reload: () -> Unit) {
    Small(tr("{0} – {1}. Gece yarısını aşan uyku tek uyku sayılır.", formatDayMonth(report.from), formatDayMonth(report.to)) + if (model.personal) "" else tr(" Örnek veri."), Modifier.padding(horizontal = 8.dp))
    report.notes.forEach { Problem(it) }
    if (report.groups.isNotEmpty()) Panel {
        Column(verticalArrangement = gap) {
            Heading(tr("Uykuda ve uyanıkken"), style = Type.section)
            report.groups.forEach {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(it.title, style = Type.bodyStrong)
                    Text(it.text)
                    it.about?.let { about -> Small(about) }
                }
            }
            Small(tr("Hedef {0}–{1} mg/dL. Her ölçüm tek dönemde sayılır.", report.target.lowMgDl, report.target.highMgDl))
        }
    }
    HoursForm(report, model, reload)
    Panel {
        Column(verticalArrangement = gap) {
            Heading(tr("Uykular"), style = Type.section)
            Lines(report.sleeps.map { Line(it.title, it.text, null, if (it.recordId != null) tr("Kaydınız") else tr("Alışılmış saat")) })
            Small(tr("Uykuyu Bakım sekmesinden kaydedebilir, düzeltebilir ve silebilirsiniz."))
        }
    }
}

@Composable
private fun HoursForm(report: SleepReport, model: DayViewModel, reload: () -> Unit) {
    var sleepAt by remember(report) { mutableStateOf(report.usual?.sleepAt) }
    var wakeAt by remember(report) { mutableStateOf(report.usual?.wakeAt) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    Panel {
        Column(verticalArrangement = gap) {
            Heading(tr("Alışılmış uyku saati"), style = Type.section)
            Small(tr("Uyku kaydı olmayan günlerde kullanılır. Vardiya değişen günlerde uykuyu ayrıca kaydedin."))
            PickField(tr("Uyku"), sleepAt ?: tr("Saat seçin"), !busy, Modifier.fillMaxWidth()) { pickTime(context, sleepAt ?: "23:00") { sleepAt = it } }
            PickField(tr("Uyanma"), wakeAt ?: tr("Saat seçin"), !busy, Modifier.fillMaxWidth()) { pickTime(context, wakeAt ?: "07:00") { wakeAt = it } }
            Problem(error)
            SecondButton(tr("Saatleri kaydet"), !busy && sleepAt != null && wakeAt != null) {
                busy = true
                scope.launch {
                    error = try {
                        model.request { it.saveSleepHours(SleepHours(checkNotNull(sleepAt), checkNotNull(wakeAt))) }
                        reload()
                        null
                    } catch (e: DiaryException) {
                        e.message
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }
}

/** Doktora götürülecek özet. Uygulama kendisi göndermez; kişi paylaşım ekranından seçer. */
@Composable
internal fun VisitContent(summary: VisitSummary, personal: Boolean) {
    val context = LocalContext.current
    Panel {
        Column(verticalArrangement = gap) {
            Heading(tr("Randevu özeti"), style = Type.section)
            Small(listOfNotNull(summary.name, "${formatDayMonth(summary.from)} – ${formatDayMonth(summary.to)}", tr("{0} durumudur", formatDateTime(summary.now)), tr("Örnek veri").takeIf { !personal }).joinToString(". ") + ".")
            Heading(tr("Sorularım"), style = Type.bodyStrong)
            if (summary.questions.isEmpty()) Small(tr("Soru seçilmedi. Bakım sekmesindeki Notlar ve sorular bölümünden en çok 3 soru ekleyebilirsiniz."))
            summary.questions.forEachIndexed { i, question -> Text("${i + 1}. $question") }
            summary.sections.forEach { section ->
                Heading(section.title, style = Type.bodyStrong)
                section.lines.forEach { Text("• $it") }
            }
            Small(tr("Kayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir. Raporlar, belgeler ve seçilmeyen notlar eklenmedi. Tek sayfa çıktı için web ekranını kullanın."))
            SecondButton(tr("Metni paylaş")) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, summary.shareText)
                runCatching { context.startActivity(Intent.createChooser(send, tr("Randevu özeti"))) }
            }
        }
    }
}

/** Uyku kayıtları; vardiyalı çalışan için rapor bunları kullanır. */
@Composable
internal fun SleepSection(model: CareViewModel, view: CareView) = Section(tr("Uyku"), tr("Uyku kaydet"), { model.add(CareKind.SLEEP) }) {
    Small(tr("Vardiyalı veya düzensiz uyuyorsanız kaydedin; Rapor sekmesindeki Uyku bölümü şekeri kendi uykunuza göre ayırır."))
    Lines(view.records.filter { it.kind == "sleep" }.take(3).map { r ->
        Line(formatDateTime(r.at), tr("Uykunun başı"), org.bakimgunlugu.core.formatDuration(r.minutes ?: 0), onClick = if (r.editable == true) ({ model.edit(r) }) else null)
    })
}
