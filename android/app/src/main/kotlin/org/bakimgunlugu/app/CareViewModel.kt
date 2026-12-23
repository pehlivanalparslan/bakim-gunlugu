package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.CardDraft
import org.bakimgunlugu.core.CareAdvice
import org.bakimgunlugu.core.CareDraft
import org.bakimgunlugu.core.CareKind
import org.bakimgunlugu.core.CareRecord
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.CheckDraft
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.instantOf

/** Bakım bölümü. Günlükle aynı bağlantıyı ve oturumu kullanır ([day]). */
class CareViewModel(val day: DayViewModel, private val clock: () -> Instant = Instant::now) : ViewModel() {
    private var loaded by mutableStateOf<Pair<Diary, CareView>?>(null)
    /** Başka bağlantıdan (örnek veya kişisel) okunan veri gösterilmez. */
    val view get() = loaded?.takeIf { it.first === day.diary }?.second
    var failure by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    var draft by mutableStateOf<CareDraft?>(null)
        private set
    var card by mutableStateOf<CardDraft?>(null)
        private set
    var check by mutableStateOf<CheckDraft?>(null)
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
    val formOpen get() = draft != null || card != null || check != null

    fun load() {
        job?.cancel()
        val source = day.diary
        job = viewModelScope.launch {
            try {
                loaded = source to day.request { it.care() }
                failure = null
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) failure = e.message
            }
        }
    }

    private fun now() = if (day.personal) clock() else instantOf(checkNotNull(view).now)

    fun add(kind: CareKind, item: String? = null, test: String = "hba1c") = open { draft = CareDraft.new(kind, it, now(), item, test) }
    /** Örnek kayıt düzeltilemez; onun yerine yeni kayıt açılır. */
    fun edit(id: String?, otherwise: () -> Unit) {
        val record = view?.records?.firstOrNull { it.id == id && it.editable == true }
        if (record == null) otherwise() else edit(record)
    }
    fun edit(record: CareRecord) = open { draft = CareDraft.of(record, it) }
    fun editCard() = open { card = CardDraft.of(it.card.card) }
    fun openCheck() = open { check = CheckDraft() }

    private fun open(form: (CareView) -> Unit) {
        val view = view ?: return
        message = null
        notice = null
        advice = null
        form(view)
    }

    fun change(next: CareDraft) { if (!busy) { message = null; draft = next } }
    fun change(next: CardDraft) { if (!busy) { message = null; card = next } }
    fun change(next: CheckDraft) { if (!busy) { message = null; advice = null; check = next } }

    fun close() {
        if (busy) return
        clear()
        load()
    }

    private fun clear() {
        draft = null
        card = null
        check = null
        advice = null
    }

    fun save() = submit {
        draft?.let { draft ->
            val record = draft.toRecord(now())
            day.request { it.saveCare(draft.id, record) }
            done("Kaydedildi.")
        }
        card?.let { form ->
            val card = form.toCard()
            day.request { it.saveCard(card) }
            done("Acil durum kartı kaydedildi.")
        }
        check?.let { form ->
            val check = form.toCheck()
            advice = day.request { it.checkExercise(check) }
        }
    }

    fun delete() = submit {
        val id = checkNotNull(draft).id
        day.request { it.deleteCare(id) }
        done("Kayıt silindi.")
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
