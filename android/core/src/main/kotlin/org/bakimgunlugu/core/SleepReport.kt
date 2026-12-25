package org.bakimgunlugu.core

import kotlinx.serialization.Serializable

/** "23:30" gibi, alışılmış uyku ve uyanma saati. */
@Serializable data class SleepHours(val sleepAt: String, val wakeAt: String)
@Serializable data class SleepGroup(val code: String, val title: String, val measuredMinutes: Int, val averageMgDl: Int? = null, val belowPercent: Double? = null, val inRangePercent: Double? = null, val abovePercent: Double? = null) {
    val text get() = if (averageMgDl == null || belowPercent == null || inRangePercent == null || abovePercent == null) tr("Ölçüm yok")
        else tr("Hedefte {0}, altında {1}, üstünde {2}", formatPercent(inRangePercent), formatPercent(belowPercent), formatPercent(abovePercent))
    val about get() = averageMgDl?.let { tr("Ortalama {0} mg/dL, {1} ölçüm", it, formatDuration(measuredMinutes)) }
}
/** [recordId] yalnız elle yazılan uykuda vardır. */
@Serializable data class Sleep(val recordId: String? = null, val start: String, val end: String, val measuredMinutes: Int, val lowestMgDl: Int? = null, val lowMinutes: Int) {
    val title get() = "${formatDateTime(start)} – ${formatTime(end)}"
    val text get() = if (lowestMgDl == null) tr("Bu uykuda ölçüm yok")
        else tr("En düşük {0} mg/dL", lowestMgDl) + if (lowMinutes > 0) tr(", {0} 70 altında", formatDuration(lowMinutes)) else ""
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
        appendLine(tr("Randevu özeti: {0} – {1}", formatFieldDate(from), formatFieldDate(to)))
        name?.let(::appendLine)
        if (questions.isNotEmpty()) appendLine(tr("\nSorularım")).also { questions.forEachIndexed { i, q -> appendLine("${i + 1}. $q") } }
        sections.forEach { section -> appendLine("\n${section.title}"); section.lines.forEach { appendLine("• $it") } }
        append(tr("\nKayıtlardan kendiliğinden hazırlandı; tıbbi değerlendirme değildir."))
    }
}
