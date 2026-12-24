package org.bakimgunlugu.core

import kotlinx.serialization.Serializable

/** "23:30" gibi, alışılmış uyku ve uyanma saati. */
@Serializable data class SleepHours(val sleepAt: String, val wakeAt: String)
@Serializable data class SleepGroup(val code: String, val title: String, val measuredMinutes: Int, val averageMgDl: Int? = null, val belowPercent: Double? = null, val inRangePercent: Double? = null, val abovePercent: Double? = null) {
    val text get() = if (averageMgDl == null || belowPercent == null || inRangePercent == null || abovePercent == null) "Ölçüm yok"
        else "Hedefte ${formatPercent(inRangePercent)}, altında ${formatPercent(belowPercent)}, üstünde ${formatPercent(abovePercent)}"
    val about get() = averageMgDl?.let { "Ortalama $it mg/dL, ${formatDuration(measuredMinutes)} ölçüm" }
}
/** [recordId] yalnız elle yazılan uykuda vardır. */
@Serializable data class Sleep(val recordId: String? = null, val start: String, val end: String, val measuredMinutes: Int, val lowestMgDl: Int? = null, val lowMinutes: Int) {
    val title get() = "${formatDateTime(start)} – ${formatTime(end)}"
    val text get() = if (lowestMgDl == null) "Bu uykuda ölçüm yok"
        else "En düşük $lowestMgDl mg/dL" + if (lowMinutes > 0) ", ${formatDuration(lowMinutes)} 70 altında" else ""
}

/** contract/openapi.yaml, SleepReport. */
@Serializable
data class SleepReport(val days: Int, val from: String, val to: String, val now: String, val target: Target, val usual: SleepHours? = null, val groups: List<SleepGroup>, val sleeps: List<Sleep>, val notes: List<String>)

@Serializable data class SummarySection(val title: String, val lines: List<String>)

/** contract/openapi.yaml, VisitSummary. Seçilmeyen soru ve not sunucudan gelmez. */
@Serializable
data class VisitSummary(val days: Int, val from: String, val to: String, val now: String, val name: String? = null, val questions: List<String>, val sections: List<SummarySection>) {
    /** Kişinin kendi seçtiği uygulamayla paylaşacağı düz metin. */
    val shareText get() = buildString {
        appendLine("Randevu özeti: ${formatFieldDate(from)} – ${formatFieldDate(to)}")
        name?.let(::appendLine)
        if (questions.isNotEmpty()) appendLine("\nSorularım").also { questions.forEachIndexed { i, q -> appendLine("${i + 1}. $q") } }
        sections.forEach { section -> appendLine("\n${section.title}"); section.lines.forEach { appendLine("• $it") } }
        append("\nKayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir.")
    }
}
