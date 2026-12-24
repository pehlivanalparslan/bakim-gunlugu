package org.bakimgunlugu.app

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.CareKind
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.MoveDraft
import org.bakimgunlugu.core.SleepHours
import org.bakimgunlugu.core.SleepReport
import org.bakimgunlugu.core.VisitSummary
import org.bakimgunlugu.core.carePlaces
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatDayMonth

@Composable
internal fun TripsSection(model: CareViewModel, view: CareView) = Section("Seyahat hazırlığı", "Seyahat ekle", { model.add(CareKind.TRIP) }) {
    if (view.trips.isEmpty()) Small("Gidiş ve dönüş gününü yazın; gereken set ve sensör sayısı iki katıyla hesaplanır.")
    view.trips.forEach { trip ->
        val record = view.records.firstOrNull { it.id == trip.recordId && it.editable == true }
        Text(trip.name, style = Type.bodyStrong)
        Small("${formatDayMonth(trip.startsOn)} – ${formatDayMonth(trip.endsOn)}, ${trip.days} gün. ${trip.items.count { it.done }}/${trip.items.size} hazır.")
        Column {
            trip.items.forEach { item ->
                val label = item.text + item.need?.let { ": $it adet" }.orEmpty() + item.inBag?.let { " (çantada $it)" }.orEmpty()
                Tick(label, item.done, record != null && !model.busy) { record?.let { model.toggle(it, item.code) } }
            }
        }
        if (record == null) Small("Örnek seyahat; işaretlenemez.") else SecondButton("Seyahati düzenle") { model.edit(record) }
    }
}

/** Yük notu ve doktora sorular. Paylaşım kişinin seçimidir; puan veya yorum yoktur. */
@Composable
internal fun NotesSection(model: CareViewModel, view: CareView) = Section("Notlar ve sorular", "Soru ekle", { model.add(CareKind.QUESTION) }) {
    fun lines(kind: String) = view.records.filter { it.kind == kind }.take(5).map { r ->
        Line(r.text.orEmpty(), formatDayMonth(r.at.take(10)), null, if (r.share == true) "Özete girecek" else "Yalnız burada", onClick = if (r.editable == true) ({ model.edit(r) }) else null)
    }
    Text("Doktora sorularım", style = Type.bodyStrong)
    Lines(lines("question"))
    Text("Bugün beni zorlayan neydi?", style = Type.bodyStrong)
    Lines(lines("note"))
    SecondButton("Not ekle") { model.add(CareKind.NOTE) }
    Small("İsteğe bağlıdır. Randevu özetine yalnız seçtikleriniz girer; özet Rapor sekmesindeki Randevu bölümündedir.")
}

@Composable
internal fun MoveForm(model: CareViewModel, move: MoveDraft, modifier: Modifier) {
    val enabled = !model.busy
    BackHandler(onBack = model::close)
    FormPage(modifier, "Başka yere taşı", enabled, model::close, actions = {
        Problem(model.message)
        MainButton(if (model.busy) "Gönderiliyor…" else "Taşı", enabled, model::save)
    }) {
        Text("${carePlaces[move.place]}: ${move.left} adet")
        Field("Kaç adet?", move.count, enabled, KeyboardType.Number) { model.change(move.copy(count = it)) }
        Text("Nereye?", style = Type.label)
        Choice(carePlaces.keys.filter { it != move.place }, move.to, { carePlaces.getValue(it) }, track = false, enabled = enabled) { model.change(move.copy(to = it)) }
    }
}

/** Şekerin takvim günü yerine kişinin uykusuna göre dağılımı; vardiyalı çalışan için. */
@Composable
internal fun SleepContent(report: SleepReport, model: DayViewModel, reload: () -> Unit) {
    Small("${formatDayMonth(report.from)} – ${formatDayMonth(report.to)}. Gece yarısını aşan uyku tek uyku sayılır." + if (model.personal) "" else " Örnek veri.", Modifier.padding(horizontal = 8.dp))
    report.notes.forEach { Problem(it) }
    if (report.groups.isNotEmpty()) Panel {
        Column(verticalArrangement = gap) {
            Heading("Uykuda ve uyanıkken", style = Type.section)
            report.groups.forEach {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(it.title, style = Type.bodyStrong)
                    Text(it.text)
                    it.about?.let { about -> Small(about) }
                }
            }
            Small("Hedef ${report.target.lowMgDl}–${report.target.highMgDl} mg/dL. Her ölçüm tek dönemde sayılır.")
        }
    }
    HoursForm(report, model, reload)
    Panel {
        Column(verticalArrangement = gap) {
            Heading("Uykular", style = Type.section)
            Lines(report.sleeps.map { Line(it.title, it.text, null, if (it.recordId != null) "Kaydınız" else "Alışılmış saat") })
            Small("Uykuyu Bakım sekmesinden kaydedebilir, düzeltebilir ve silebilirsiniz.")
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
            Heading("Alışılmış uyku saati", style = Type.section)
            Small("Uyku kaydı olmayan günlerde kullanılır. Vardiya değişen günlerde uykuyu ayrıca kaydedin.")
            PickField("Uyku", sleepAt ?: "Saat seçin", !busy, Modifier.fillMaxWidth()) { pickTime(context, sleepAt ?: "23:00") { sleepAt = it } }
            PickField("Uyanma", wakeAt ?: "Saat seçin", !busy, Modifier.fillMaxWidth()) { pickTime(context, wakeAt ?: "07:00") { wakeAt = it } }
            Problem(error)
            SecondButton("Saatleri kaydet", !busy && sleepAt != null && wakeAt != null) {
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
            Heading("Randevu özeti", style = Type.section)
            Small(listOfNotNull(summary.name, "${formatDayMonth(summary.from)} – ${formatDayMonth(summary.to)}", "${formatDateTime(summary.now)} durumudur", "Örnek veri".takeIf { !personal }).joinToString(". ") + ".")
            Heading("Sorularım", style = Type.bodyStrong)
            if (summary.questions.isEmpty()) Small("Soru seçilmedi. Bakım sekmesindeki Notlar ve sorular bölümünden en çok 3 soru ekleyebilirsiniz.")
            summary.questions.forEachIndexed { i, question -> Text("${i + 1}. $question") }
            summary.sections.forEach { section ->
                Heading(section.title, style = Type.bodyStrong)
                section.lines.forEach { Text("• $it") }
            }
            Small("Kayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir. Raporlar, belgeler ve seçilmeyen notlar eklenmedi. Tek sayfa çıktı için web ekranını kullanın.")
            SecondButton("Metni paylaş") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, summary.shareText)
                runCatching { context.startActivity(Intent.createChooser(send, "Randevu özeti")) }
            }
        }
    }
}

/** Uyku kayıtları; vardiyalı çalışan için rapor bunları kullanır. */
@Composable
internal fun SleepSection(model: CareViewModel, view: CareView) = Section("Uyku", "Uyku kaydet", { model.add(CareKind.SLEEP) }) {
    Small("Vardiyalı veya düzensiz uyuyorsanız kaydedin; Rapor sekmesindeki Uyku bölümü şekeri kendi uykunuza göre ayırır.")
    Lines(view.records.filter { it.kind == "sleep" }.take(3).map { r ->
        Line(formatDateTime(r.at), "Uykunun başı", org.bakimgunlugu.core.formatDuration(r.minutes ?: 0), onClick = if (r.editable == true) ({ model.edit(r) }) else null)
    })
}
