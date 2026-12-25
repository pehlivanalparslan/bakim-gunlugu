package org.bakimgunlugu.core

import java.time.Instant
import java.util.UUID
import kotlinx.serialization.Serializable

/** contract/openapi.yaml, CareTask. Durumlar, yapılabilecek işler ve metinler sunucudan gelir. */
@Serializable
data class CareTask(
    val id: String, val version: Int, val kind: String, val title: String, val note: String? = null, val dueAt: String? = null, val plannedUnits: Double? = null,
    val createdBy: String, val audience: List<String>, val status: String, val statusText: String, val late: Boolean = false, val closed: Boolean = false,
    val stages: List<TaskStage>, val actions: List<String> = emptyList(), val candidates: List<DoseCandidate> = emptyList(), val history: List<HistoryLine> = emptyList(),
) {
    fun can(action: String) = action in actions
    val taken get() = status == "taken"
    /** Yeni bildirim öncekinin yerine geçer; nedeni istenir ve ilki geçmişte kalır. */
    val correcting get() = closed && status != "cancelled" || status == "review"
}

@Serializable data class TaskStage(val code: String, val name: String, val state: String, val text: String)
@Serializable data class DoseCandidate(val eventId: String, val at: String, val units: Double, val source: String, val device: Boolean)
@Serializable data class TaskPerson(val id: String, val name: String)
@Serializable data class TasksView(val now: String, val people: List<TaskPerson>, val tasks: List<CareTask>)
@Serializable data class TaskInput(val kind: String, val title: String, val audience: List<String>, val note: String? = null, val dueAt: String? = null, val plannedUnits: Double? = null)

/** [version] ekrandaki görevin sürümüdür; arada başkası davrandıysa sunucu kabul etmez. */
@Serializable
data class TaskAction(
    val action: String, val version: Int, val outcome: String? = null, val units: Double? = null, val givenAt: String? = null, val note: String? = null,
    val reason: String? = null, val eventId: String? = null, val replace: Boolean? = null, val separate: Boolean? = null,
)

enum class TaskKind(val wireName: String, private val titleKey: String) {
    INSULIN("insulin", trKey("İnsülin")), LONG_INSULIN("longInsulin", trKey("Uzun etkili insülin")), GLUCOSE("glucose", trKey("Şeker")), MEAL("meal", trKey("Öğün")), OTHER("other", trKey("Diğer"));

    val title get() = trOf(titleKey)
    val isInsulin get() = this == INSULIN || this == LONG_INSULIN

    companion object {
        /** Formun ilk seçimi; uzun etkili, insülin seçilince ayrıca sorulur. */
        val main = entries - LONG_INSULIN
    }
}
enum class Outcome(val wireName: String, private val titleKey: String) {
    DONE("done", trKey("Yapıldı")), PARTIAL("partial", trKey("Kısmen")), NOT_DONE("notDone", trKey("Yapılmadı"));

    val title get() = trOf(titleKey)
}
fun taskKind(wireName: String) = TaskKind.entries.firstOrNull { it.wireName == wireName } ?: TaskKind.OTHER

private fun units(text: String): Double? = if (text.isBlank()) null else
    parseNumber(text) ?: throw InvalidEntry(tr("Miktarı sayı olarak yazın, örneğin 2,5. Bilmiyorsanız boş bırakın."))
private fun text(value: String) = value.trim().ifEmpty { null }

/** Yeni görev formu. [id] form açılınca bir kez üretilir: yinelenen kaydetme ikinci görev oluşturmaz. */
data class TaskDraft(
    val id: String, val audience: List<String>, val date: String, val kind: TaskKind = TaskKind.INSULIN, val title: String = "", val units: String = "",
    val time: String? = null, val note: String = "",
) {
    fun toInput() = TaskInput(kind.wireName, text(title) ?: throw InvalidEntry(tr("Ne yapılacağını yazın.")), audience, text(note),
        time?.let { "${date}T$it:00+03:00" }, if (kind.isInsulin) units(units) else null)

    companion object {
        fun new(view: TasksView, now: Instant) = TaskDraft(UUID.randomUUID().toString(), view.people.map { it.id }, turkeyDay(now))
    }
}

/** Sonuç bildirimi. Bilinmeyen miktar boş gönderilir; sıfır sayılmaz. */
data class ReportDraft(
    val task: CareTask, val date: String, val time: String, val outcome: Outcome? = null, val units: String = "", val note: String = "", val reason: String = "",
) {
    fun toAction(): TaskAction {
        val outcome = outcome ?: throw InvalidEntry(tr("Sonucu seçin."))
        if (task.correcting && reason.isBlank()) throw InvalidEntry(tr("Neden düzelttiğinizi yazın."))
        val given = outcome != Outcome.NOT_DONE
        return TaskAction("report", task.version, outcome.wireName, if (given && taskKind(task.kind).isInsulin) units(units) else null,
            if (given) "${date}T$time:00+03:00" else null, text(note), if (task.correcting) text(reason) else null)
    }

    companion object {
        fun new(task: CareTask, now: Instant) = ReportDraft(task, turkeyDay(now), formatTime(now.toString()))
    }
}

/**
 * Aynı işlem yeniden gönderilirse aynı kimliği verir; yanıt kaybolduysa sunucu ikinci işlem oluşturmaz.
 * İşlem veya görevin sürümü değişince kimlik de değişir.
 */
class RequestIds {
    private var last: Pair<Any, String>? = null
    fun of(taskId: String, action: TaskAction): String {
        val key = taskId to action
        last?.let { if (it.first == key) return it.second }
        return UUID.randomUUID().toString().also { last = key to it }
    }
}
