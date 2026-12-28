package org.bakimgunlugu.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.CardDraft
import org.bakimgunlugu.core.CareAdvice
import org.bakimgunlugu.core.CareDraft
import org.bakimgunlugu.core.CareKind
import org.bakimgunlugu.core.CareRecord
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.CheckDraft
import org.bakimgunlugu.core.Country
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.MoveDraft
import org.bakimgunlugu.core.OfflineCard
import org.bakimgunlugu.core.carePlaces
import org.bakimgunlugu.core.instantOf
import org.bakimgunlugu.core.tr

/** Bakım bölümü. Günlükle aynı bağlantıyı ve oturumu kullanır ([day]). */
class CareViewModel(val day: DayViewModel, private val clock: () -> Instant = Instant::now) : ViewModel() {
    /** Bağlanılan günlük ve kişi; örnek kipte null. Yeniden girişte aynı kalır. */
    val address get() = day.who
    val write get() = day.may("write")
    private var loaded by mutableStateOf<Pair<String?, CareView>?>(null)
    /** Başka bağlantıdan (örnek veya kişisel) okunan veri gösterilmez. */
    val view get() = loaded?.takeIf { it.first == address }?.second
    var failure by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    /** Formun açıldığı günlük. Bağlantı kaldırılırsa kişisel kayıt örnek sunucuya gitmesin diye form da kapanır. */
    private var formAddress by mutableStateOf<String?>(null)
    private var openDraft by mutableStateOf<CareDraft?>(null)
    private var openCard by mutableStateOf<CardDraft?>(null)
    private var openCheck by mutableStateOf<CheckDraft?>(null)
    val draft get() = openDraft.takeIf { formAddress == address }
    val card get() = openCard.takeIf { formAddress == address }
    val check get() = openCheck.takeIf { formAddress == address }
    private var openMove by mutableStateOf<MoveDraft?>(null)
    val move get() = openMove.takeIf { formAddress == address }
    /** Acil durum kartının internetsiz kopyası; giriş istemeden açılır. */
    var offline by mutableStateOf<OfflineCard?>(null)
        private set
    /** Egzersiz kontrolünün yanıtı; değerler değişince kalkar. */
    var advice by mutableStateOf<CareAdvice?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    /** Açık formun hatası. */
    var message by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    val formOpen get() = draft != null || card != null || check != null || move != null

    fun openOffline(context: Context) { offline = OfflineCards.load(context, clock()) }
    fun closeOffline() { offline = null }
    fun clockNow() = clock()

    fun load() {
        if (!day.mayAny("care", "card")) return
        job?.cancel()
        val source = address
        job = viewModelScope.launch {
            try {
                loaded = source to day.request { it.care() }
                failure = null
                openWaiting()
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) {
                    failure = e.message
                    waiting = null
                }
            }
        }
    }

    /** Başka sekmeden istenen form; bölüm henüz okunmadıysa okununca açılır. */
    private var waiting: Triple<CareKind, String, String?>? = null

    fun start(kind: CareKind, test: String = "hba1c") {
        offline = null
        waiting = Triple(kind, test, address)
        if (view == null) load() else openWaiting()
    }

    private fun openWaiting() {
        val (kind, test, owner) = waiting ?: return
        if (busy || formOpen || owner != address) return
        add(kind, test = test)
    }

    /** Formun saat sınırı; örnek kipte sunucunun örnek saati. */
    val formNow get() = if (day.personal || view == null) clock() else now()

    private fun now() = if (day.personal) clock() else instantOf(checkNotNull(view).now)

    fun add(kind: CareKind, item: String? = null, test: String = "hba1c") = open { openDraft = CareDraft.new(kind, it, now(), item, test) }
    /** Örnek kayıt düzeltilemez; onun yerine yeni kayıt açılır. */
    fun edit(id: String?, otherwise: () -> Unit) {
        val record = view?.records?.firstOrNull { it.id == id && it.editable == true }
        if (record == null) otherwise() else edit(record)
    }
    fun edit(record: CareRecord) = open { openDraft = CareDraft.of(record, it) }
    fun editCard() = open { openCard = CardDraft.of(it.card.card) }
    fun openMove() {
        val from = draft ?: return
        val left = view?.supplies?.firstOrNull { it.recordId == from.id }?.remaining ?: return
        val place = view?.records?.firstOrNull { it.id == from.id }?.place ?: "home"
        open { openMove = MoveDraft(from.id, UUID.randomUUID().toString(), place, left, carePlaces.keys.first { it != place }) }
    }
    fun openCheck() = open { openCheck = CheckDraft() }

    private fun open(form: (CareView) -> Unit) {
        val view = view ?: return
        waiting = null
        message = null
        notice = null
        clear()
        formAddress = address
        form(view)
    }

    fun change(next: CareDraft) { if (!busy) { message = null; openDraft = next } }
    fun change(next: CardDraft) { if (!busy) { message = null; openCard = next } }
    fun change(next: MoveDraft) { if (!busy) { message = null; openMove = next } }
    fun change(next: CheckDraft) { if (!busy) { message = null; advice = null; openCheck = next } }

    fun close() {
        if (busy) return
        clear()
        load()
    }

    private fun clear() {
        openDraft = null
        openCard = null
        openCheck = null
        openMove = null
        advice = null
    }

    fun save() = submit {
        draft?.let { draft ->
            val record = draft.toRecord(now())
            day.request { it.saveCare(draft.id, record) }
            done(tr("Kaydedildi."))
        }
        card?.let { form ->
            val card = form.toCard()
            day.request { it.saveCard(card) }
            done(tr("Acil durum kartı kaydedildi."))
        }
        move?.let { form ->
            val move = form.toMove()
            day.request { it.moveSupply(form.from, move) }
            done(tr("{0} adet taşındı: {1} → {2}.", move.count, carePlaces[form.place], carePlaces[move.to]))
        }
        check?.let { form ->
            val check = form.toCheck()
            advice = day.request { it.checkExercise(check) }
        }
    }

    /** Seyahat formunun ülke listesi; alınamazsa boştur ve form bunu yazar. */
    var countries by mutableStateOf<List<Country>?>(null)
        private set

    fun loadCountries() {
        countries = null
        viewModelScope.launch {
            countries = try { day.request { it.countries() } } catch (e: DiaryException) { emptyList() }
        }
    }

    /** Seyahat listesindeki maddeyi işaretler. Örnek kayıt değiştirilemez. */
    fun toggle(trip: CareRecord, code: String) {
        if (busy) return
        busy = true
        notice = null
        viewModelScope.launch {
            try {
                val done = trip.done.orEmpty()
                val next = trip.copy(id = null, editable = null, done = if (code in done) done - code else done + code)
                day.request { it.saveCare(checkNotNull(trip.id), next) }
                load()
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) notice = e.message
            } finally {
                busy = false
            }
        }
    }

    fun delete() = submit {
        val id = checkNotNull(draft).id
        day.request { it.deleteCare(id) }
        done(tr("Kayıt silindi."))
    }

    private fun done(text: String) {
        clear()
        notice = text
        load()
    }

    private fun submit(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: InvalidEntry) {
                message = e.message
            } catch (e: DiaryException) {
                // Oturum kapandıysa giriş ekranı açılır; yazılanlar girişten sonra yine buradadır.
                if (e.problem == DiaryProblem.OTHER) message = e.message
            } finally {
                busy = false
            }
        }
    }
}
