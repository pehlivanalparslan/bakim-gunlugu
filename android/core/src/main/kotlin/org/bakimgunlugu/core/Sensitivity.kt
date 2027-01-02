package org.bakimgunlugu.core

import kotlin.math.max
import kotlinx.serialization.Serializable

/** contract/openapi.yaml, Sensitivity. Hesap ve metinler sunucudadır; [blocked] doluysa hiçbir şey hesaplanmamıştır. */
@Serializable
data class Sensitivity(
    val from: String, val to: String, val blocked: String? = null, val records: Int, val hours: List<Group>, val periods: List<Group>,
    val links: List<Link>, val skipped: List<DoseEstimate.Skipped>, val notes: List<String>,
) {
    /** 1 ünitenin düşürdüğü şeker. Aralık yoksa nedeni [text] içindedir. */
    @Serializable
    data class Group(
        val title: String, val records: Int, val lows: Int, val lowMgDl: Int? = null, val highMgDl: Int? = null, val currentMgDl: Double? = null, val text: String,
    ) {
        val range get() = if (lowMgDl != null && highMgDl != null) tr("{0}–{1} mg/dL", lowMgDl, highMgDl) else null
    }

    /** Birlikte görülen değişim; neden bildirmez. */
    @Serializable
    data class Link(val title: String, val text: String, val groups: List<Group>)

    /** Bütün çubuklar aynı ölçekte çizilir ki karşılaştırılabilsin. */
    val scale get() = (hours + periods + links.flatMap { it.groups }).filter { it.range != null }
        .maxOfOrNull { max(it.highMgDl!!.toDouble(), it.currentMgDl ?: 0.0) }?.times(1.05) ?: 1.0
}
