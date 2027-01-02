package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.Appointment
import org.bakimgunlugu.core.AppointmentsView
import org.bakimgunlugu.core.BookingDraft
import org.bakimgunlugu.core.CallPage
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.Professional
import org.bakimgunlugu.core.SharedRecords
import org.bakimgunlugu.core.SharingInput
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.tr

/** Uzman görüşmesinin tam ekran sayfaları. */
sealed interface AppointmentPage {
    /** Uzman listesi; [person] seçiliyse profili ve boş saatleri. */
    data class Choosing(val visit: String, val people: List<Professional>? = null, val kind: String? = null, val person: Professional? = null) : AppointmentPage
    /** [records]: uzmanın bu seçimle göreceği kayıtlar. */
    data class Booking(val draft: BookingDraft, val records: SharedRecords? = null) : AppointmentPage
    /** [changing]: düzenlenmekte olan paylaşım; [records]: uzmanın gördüğü veya göreceği kayıtlar. */
    data class Details(val id: String, val changing: SharingInput? = null, val records: SharedRecords? = null) : AppointmentPage
    class InCall(val page: CallPage, val who: String) : AppointmentPage
}

/** Uzman randevuları ve görüntülü görüşme. Günlükle aynı bağlantıyı ve oturumu kullanır ([day]); sunucuda kapalıysa hiç görünmez. */
class AppointmentsViewModel(val day: DayViewModel) : ViewModel() {
    private val address get() = day.who
    private var loaded by mutableStateOf<Pair<String?, AppointmentsView>?>(null)
    /** Kapalıysa, okunmadıysa veya başka günlükten okunduysa null. */
    val view get() = loaded?.takeIf { it.first == address }?.second?.takeIf { it.enabled }
    /** Son yenileme başarısız; eski liste görünmeye devam eder. */
    var stale by mutableStateOf(false)
        private set
    private var job: Job? = null

