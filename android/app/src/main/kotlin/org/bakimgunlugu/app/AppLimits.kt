package org.bakimgunlugu.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import org.bakimgunlugu.core.GlucoseLimits

/** Kişinin günlükte belirlediği aralık. Canlı ekran günlük açılmadan da aynı aralıkla çizer. */
object AppLimits {
    var current by mutableStateOf(GlucoseLimits.GENERAL)
        private set

    private fun store(context: Context) = CredentialStore(File(context.applicationContext.noBackupFilesDir, "limits"), GlucoseLimits.serializer())

    fun restore(context: Context) { current = store(context).load() ?: GlucoseLimits.GENERAL }

    /** Kaydedilemezse bu açılışta yine doğru aralık kullanılır; sonraki günlük yanıtı yeniden dener. */
    fun save(context: Context, limits: GlucoseLimits) {
        if (limits == current) return
        current = limits
        runCatching { store(context).save(limits) }
    }
}
