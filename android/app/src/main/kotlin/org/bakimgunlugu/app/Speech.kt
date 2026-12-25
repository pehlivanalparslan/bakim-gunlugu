package org.bakimgunlugu.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.tr

internal enum class SpeechState { CHECKING, OFF, DOWNLOAD, DOWNLOADING, READY, LISTENING }

/** Telefonun içindeki konuşma tanıma. Testler sahtesini verir. */
internal interface Ears {
    fun check(onState: (SpeechState) -> Unit)
    fun download(onState: (SpeechState) -> Unit)
    /** Sonuçta [onEnd] bir kez çağrılır: anlaşılan söz veya hata. */
    fun listen(onPartial: (String) -> Unit, onEnd: (text: String?, problem: String?) -> Unit)
    fun stop()
    fun close()
}

/** Yalnız cihazda tanıma kullanılır; ses hiçbir sunucuya gitmez. Android 12 öncesinde bu garanti edilemediği için mikrofon kapalıdır. */
internal val LocalEars = staticCompositionLocalOf<(Context) -> Ears?> {
    { context -> if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) DeviceEars(context) else null }
}

private fun speechTag() = if (Language.code == "en") "en-US" else "tr-TR"

@RequiresApi(31)
private class DeviceEars(private val context: Context) : Ears {
    private val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    private val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechTag()).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

    override fun check(onState: (SpeechState) -> Unit) {
        // Android 12'de dil önceden sorulamaz; desteklenmiyorsa dinleme hata verir.
        if (Build.VERSION.SDK_INT < 33) return onState(SpeechState.READY)
        recognizer.checkRecognitionSupport(request, context.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) {
                fun List<String>.known() = any { it.startsWith(Language.code, ignoreCase = true) }
                onState(
                    when {
                        support.installedOnDeviceLanguages.known() -> SpeechState.READY
                        support.pendingOnDeviceLanguages.known() -> SpeechState.DOWNLOADING
                        support.supportedOnDeviceLanguages.known() -> SpeechState.DOWNLOAD
                        else -> SpeechState.OFF
                    },
                )
            }
            override fun onError(error: Int) = onState(SpeechState.READY)
        })
    }

    override fun download(onState: (SpeechState) -> Unit) {
        if (Build.VERSION.SDK_INT >= 34) recognizer.triggerModelDownload(request, context.mainExecutor, object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) {}
            override fun onSuccess() = onState(SpeechState.READY)
            override fun onScheduled() {}
            override fun onError(error: Int) = onState(SpeechState.DOWNLOAD)
        }) else if (Build.VERSION.SDK_INT >= 33) recognizer.triggerModelDownload(request)
    }

    override fun listen(onPartial: (String) -> Unit, onEnd: (String?, String?) -> Unit) {
        recognizer.setRecognitionListener(object : RecognitionListener {
            private fun Bundle?.text() = this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.ifEmpty { null }
            override fun onPartialResults(partial: Bundle?) { partial.text()?.let(onPartial) }
            override fun onResults(results: Bundle?) = results.text().let { onEnd(it, if (it == null) tr("Ses duyulmadı. Yeniden deneyin.") else null) }
            override fun onError(error: Int) = onEnd(null, problem(error))
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        recognizer.startListening(request)
    }

    private fun problem(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> tr("Ses duyulmadı. Yeniden deneyin.")
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> microphoneRefused()
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> tr("Telefonda bu dilin konuşma paketi yok. Komutu yazabilirsiniz.")
        else -> tr("Ses tanınamadı. Yeniden deneyin veya yazın.")
    }

    override fun stop() = recognizer.stopListening()
    override fun close() = recognizer.destroy()
}

private fun microphoneRefused() = tr("Mikrofon izni verilmedi. Telefonun uygulama ayarlarından izin verin veya yazın.")

/** Ekrandaki dinleme durumu. */
internal class Speech(private val ears: Ears?, private val permitted: () -> Boolean, private val askPermission: () -> Unit, private val onText: (String) -> Unit) {
    var state by mutableStateOf(if (ears == null) SpeechState.OFF else SpeechState.CHECKING)
        private set
    var heard by mutableStateOf("")
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    private var turn = 0

    init { ears?.check { if (state != SpeechState.LISTENING) state = it } }

    fun download() {
        problem = null
        state = SpeechState.DOWNLOADING
        ears?.download {
            state = it
            if (it == SpeechState.DOWNLOAD) problem = tr("Ses paketi indirilemedi. Yeniden deneyin veya yazın.")
        }
    }

    fun start() {
        if (state != SpeechState.READY) return
        if (permitted()) listen() else askPermission()
    }

    fun answered(granted: Boolean) = if (granted) listen() else problem = microphoneRefused()

    private fun listen() {
        val mine = ++turn
        Talk.quiet()
        heard = ""
        problem = null
        state = SpeechState.LISTENING
        ears?.listen({ if (mine == turn) heard = it }) { text, failure ->
            if (mine != turn) return@listen
            turn++
            state = SpeechState.READY
            problem = failure
            if (text != null) onText(text)
        }
    }

    fun stop() { ears?.stop() }
    fun close() {
        turn++
        ears?.close()
    }
}

@Composable
internal fun rememberSpeech(onText: (String) -> Unit): Speech {
    val context = LocalContext.current
    val makeEars = LocalEars.current
    val latest by rememberUpdatedState(onText)
    var waiting by remember { mutableStateOf<Speech?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { waiting?.answered(it) }
    val speech = remember {
        Speech(
            makeEars(context), { context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
            { permission.launch(Manifest.permission.RECORD_AUDIO) }, { latest(it) },
        )
    }
    DisposableEffect(speech) {
        waiting = speech
        onDispose { speech.close() }
    }
    return speech
}

/** Yanıtı seslendirir. Yalnız telefona inmiş ses kullanılır; çevrimiçi sesler metni dışarı gönderir. */
internal object Talk {
    private var engine: TextToSpeech? = null
    private var waiting: String? = null
    private var language: String? = null
    /** Ses henüz aranırken null. */
    var ready by mutableStateOf<Boolean?>(null)
        private set

    fun prepare(context: Context) {
        if (engine != null && language == Language.code) return
        // Dil değiştiyse yanıt yeni dilin sesiyle okunur.
        engine?.shutdown()
        ready = null
        language = Language.code
        engine = TextToSpeech(context.applicationContext) { status ->
            val voice = if (status != TextToSpeech.SUCCESS) null else runCatching { engine?.voices }.getOrNull()?.firstOrNull {
                it.locale.language == language && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }
            ready = voice != null
            if (voice != null) {
                engine?.voice = voice
                waiting?.let(::speak)
            }
            waiting = null
        }
    }

    /** Ekran okuyucu açıksa aynı metni o okur; iki ses üst üste binmesin. */
    fun say(context: Context, text: String) {
        if (!Ease.now.speak || context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true) return
        prepare(context)
        when (ready) {
            true -> speak(text)
            null -> waiting = text
            false -> {}
        }
    }

    private fun speak(text: String) { engine?.speak(text.replace(" mg/dL", ""), TextToSpeech.QUEUE_FLUSH, null, "yanit") }

    fun quiet() {
        waiting = null
        engine?.stop()
    }
}
