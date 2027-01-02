package org.bakimgunlugu.app

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.Appointment
import org.bakimgunlugu.core.AppointmentsView
import org.bakimgunlugu.core.BookingDraft
import org.bakimgunlugu.core.IN_PERSON
import org.bakimgunlugu.core.ONLINE
import org.bakimgunlugu.core.Professional
import org.bakimgunlugu.core.SharedRecords
import org.bakimgunlugu.core.SharingInput
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatShortDay
import org.bakimgunlugu.core.formatTime
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.visitName

/** Bakım'daki "Uzman görüşmesi" kartı. Sunucuda kapalıysa hiç görünmez. */
@Composable
internal fun AppointmentsCard(model: AppointmentsViewModel) {
    val view = model.view ?: return
    Section(tr("Uzman görüşmesi"), tr("Randevu al").takeIf { view.bookable }, model::startBooking) {
        Emergency(view)
        if (view.sample) SampleNote()
        if (model.stale) {
            Problem(tr("Randevular yenilenemedi."))
            SecondButton(tr("Yeniden dene"), onClick = model::load)
        }
        model.notice?.let { Said(it) }
        if (view.ahead.isEmpty()) Small(tr("Diyabetle ilgilenen doktor, hemşire ve diyetisyenle görüntülü veya yüz yüze görüşmek için saat seçin. Hangi kayıtları göreceğine siz karar verirsiniz."))
        if (view.needsPlan) NeedsPlan()
        fun line(a: Appointment) = Line(a.professional.name, "${a.professional.kindName} · ${a.visitName}", formatDateTime(a.startsAt), a.status, a.joinable) { model.open(a) }
        Lines(view.ahead.map(::line))
        if (view.past.isNotEmpty()) {
            Text(tr("Önceki randevular"), style = Type.bodyStrong)
            Lines(view.past.map(::line))
        }
    }
}

@Composable
internal fun AppointmentScreen(model: AppointmentsViewModel, modifier: Modifier) {
    val view = model.view ?: return
    when (val page = model.page) {
        is AppointmentPage.Choosing -> if (page.person == null) People(model, view, page, modifier) else Profile(model, view, page.person, page.visit, modifier)
        is AppointmentPage.Booking -> BookingForm(model, view, page, modifier)
        is AppointmentPage.Details -> model.appointment?.let { Details(model, view, page, it, modifier) }
        is AppointmentPage.InCall -> CallScreen(page.page, page.who, modifier, model::left)
        null -> Unit
    }
}

@Composable
private fun SampleNote() = Notice { NoticeText(tr("Örnek bölüm: uzmanlar ve saatler uydurmadır, randevu kimseye gitmez, karşınıza kimse çıkmaz.")) }

@Composable
private fun Emergency(view: AppointmentsView) = Column {
    Notice {
        NoticeText(tr("Acil durumda önce 112."), strong = true)
        NoticeText(view.emergency)
    }
    Call(tr("Acil çağrı"), "112")
}

