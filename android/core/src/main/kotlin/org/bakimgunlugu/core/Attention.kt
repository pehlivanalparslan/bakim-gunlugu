package org.bakimgunlugu.core

import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Şekeri izleyen kişilerin birbirine haberi. Şeker verildiği anlamına gelmez, kimsenin uyarısını susturmaz.
// iOS'taki karşılığı: Attention.swift.

@Serializable
enum class AttentionKind {
    @SerialName("handling") HANDLING,
    @SerialName("help") HELP;

    val label get() = if (this == HANDLING) tr("Ben ilgileniyorum") else tr("Bakabilir misiniz?")
}

@Serializable
data class AttentionInput(val kind: AttentionKind)

@Serializable
data class AttentionView(val now: String, val signal: Signal? = null) {
    /** Yalnız en son haber vardır; [until] dolunca sunucu vermez. */
    @Serializable
    data class Signal(val id: String, val kind: AttentionKind, val person: String, val mine: Boolean, val at: String, val until: String)
}

val AttentionView.Signal.title get() = when {
    mine && kind == AttentionKind.HANDLING -> tr("İlgilendiğinizi haber verdiniz")
    mine -> tr("Yardım istediniz")
    kind == AttentionKind.HANDLING -> tr("{0} ilgileniyor", person)
    else -> tr("{0} bakmanızı istiyor", person)
}

val AttentionView.Signal.detail get() = if (kind == AttentionKind.HANDLING) tr("Saat {0}. Şeker verildiği anlamına gelmez; şekeri izlemeyi sürdürün.", formatClock(instantOf(at)))
else tr("Saat {0}. Bakabilecekseniz \"Ben ilgileniyorum\" deyin.", formatClock(instantOf(at)))

/** Başkasının, bu telefonda henüz gösterilmemiş haberi. */
fun AttentionView.news(seen: String?, now: Instant): AttentionView.Signal? = signal?.takeIf { !it.mine && it.id != seen && now < instantOf(it.until) }
