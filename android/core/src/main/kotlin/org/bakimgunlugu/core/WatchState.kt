package org.bakimgunlugu.core

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Telefonun saate gönderdiği her şey. Kaynağın girişi ve şifresi telefondan çıkmaz; saat yalnız son ölçümü bilir. */
@Serializable
data class WatchState(val last: GlucoseReading? = null, val needsApp: Boolean = false, val person: String? = null, val language: String = "tr") {
    fun glance(now: Instant): Glance = if (needsApp) Glance.NeedsApp else Glance.ofReading(last, now)

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun of(saved: SavedSource?) = WatchState(
            saved?.last.takeIf { saved?.rejected == null }, saved == null || saved.rejected != null, saved?.person, Language.code,
        )

        /** Telefondaki ve saatteki sürümler farklı olabilir; okunamayan kayıt yok sayılır. */
        fun decode(text: String): WatchState? = try { json.decodeFromString(serializer(), text) } catch (e: IllegalArgumentException) { null }
    }
}