/** Ekran okuyucu sonucu kendiliğinden okur. */
@Composable
private fun Said(text: String) = Notice(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { NoticeText(text) }

@Composable
private fun Part(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = gap) {
    Text(title, style = Type.section)
    content()
}

@Composable
private fun Fact(label: String, value: String) = Column {
    Small(label)
    Text(value)
}

/** Görüntülü görüşmede yalnız uzmanın çalıştığı yerin adı; adres orada muayene olacakmış gibi durmasın. Örnek numara aranmaz. */
@Composable
private fun Place(person: Professional, visit: String, sample: Boolean) {
    val at = person.institution ?: return
    Fact(tr("Kurum"), at.name)
    if (visit == ONLINE) return
    Fact(tr("Adres"), at.address)
    if (sample) Fact(tr("Telefon"), at.phone) else Call(tr("Telefon"), at.phone)
}

@Composable
private fun NeedsPlan() = Small(tr("Yeni görüntülü randevu bireysel ve aile paketindedir. Yüz yüze randevu ve alınmış randevular paketten bağımsızdır."))

@Composable
private fun People(model: AppointmentsViewModel, view: AppointmentsView, page: AppointmentPage.Choosing, modifier: Modifier) {
    BackHandler(onBack = model::close)
    FormPage(modifier, tr("Randevu al"), !model.busy, model::close, actions = {
        Problem(model.message)
        if (model.message != null) SecondButton(tr("Yeniden dene"), !model.busy, model::loadPeople)
    }) {
        Emergency(view)
        if (view.sample) SampleNote()
        if (view.visits.size > 1) Part(tr("Görüşme türü")) { Chips(view.visits, { it == page.visit }, ::visitName, !model.busy, model::chooseVisit) }
        if (view.locked(page.visit)) {
            NeedsPlan()
            return@FormPage
        }
        if (page.visit == IN_PERSON) {
            Small(tr("Özel hastane ve merkezler listelenir. Devlet hastanesi randevusu MHRS'den alınır."))
            Out(tr("MHRS'yi aç"), "https://www.mhrs.gov.tr/")
        }
        val people = page.people
        if (people == null) {
            if (model.message == null) Small(tr("Yükleniyor…"))
            return@FormPage
        }
        Chips(listOf(null) + view.kinds.filter { kind -> people.any { it.kind == kind.code } }, { it?.code == page.kind }, { it?.name ?: tr("Hepsi") }, !model.busy) { model.filter(it?.code) }
        Lines(people.filter { page.kind == null || it.kind == page.kind }.map { p ->
            Line(p.name, listOfNotNull(p.kindName, p.specialty, p.institution?.name.takeIf { page.visit == IN_PERSON }).joinToString(" · "), p.slots.firstOrNull()?.let(::formatDateTime), if (p.slots.isEmpty()) tr("Boş saat yok") else tr("İlk boş saat")) { model.choose(p) }
        })
    }
}

@Composable
private fun Profile(model: AppointmentsViewModel, view: AppointmentsView, person: Professional, visit: String, modifier: Modifier) {
    BackHandler { model.choose(null as Professional?) }
    val days = person.slotDays
    var chosen by rememberSaveable(person.id) { mutableStateOf<String?>(null) }
    val day = chosen?.takeIf { it in days } ?: days.keys.firstOrNull()
    FormPage(modifier, person.name, !model.busy, model::close, actions = {
        Problem(model.message)
        SecondButton(tr("Başka uzman seç"), !model.busy) { model.choose(null as Professional?) }
    }) {
        Text("${person.kindName} · ${person.specialty}", style = Type.bodyStrong)
        if (view.sample) SampleNote()
        person.about?.let { Text(it) }
        Fact(tr("Diller"), person.languageNames)
        Fact(tr("Görüşme"), if (visit == ONLINE) tr("Görüntülü, {0} dakika", person.minutes) else tr("Yüz yüze, {0} dakika", person.minutes))
        Place(person, visit, view.sample)
        if (day == null) Small(tr("Önümüzdeki 14 günde boş saat yok."))
        else {
            Part(tr("Gün")) { Chips(days.keys.toList(), { it == day }, ::formatShortDay, !model.busy) { chosen = it } }
            Part(tr("Boş saatler")) { Chips(days.getValue(day), { false }, ::formatTime, !model.busy) { model.choose(it) } }
            Small(tr("Saatler Türkiye saatidir."))
        }
    }
}

@Composable
private fun BookingForm(model: AppointmentsViewModel, view: AppointmentsView, page: AppointmentPage.Booking, modifier: Modifier) {
    BackHandler(onBack = model::otherSlot)
    val draft = page.draft
    FormPage(modifier, draft.person.name, !model.busy, model::close, actions = {
        Problem(model.message)
        MainButton(tr("Randevuyu al"), !model.busy, model::book)
        SecondButton(tr("Başka saat seç"), !model.busy, model::otherSlot)
    }) {
        val online = draft.visit == ONLINE
        Text(if (online) tr("{0}, {1} dakika, görüntülü görüşme", formatDateTime(draft.slot), draft.person.minutes) else tr("{0}, {1} dakika, yüz yüze", formatDateTime(draft.slot), draft.person.minutes), style = Type.bodyStrong)
        if (!online) draft.person.institution?.let { Text("${it.name}, ${it.address}") }
        Emergency(view)
        if (view.sample) SampleNote()
        NoteField(tr("Ne konuşmak istiyorsunuz? (isteğe bağlı)"), draft.reason, !model.busy, BookingDraft.MAX_REASON) { model.change(draft.copy(reason = it)) }
        SharingFields(model, view, draft.person.name, draft.sharing, page.records) { model.change(draft.copy(sharing = it)) }
        Part(tr("Görüşmeden önce bilin")) { view.notice.of(draft.visit).forEach { Text("• $it") } }
        Column {
            Tick(tr("Durum acil değil"), draft.notEmergency, !model.busy) { model.change(draft.copy(notEmergency = it)) }
            Tick(if (online) tr("Bilgilendirmeyi okudum, uzaktan görüşmeyi kabul ediyorum") else tr("Bilgilendirmeyi okudum"), draft.informed, !model.busy) { model.change(draft.copy(informed = it)) }
        }
    }
}

@Composable
private fun SharingFields(model: AppointmentsViewModel, view: AppointmentsView, person: String, value: SharingInput, records: SharedRecords?, onChange: (SharingInput) -> Unit) =
    Part(tr("Hangi kayıtları görsün?")) {
        Small(tr("Seçmezseniz hiçbir kayıt gösterilmez. Randevudan sonra da değiştirebilir, istediğiniz an durdurabilirsiniz."))
        view.parts.forEach { part ->
            Column {
                Tick(part.name, part.code in value.parts, part.allowed && !model.busy) { onChange(value.toggled(part.code)) }
                Small(if (part.allowed) part.description else tr("Bu kayıtlar sizinle paylaşılmadığı için seçilemez."))
            }
        }
        if (value.parts.isNotEmpty()) {
            Text(tr("Kayıtların dönemi"), style = Type.label)
            Chips(view.days, { it == value.days }, { tr("Son {0} gün", it) }, !model.busy) { onChange(value.within(it)) }
            Text(tr("Ne zaman kapansın?"), style = Type.label)
            Chips(view.keeps, { it.code == value.keep }, { it.name }, !model.busy) { onChange(value.until(it.code)) }
            Small(tr("Kayıtlar randevudan 1 gün önce görünür olur ve o andaki hâliyle gösterilir."))
            SecondButton(tr("Uzmanın göreceğine bak"), !model.busy, model::preview)
            records?.let { Records(it) }
            Tick(tr("Seçtiğim sağlık kayıtlarının {0} tarafından, seçtiğim süre boyunca görülmesine açık rıza veriyorum", person), value.consent, !model.busy) { onChange(value.copy(consent = it)) }
        }
    }

@Composable
private fun Records(records: SharedRecords) = Panel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
    Text(tr("Uzmanın göreceği kayıtlar"), style = Type.bodyStrong)
    if (records.sections.isEmpty()) Small(tr("Seçilen dönemde gösterilecek kayıt yok."))
    records.sections.forEach { section ->
        Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(section.title, style = Type.label)
            section.lines.forEach { Small(it) }
        }
    }
}

