@file:OptIn(ExperimentalMaterial3Api::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.Asked
import org.bakimgunlugu.core.Command
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.notUnderstood
import org.bakimgunlugu.core.refusalText
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.understand

/** Sözler çevrilmez: komutlar şimdilik yalnız Türkçe anlaşılır. */
private fun examples() = listOf(
    tr("Kayıt") to "\"4 ünite insülin yaptım\", \"Yarım saat önce 45 gram karbonhidrat makarna yedim\", \"Şekerim 112\"",
    tr("Soru") to "\"Şekerim kaç?\", \"Bugün ne kadar insülin yaptım?\", \"Şimdi ne yapmalıyım?\"",
    tr("Diğer kayıtlar") to "\"Egzersiz ekle\", \"Keton ekle\", \"İlaç ekle\", \"Not ekle\"",
    tr("Gezinme") to "\"Raporu aç\", \"Bakımı aç\", \"Dünü göster\", \"Ayarları aç\"",
)

/** Alttan açılan pencere; Ayarlar ve Sesli komut kullanır. */
@Composable
internal fun BottomSheet(title: String, onClose: () -> Unit, content: @Composable () -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Tint.background, contentColor = Tint.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp), Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), gap, Alignment.CenterVertically) {
                SquareButton(Icons.close, tr("Kapat"), onClick = onClose)
                Heading(title)
            }
            content()
        }
    }

/**
 * Sesli veya yazılı komut. Hiçbir komut kendiliğinden kayıt oluşturmaz; kayıt formu açılır.
 * [onAsk] günlükten veya canlı kaynaktan yanıt getirir; [onCommand] komutu uygular, uygulayamazsa nedenini döndürür.
 */
@Composable
internal fun VoicePanel(onAsk: suspend (Asked) -> String, onCommand: (Command, String) -> String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var reply by remember { mutableStateOf<String?>(null) }
    var help by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Job?>(null) }
    fun say(answer: String) {
        reply = answer
        Talk.say(context, answer)
    }
    fun run(said: String) {
        asking?.cancel()
        text = said
        reply = null
        when (val command = understand(said)) {
            Command.Help -> help = true
            Command.Unknown -> { help = true; say(notUnderstood()) }
            is Command.Refused -> say(refusalText(command.why))
            is Command.Ask if command.what != Asked.NOW -> {
                reply = tr("Günlüğe bakılıyor…")
                asking = scope.launch { say(onAsk(command.what)) }
            }
            else -> onCommand(command, said)?.let(::say)
        }
    }
    val speech = rememberSpeech(::run)
    // Pencere mikrofon düğmesiyle açılır; ikinci bir dokunuş istenmez.
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(speech.state) {
        if (speech.state != SpeechState.READY || started) return@LaunchedEffect
        started = true
        speech.start()
    }
    DisposableEffect(Unit) { onDispose { Talk.quiet() } }

    if (Language.code != "tr") Notice { NoticeText(tr("Sesli komutlar şimdilik yalnız Türkçe anlaşılır.")) }
    when (speech.state) {
        SpeechState.CHECKING -> {}
        SpeechState.OFF -> Notice { NoticeText(tr("Bu telefon konuşmayı kendi içinde tanıyamıyor. Sesiniz başka bir şirkete gönderilmesin diye mikrofon kapalı. Komutu yazabilir veya klavyenizin mikrofonunu kullanabilirsiniz.")) }
        SpeechState.DOWNLOAD, SpeechState.DOWNLOADING -> Panel {
            Text(tr("Konuşmanız telefondan çıkmadan tanınsın diye Türkçe ses paketi bir kez indirilir."), Modifier.padding(bottom = 12.dp))
            val busy = speech.state == SpeechState.DOWNLOADING
            MainButton(if (busy) tr("İndiriliyor…") else tr("Ses paketini indir"), !busy, speech::download)
        }
        SpeechState.READY -> MainButton(tr("Konuş")) { reply = null; speech.start() }
        SpeechState.LISTENING -> {
            Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Icon(Icons.mic, null, Modifier.size(28.dp), Tint.accent)
                Text(tr("Dinleniyor…"), color = Tint.accent, style = Type.section)
            }
            if (speech.heard.isNotEmpty()) Text(speech.heard, style = Type.question)
            MainButton(tr("Dinlemeyi bitir"), onClick = speech::stop)
        }
    }
    Problem(speech.problem)
    Field(tr("Söylenen veya yazılan komut"), text, true, KeyboardType.Text, KeyboardCapitalization.Sentences) { text = it.take(200) }
    SecondButton(tr("Uygula"), text.isNotBlank() && speech.state != SpeechState.LISTENING) { run(text) }
    reply?.let { Panel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { Text(it, style = Type.section) } }
    if (help) Panel {
        Heading(tr("Neler söyleyebilirim?"), style = Type.section)
        examples().forEach { (title, list) ->
            Text(title, Modifier.padding(top = 12.dp), style = Type.label)
            Small(list)
        }
    } else SecondButton(tr("Neler söyleyebilirim?")) { help = true }
    Small(tr("Kayıt komutu yalnız formu doldurur; siz Kaydet'e basmadan hiçbir şey kaydedilmez."))
}

/** Formu veya yazı alanını sesle doldurur. Telefon konuşmayı kendi içinde tanıyamıyorsa görünmez. */
@Composable
internal fun Dictate(label: String, enabled: Boolean, onText: (String) -> Unit) {
    val speech = rememberSpeech(onText)
    val listening = speech.state == SpeechState.LISTENING
    if (!listening && speech.state != SpeechState.READY) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolButton(Icons.mic, if (listening) tr("Dinlemeyi bitir") else label, enabled, Modifier.fillMaxWidth()) { if (listening) speech.stop() else speech.start() }
        if (listening) Small(speech.heard.ifEmpty { tr("Dinleniyor…") }, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Problem(speech.problem)
    }
}

/** Uzun serbest yazı; yanındaki düğme söyleneni sona ekler. */
@Composable
internal fun NoteField(label: String, value: String, enabled: Boolean, max: Int, onChange: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Field(label, value, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { onChange(it.take(max)) }
    Dictate(tr("Sesle yaz"), enabled) { onChange(append(value, it, max)) }
}

/** Söyleneni yazının sonuna ekler. */
internal fun append(old: String, said: String, max: Int) = listOf(old.trim(), said).filter { it.isNotEmpty() }.joinToString(" ").take(max)

@Composable
internal fun ToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) = OutlinedButton(
    onClick, modifier.heightIn(min = tall(44)), enabled, ControlShape,
    ButtonDefaults.outlinedButtonColors(Tint.surface, Tint.text, Tint.surface, Tint.muted),
    border = androidx.compose.foundation.BorderStroke(1.dp, Tint.line), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
) {
    Icon(icon, null, Modifier.padding(end = 8.dp).size(20.dp))
    Text(label, style = Type.label)
}
