package org.bakimgunlugu.core

import kotlinx.serialization.Serializable

/** [service] none ise sunucuda yapay zeka bağlı değildir. [consent]: açmadan önce gösterilen bilgi. */
@Serializable
data class AiView(val service: String, val on: Boolean, val mayChange: Boolean, val consent: List<String> = emptyList())

@Serializable
data class AiChoice(val on: Boolean)

/** [by] "ai" değilse yorum yoktur, nedeni [note] içindedir. [basis]: [NowAdvice.basis] ile aynı değilse yorum eskimiştir. */
@Serializable
data class AiAnswer(
    val by: String, val test: Boolean = false, val note: String? = null, val summary: String? = null,
    val points: List<String> = emptyList(), val proposals: List<Proposal> = emptyList(), val basis: String? = null,
    /** Aynı durum için yeniden sormak sonuç verebilir. */
    val retry: Boolean = false,
) {
    /** Kişi seçip uygulamadıkça ayar değişmez. */
    @Serializable
    data class Proposal(val id: String, val from: Double, val to: Double, val reason: String)
}
