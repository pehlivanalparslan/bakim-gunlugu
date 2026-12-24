package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.CareTask
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.ReportDraft
import org.bakimgunlugu.core.RequestIds
import org.bakimgunlugu.core.TaskAction
import org.bakimgunlugu.core.TaskDraft
import org.bakimgunlugu.core.TasksView
import org.bakimgunlugu.core.instantOf
import org.bakimgunlugu.core.tr

data class CancelDraft(val task: CareTask, val reason: String = "")

/** Bakım devri. Kimin üstlendiğine ve toplama neyin gireceğine sunucu karar verir; burada yalnız gösterilir. */
class TaskViewModel(val day: DayViewModel, private val clock: () -> Instant = Instant::now) : ViewModel() {
    var opened by mutableStateOf(false)
        private set
    private var loaded by mutableStateOf<Pair<String?, TasksView>?>(null)
    /** Başka bağlantıdan veya başka kişiyle okunan görevler gösterilmez. */
    val view get() = loaded?.takeIf { it.first == day.who }?.second
    var failure by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    /** Ayrıntısı açık görev. */
    var expanded by mutableStateOf<String?>(null)
        private set
    private val read = mutableSetOf<Pair<String?, String>>()

    private var formOwner by mutableStateOf<String?>(null)
    private var openDraft by mutableStateOf<TaskDraft?>(null)
    private var openReport by mutableStateOf<ReportDraft?>(null)
    private var openCancel by mutableStateOf<CancelDraft?>(null)
    val draft get() = openDraft.takeIf { formOwner == day.who }
    val report get() = openReport.takeIf { formOwner == day.who }
    val cancel get() = openCancel.takeIf { formOwner == day.who }
    val formOpen get() = draft != null || report != null || cancel != null
    var busy by mutableStateOf(false)
        private set
    /** Açık formun veya son işlemin hatası. */
    var message by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    private val requests = RequestIds()

    fun open() { opened = true }
    fun leave() {
        opened = false
        expanded = null
        message = null
        notice = null
    }

    fun load() {
        if (!day.may("tasks")) return
        job?.cancel()
        val source = day.who
        job = viewModelScope.launch {
            try {
                loaded = source to day.request { it.tasks() }
                failure = null
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) failure = e.message
            }
        }
    }

    /** Ayrıntıyı açmak "okundu" sayılır; üstlenmek ayrı bir işlemdir. */
    fun expand(task: CareTask) {
        message = null
        if (expanded == task.id) { expanded = null; return }
        expanded = task.id
        val key = day.who to task.id
        if (!read.add(key)) return
        viewModelScope.launch {
            try {
                day.request { it.readTask(task.id) }
                load()
            } catch (e: DiaryException) {
                read -= key
            }
        }
    }

    private fun now() = if (day.personal) clock() else instantOf(checkNotNull(view).now)

    fun add() = form { openDraft = TaskDraft.new(it, now()) }
    fun report(task: CareTask) = form { openReport = ReportDraft.new(task, now()) }
    fun cancel(task: CareTask) = form { openCancel = CancelDraft(task) }

    private fun form(open: (TasksView) -> Unit) {
        val view = view ?: return
        message = null
        notice = null
        clear()
        formOwner = day.who
        open(view)
    }

    fun change(next: TaskDraft) { if (!busy) { message = null; openDraft = next } }
    fun change(next: ReportDraft) { if (!busy) { message = null; openReport = next } }
    fun change(next: CancelDraft) { if (!busy) { message = null; openCancel = next } }

    fun close() {
        if (busy) return
        clear()
        message = null
        load()
    }

    private fun clear() {
        openDraft = null
        openReport = null
        openCancel = null
    }

    fun act(task: CareTask, action: TaskAction) = submit { send(task, action) }

    private suspend fun send(task: CareTask, action: TaskAction) {
        val request = requests.of(task.id, action)
        day.request { it.actOnTask(task.id, request, action) }
    }

    fun save() = submit {
        draft?.let { draft ->
            val input = draft.toInput()
            day.request { it.createTask(draft.id, input) }
            done(tr("Görev eklendi."))
        }
        report?.let { form ->
            send(form.task, form.toAction())
            done(tr("Bildirildi."))
        }
        cancel?.let { form ->
            send(form.task, TaskAction("cancel", form.task.version, reason = form.reason.trim().ifEmpty { null }))
            done(tr("Görev iptal edildi."))
        }
    }

    private fun done(text: String) {
        clear()
        notice = text
    }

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
            // Hata da olsa başkasının ne yaptığı görünsün.
            if (!formOpen) load()
        }
    }
}