    /** Sayfanın açıldığı günlük. Günlük değişirse sayfa kapanır; seçilen kayıtlar başkasının randevusuna gitmez. */
    private var pageAddress by mutableStateOf<String?>(null)
    private var openPage by mutableStateOf<AppointmentPage?>(null)
    val page get() = openPage.takeIf { view != null && pageAddress == address }
    val appointment: Appointment? get() = (page as? AppointmentPage.Details)?.let { open -> view?.appointments?.find { it.id == open.id } }
    val formOpen get() = page != null

    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    fun load() {
        job?.cancel()
        val source = address
        job = viewModelScope.launch {
            try {
                loaded = source to day.request { it.appointments() }
                stale = false
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) stale = true
            }
        }
    }

    fun startBooking() {
        if (busy) return
        val view = view ?: return
        open(AppointmentPage.Choosing(view.visits.first { !view.locked(it) }))
        loadPeople()
    }

    /** Boş saatler başkası randevu aldıkça değişir; listeye her dönüşte yenilenir. */
    fun loadPeople() = submit {
        val visit = (page as? AppointmentPage.Choosing)?.visit ?: return@submit
        val people = ask { it.professionals(visit) }
        (openPage as? AppointmentPage.Choosing)?.let { now -> openPage = now.copy(people = people, person = people.find { it.id == now.person?.id }) }
    }

    fun chooseVisit(visit: String) {
        val now = page as? AppointmentPage.Choosing ?: return
        if (busy || now.visit == visit) return
        replace<AppointmentPage.Choosing> { AppointmentPage.Choosing(visit) }
        if (view?.locked(visit) == false) loadPeople()
    }
    fun filter(kind: String?) = replace<AppointmentPage.Choosing> { it.copy(kind = kind) }
    fun choose(person: Professional?) = replace<AppointmentPage.Choosing> { it.copy(person = person) }
    fun choose(slot: String) = replace<AppointmentPage.Choosing> { page ->
        val view = view
        if (view == null || page.person == null) page else AppointmentPage.Booking(BookingDraft(UUID.randomUUID().toString(), page.person, slot, sharing = view.nothingShared, visit = page.visit))
    }

    fun otherSlot() {
        val draft = (page as? AppointmentPage.Booking)?.draft ?: return
        if (busy) return
        message = null
        openPage = AppointmentPage.Choosing(draft.visit, person = draft.person)
        loadPeople()
    }

    /** Paylaşım seçimi değişince eski önizleme geçmez. */
    fun change(draft: BookingDraft) = replace<AppointmentPage.Booking> { AppointmentPage.Booking(draft, it.records.takeIf { _ -> draft.sharing.sameRecords(it.draft.sharing) }) }

    fun preview() = submit {
        when (val now = page) {
            is AppointmentPage.Booking -> show(now.draft.sharing)
            is AppointmentPage.Details -> now.changing?.let { show(it) }
            else -> Unit
        }
    }

    private suspend fun show(sharing: SharingInput) {
        val records = ask { it.previewSharing(sharing) }
        openPage = when (val now = openPage) {
            is AppointmentPage.Booking -> if (now.draft.sharing.sameRecords(sharing)) now.copy(records = records) else now
            is AppointmentPage.Details -> if (now.changing?.sameRecords(sharing) == true) now.copy(records = records) else now
            else -> now
        }
    }

    fun book() = submit {
        val draft = (page as? AppointmentPage.Booking)?.draft ?: return@submit
        val booking = draft.toBooking(view ?: return@submit)
        ask { it.book(draft.id, booking) }
        finish(tr("Randevu alındı: {0}, {1}.", draft.person.name, formatDateTime(draft.slot)))
    }

    fun open(appointment: Appointment) { if (!busy) open(AppointmentPage.Details(appointment.id)) }

    fun startSharing() = replace<AppointmentPage.Details> { now ->
        val sharing = appointment?.sharing?.takeIf { !it.ended }
        now.copy(changing = sharing?.let { SharingInput(it.parts, it.days, it.keep, consent = false) } ?: view?.nothingShared, records = null)
    }
    fun change(sharing: SharingInput?) = replace<AppointmentPage.Details> {
        it.copy(changing = sharing, records = it.records.takeIf { _ -> sharing != null && it.changing?.sameRecords(sharing) == true })
    }

    fun saveSharing() = submit {
        val now = page as? AppointmentPage.Details ?: return@submit
        val sharing = now.changing ?: return@submit
        if (sharing.parts.isEmpty()) throw InvalidEntry(tr("En az bir kayıt seçin. Paylaşmak istemiyorsanız vazgeçin veya paylaşımı durdurun."))
        sharing.checked()
        ask { it.share(now.id, sharing) }
        sharingChanged(now.id, tr("Paylaşım kaydedildi."))
    }

    fun stopSharing() = submit {
        val id = appointment?.id ?: return@submit
        ask { it.stopSharing(id) }
        sharingChanged(id, tr("Paylaşım durdu."))
    }

    private fun sharingChanged(id: String, text: String) {
        openPage = AppointmentPage.Details(id)
        notice = text
        load()
    }

    fun showShared() = submit {
        val id = appointment?.id ?: return@submit
        val records = ask { it.sharedRecords(id) }
        (openPage as? AppointmentPage.Details)?.let { openPage = it.copy(records = records) }
    }

    fun cancel() = submit {
        val id = appointment?.id ?: return@submit
        ask { it.cancelAppointment(id) }
        finish(tr("Randevu iptal edildi."))
    }

    fun join() = submit {
        val appointment = appointment ?: return@submit
        val call = ask { it.joinCall(appointment.id) }
        openPage = AppointmentPage.InCall(call, appointment.professional.name)
    }

    /** Görüşme sayfası kapandı; [text] boş değilse nedeni. */
    fun left(text: String) { if (openPage is AppointmentPage.InCall) finish(text.ifEmpty { null }) }

    fun close() {
        if (busy) return
        // Sonucu doğrulanamayan istek sunucuya ulaşmış olabilir; liste yenilenir.
        finish(null)
    }

    private fun open(page: AppointmentPage) {
        if (view == null) return
        message = null
        notice = null
        pageAddress = address
        openPage = page
    }

    private fun finish(text: String?) {
        openPage = null
        message = null
        notice = text
        load()
    }

    private inline fun <reified T : AppointmentPage> replace(next: (T) -> AppointmentPage) {
        val now = page as? T ?: return
        if (busy) return
        message = null
        notice = null
        openPage = next(now)
    }

    private suspend fun <T> ask(action: (Diary) -> T): T = day.requestFor(pageAddress, action)

    private fun submit(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        notice = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: InvalidEntry) {
                message = e.message
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) message = e.message
            } finally {
                busy = false
            }
        }
    }
}

private fun SharingInput.sameRecords(other: SharingInput) = parts == other.parts && days == other.days && keep == other.keep