@Composable
private fun Details(model: AppointmentsViewModel, view: AppointmentsView, page: AppointmentPage.Details, a: Appointment, modifier: Modifier) {
    BackHandler(onBack = model::close)
    // Katılma düğmesi ekran açıkken de zamanında görünsün.
    LaunchedEffect(a.id) {
        while (true) {
            delay(30_000)
            model.load()
        }
    }
    var asking by rememberSaveable(a.id) { mutableStateOf(false) }
    var joining by rememberSaveable(a.id) { mutableStateOf(false) }
    // İzin verilmese de görüşmeye girilir; eksik olan görüşme ekranında yazar.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { model.join() }
    val live = a.sharing?.takeIf { !it.ended }
    FormPage(modifier, a.professional.name, !model.busy, model::close, actions = {
        model.notice?.let { Said(it) }
        Problem(model.message)
        if (a.joinable && !joining) MainButton(tr("Görüşmeye katıl"), !model.busy) { joining = true }
    }) {
        if (view.sample) SampleNote()
        if (a.state == "cancelled") Said(tr("Bu randevu iptal edildi."))
        Fact(tr("Zaman"), "${formatDateTime(a.startsAt)} – ${formatTime(a.endsAt)}")
        Fact(tr("Uzman"), "${a.professional.kindName}, ${a.professional.specialty}")
        Fact(tr("Görüşme"), a.visitName)
        Place(a.professional, a.visit, view.sample)
        Fact(tr("Randevuyu alan"), a.bookedBy)
        a.reason?.let { Fact(tr("Konu"), it) }
        if (a.state == "upcoming") a.joinFrom?.let { Text(tr("Katılma düğmesi {0} saatinde açılır.", formatDateTime(it))) }
        if (a.joinable && joining) Part(tr("Katılmadan önce")) {
            Emergency(view)
            Text("• " + tr("Kamera ve mikrofonunuz açılır; görüşme sırasında kapatabilirsiniz."))
            Text("• " + tr("Görüşme kaydedilmez. Yanınızda başka biri varsa uzmana söyleyin."))
            MainButton(tr("Acil değil, katıl"), !model.busy) { permission.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }
            SecondButton(tr("Vazgeç"), !model.busy) { joining = false }
        }

        Part(tr("Kayıt paylaşımı")) {
            Text(live?.text ?: if (a.sharing == null) tr("Hiçbir kayıt paylaşılmıyor.") else tr("Paylaşım bitti. Uzman artık hiçbir kaydı göremez."))
            live?.let { Small(tr("Rızayı veren: {0}", it.givenBy)) }
            val changing = page.changing
            if (changing == null) {
                page.records?.let { Records(it) }
                if (live?.open == true && page.records == null) SecondButton(tr("Şu anda gördüklerine bak"), !model.busy, model::showShared)
                if (view.mayBook && a.ahead) SecondButton(if (live != null) tr("Paylaşımı değiştir") else tr("Kayıt paylaş"), !model.busy, model::startSharing)
                if (view.mayBook && live != null) SecondButton(tr("Paylaşımı durdur"), !model.busy, model::stopSharing)
            } else {
                SharingFields(model, view, a.professional.name, changing, page.records, model::change)
                MainButton(tr("Paylaşımı kaydet"), !model.busy, model::saveSharing)
                SecondButton(tr("Vazgeç"), !model.busy) { model.change(null as SharingInput?) }
            }
        }
        if (view.mayBook && a.cancellable(view.now)) SecondButton(tr("Randevuyu iptal et"), !model.busy) { asking = true }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Randevu iptal edilsin mi?")) },
        text = { Text(tr("Saat başkasına açılır ve kayıt paylaşımı biter.")) },
        confirmButton = { TextButton({ asking = false; model.cancel() }) { Text(tr("Evet, iptal et")) } },
        dismissButton = { TextButton({ asking = false }) { Text(tr("Hayır, kalsın")) } },
    )
}
