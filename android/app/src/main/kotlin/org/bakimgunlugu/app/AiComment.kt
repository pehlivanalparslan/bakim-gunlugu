package org.bakimgunlugu.app

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.AiAnswer
import org.bakimgunlugu.core.AiView
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.tr

/** İsteğe bağlı yapay zeka yorumu. Ekranın kendi sonucu bunu beklemez. */
internal class AiComment(private val model: DayViewModel, private val scope: CoroutineScope, private val question: (Diary, Boolean) -> AiAnswer) {
    var view by mutableStateOf<AiView?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var latest by mutableStateOf<AiAnswer?>(null)
    private var about by mutableStateOf<Any?>(null)
    private var state by mutableStateOf<Any?>(null)
    private var basis by mutableStateOf<String?>(null)
    private var never by mutableStateOf(false)
    private var asked = false
    /** Her sorudan önce çağrılır. */
    var asking: () -> Unit = {}
    private var job: Job? = null

    /** Ölçüm veya kayıtlar yorumdan sonra değişti. */
    val stale get() = latest?.let { about != state || it.basis != null && it.basis != basis } == true
    val answer get() = latest.takeUnless { stale }
    val again get() = view?.on == true && !busy && !never && (stale || answer?.let { it.by == "ai" || it.retry } == true)

    /** Eski sunucuda bu adres yoktur; bölüm görünmez, ekran bugünkü gibi çalışır. */
    suspend fun load() {
        view = try { model.request { it.ai() } } catch (_: DiaryException) { null }
        askOnce()
    }

    /** [never]: bu durumda yapay zekaya sorulmaz. [state]: yorumun ait olduğu durum; henüz yoksa null. Değişince yorum kalkar, ücretli olduğu için kendiliğinden yeniden istenmez. */
    fun update(state: Any?, basis: String?, never: Boolean = false) {
        this.never = never
        this.state = state
        this.basis = basis
        askOnce()
    }

    private fun askOnce() {
        if (view?.on == true && state != null && !asked) ask()
    }

    /** [again]: aynı kayıtlar için saklanan yorum yerine yenisi istenir. */
    fun ask(again: Boolean = false) {
        asking()
        asked = true
        busy = true
        latest = null
        val now = state
        job?.cancel()
        job = scope.launch {
            val answer = try {
                model.request { question(it, again) }
            } catch (_: DiaryException) {
                AiAnswer("rules", note = tr("Yapay zekaya ulaşılamadı. Ekrandaki sonuç uygulamanın kendi hesabıdır."), basis = basis, retry = true)
            }
            about = now
            latest = answer
            busy = false
        }
    }

    fun turn(on: Boolean) {
        error = null
        scope.launch {
            try {
                view = model.request { it.saveAi(on) }
                job?.cancel()
                busy = false
                latest = null
                asked = false
                askOnce()
            } catch (e: DiaryException) {
                error = e.message
            }
        }
    }
}

@Composable
internal fun rememberAiComment(model: DayViewModel, question: (Diary, Boolean) -> AiAnswer): AiComment {
    val scope = rememberCoroutineScope()
    val comment = remember { AiComment(model, scope, question) }
    LaunchedEffect(Unit) { comment.load() }
    return comment
}

/** [quiet]: düşük şekerde açma önerisi gösterilmez. */
@Composable
internal fun AiPanel(ai: AiComment, quiet: Boolean = false) {
    val view = ai.view ?: return
    if (view.service == "none" || !view.on && (quiet || !view.mayChange)) return
    var open by remember(view.on) { mutableStateOf(false) }
    val answer = ai.answer
    Panel {
        Column(verticalArrangement = gap) {
            Heading(tr("Yapay zeka yorumu"), style = Type.section)
            if (view.on) Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, gap) {
                if (ai.busy) Text(tr("Yapay zeka yorumluyor… Ekrandaki sonuç bunu beklemez."))
                if (ai.stale) Text(tr("Ölçüm veya kayıtlar değiştiği için önceki yorum kaldırıldı."))
                if (answer?.by == "ai") {
                    if (answer.test) Notice { NoticeText(tr("Test verisi: bu yorum uydurmadır, kayıtlarınıza bakılmadı.")) }
                    Text(answer.summary.orEmpty())
                    answer.points.forEach { Text("• $it") }
                    Small(tr("Bunu yapay zeka yazdı ve yanılabilir. Bu bölümün dışındaki sonuçlar uygulamanın kendi hesabıdır."))
                } else answer?.note?.let { Text(it) }
            }
            ai.error?.let { Notice { NoticeText(it) } }
            if (ai.again) SecondButton(tr("Yeniden yorumla")) { ai.ask(again = true) }
            if (view.mayChange) {
                val title = if (view.on) tr("Ne gönderiliyor, nasıl kapatılır?") else tr("Yapay zeka yorumu ekle (isteğe bağlı)")
                SecondButton(if (open) tr("Gizle: {0}", title) else title) { open = !open }
                if (open) {
                    view.consent.forEach { Text("• $it") }
                    SecondButton(if (view.on) tr("Yapay zekayı kapat") else tr("Kabul ediyorum, aç")) { ai.turn(!view.on) }
                }
            }
        }
    }
}
