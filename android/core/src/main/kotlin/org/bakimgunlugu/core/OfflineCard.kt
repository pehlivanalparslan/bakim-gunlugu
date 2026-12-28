package org.bakimgunlugu.core

import java.time.Instant
import kotlinx.serialization.Serializable

/** Acil durum kartının telefondaki şifreli kopyası. Yalnız kartı içerir; belge, not ve ölçüm içermez. */
@Serializable
data class OfflineCard(val address: String, val syncedAt: String, val card: CardView, val person: String = "") {
    /** Kopya sınırsız açılmaz: yenilenmeyen kartta eski telefon veya plan kalabilir. */
    fun canOpen(now: Instant) = card.offlineUntil?.let { now < instantOf(it) } == true

    /** Plan internetsizken de dolabilir; sunucunun eski yanıtına güvenilmez. */
    fun status(now: Instant): String {
        val until = card.card?.validUntil ?: return "undated"
        return if (until < turkeyDay(now)) "expired" else if (card.status == "expired") "ok" else card.status
    }

    /** Telefonun saati geri alınmışsa süreler güvenilmezdir. */
    fun clockWrong(now: Instant) = now.plusSeconds(300) < instantOf(syncedAt)
}
