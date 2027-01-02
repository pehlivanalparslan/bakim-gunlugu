package org.bakimgunlugu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Loop/Trio kurulum yardımcısı. Her çağrı yeni durumu döndürür. */
interface LoopSetupDiary {
    fun loopSetup(): LoopSetup
    fun saveLoopSetup(input: LoopSetupInput): LoopSetup
    /** Sonuçları GitHub'ın herkese açık sayfasından okur. */
    fun checkLoopSetup(): LoopSetup
    fun deleteLoopSetup()
}

@Serializable data class LoopApp(val code: String, val name: String, val about: String)
@Serializable data class LoopDevice(val name: String, val loop: String, val trio: String, val note: String)
@Serializable data class LoopDevices(val title: String, val items: List<LoopDevice>)
@Serializable data class LoopLink(val name: String, val url: String)

/** [status]: done, next, open, running veya failed. [by]: github veya self. */
@Serializable
data class LoopStep(
    val code: String, val title: String, val lines: List<String>, val links: List<LoopLink>, val status: String, val by: String? = null, val message: String? = null,
) {
    val statusText get() = when (status) {
        "done" -> if (by == "github") tr("Tamam, GitHub'da görüldü") else tr("Tamam, siz işaretlediniz")
        "next" -> tr("Sıradaki")
        "running" -> tr("Çalışıyor")
        "failed" -> tr("Düzeltilmeli")
        else -> null
    }
    /** Ekran açılınca yazıları görünen adım. */
    val needsLook get() = status == "next" || status == "failed" || status == "running"
}

@Serializable
data class LoopBuild(val builtOn: String, val expiresOn: String, val daysLeft: Long, val status: String, val by: String) {
    val urgent get() = status != "ok"
    val text get() = if (status == "expired") tr("Derlemenin süresi {0} günü doldu. Yeniden derleyip kurun.", formatDayMonth(expiresOn))
    else tr("Derleme {0} gününe kadar açılır, {1} gün kaldı.", formatDayMonth(expiresOn), daysLeft)
}

@Serializable data class LoopSetupInput(val accepted: Boolean, val app: String? = null, val github: String? = null, val done: List<String> = emptyList(), val builtOn: String? = null)

/** contract/openapi.yaml, LoopView. Metinler, adımlar ve süre kuralı sunucudadır. */
@Serializable
data class LoopSetup(
    val warnings: List<String>, val accepted: Boolean, val apps: List<LoopApp>, val devices: List<LoopDevices>, val app: String? = null, val github: String? = null,
    val done: List<String>, val steps: List<LoopStep>, val checkedAt: String? = null, val build: LoopBuild? = null, val builtOn: String? = null, val note: String,
) {
    val name get() = apps.firstOrNull { it.code == app }?.name
    val next get() = steps.firstOrNull { it.status == "failed" || it.status == "next" }
    val progress get() = tr("{0}/{1} adım tamam", steps.count { it.status == "done" }, steps.size)
    val input get() = LoopSetupInput(accepted, app, github, done, builtOn)

    /** Uygulama değişince yalnız ikisinde de ortak olan hesaplar işaretli kalır. */
    fun choosing(code: String) = input.copy(app = code, done = done.filter { it == "apple" || it == "github" }, builtOn = null)
    fun marking(code: String) = input.copy(done = if (code in done) done - code else done + code)
}

private val loopJson = Json { ignoreUnknownKeys = true }
fun parseLoopSetup(text: String): LoopSetup = loopJson.decodeFromString(LoopSetup.serializer(), text)
