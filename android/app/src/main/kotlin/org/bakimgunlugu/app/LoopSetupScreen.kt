package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.LoopSetup
import org.bakimgunlugu.core.LoopSetupInput
import org.bakimgunlugu.core.LoopStep
import org.bakimgunlugu.core.formatDateTime
import org.bakimgunlugu.core.formatFieldDate
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.turkeyDay

/** Loop veya Trio'yu kişinin kendi hesaplarıyla kurmasına eşlik eder; derlemez, imzalamaz, anahtar istemez. Yalnız günlük sahibine açıktır. */
class LoopSetupViewModel(val day: DayViewModel, private val clock: () -> Instant = Instant::now) : ViewModel() {
    var opened by mutableStateOf(false)
        private set
    private var loaded by mutableStateOf<Pair<String?, LoopSetup>?>(null)
    /** Başka günlükten okunan durum gösterilmez. */
    val view get() = loaded?.takeIf { it.first == day.who }?.second
    var message by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    val today get() = turkeyDay(clock())

    fun open() { opened = true }
    fun leave() { opened = false; message = null }

    fun load() = ask({ it.loopSetup() })
    fun save(input: LoopSetupInput) = ask({ it.saveLoopSetup(input) })
    fun check(github: String) {
        val input = view?.input ?: return
        ask({ it.saveLoopSetup(input.copy(github = github.trim())) }, { it.checkLoopSetup() })
    }
    fun delete() = ask({ it.deleteLoopSetup(); it.loopSetup() })

    /** Adımlardan biri düşerse önceki yanıt ekranda kalır. */
    private fun ask(vararg steps: (Diary) -> LoopSetup) {
        if (busy) return
        busy = true
        message = null
        val source = day.who
        viewModelScope.launch {
            try {
                for (step in steps) loaded = source to day.requestFor(source, step)
            } catch (e: DiaryException) {
                if (e.problem == DiaryProblem.OTHER) message = e.message
            } finally {
                busy = false
            }
        }
    }
}

/** Bakım sekmesindeki giriş kartı; bitiş günü yaklaşınca Yapılacaklar'da da yazar. */
@Composable
internal fun LoopSetupCard(model: LoopSetupViewModel) =
    LinkCard(tr("Loop veya Trio kurulumu"), tr("Uyumlu bir pompanız ve iPhone'unuz varsa Loop veya Trio'yu kendi Apple ve GitHub hesabınızla, Mac olmadan adım adım kurun."), model::open)

@Composable
internal fun LoopSetupScreen(model: LoopSetupViewModel, modifier: Modifier) {
    BackHandler(onBack = model::leave)
    LaunchedEffect(model.day.who) { model.load() }
    val view = model.view
    Column(modifier.imePadding().verticalScroll(rememberScrollState())) {
        TopBar(tr("Loop veya Trio kurulumu"), onClose = model::leave)
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 24.dp), gap) {
            when {
                view == null -> {
                    if (model.message == null) Text(tr("Yükleniyor…"), Modifier.padding(8.dp), color = Tint.muted)
                    else {
                        Notice {
                            NoticeText(tr("Kurulum adımları alınamadı."), strong = true)
                            NoticeText(model.message.orEmpty())
                        }
                        SecondButton(tr("Yeniden dene"), onClick = model::load)
                    }
                }
                !view.accepted -> Consent(model, view)
                else -> Guide(model, view)
            }
        }
    }
}

@Composable
private fun Consent(model: LoopSetupViewModel, view: LoopSetup) {
    var read by rememberSaveable { mutableStateOf(false) }
    Panel {
        Heading(tr("Başlamadan önce"), style = Type.section)
        Bullets(view.warnings)
        Tick(tr("Okudum. Kurulumun ve kullanımın sorumluluğu bende."), read, !model.busy) { read = it }
    }
    Problem(model.message)
    MainButton(tr("Devam et"), read && !model.busy) { model.save(LoopSetupInput(accepted = true)) }
}

@Composable
private fun Guide(model: LoopSetupViewModel, view: LoopSetup) {
    Panel {
        Column(verticalArrangement = gap) {
            Heading(tr("Hangisini kuracaksınız?"), style = Type.section)
            Choice(view.apps.map { it.code }, view.app, { code -> view.apps.first { it.code == code }.name }, enabled = !model.busy) { if (it != view.app) model.save(view.choosing(it!!)) }
            view.apps.forEach { Small("${it.name}: ${it.about}") }
        }
    }
    Problem(model.message)
    view.build?.let { if (it.urgent) Notice { NoticeText(it.text) } else Small(it.text, Modifier.padding(horizontal = 8.dp)) }
    Panel {
        Fold(tr("Uyumlu pompa ve sensörler"), null, view.app == null) {
            view.devices.forEach { group ->
                Heading(group.title, style = Type.label)
                group.items.forEach { device ->
                    Column {
                        Text(device.name, style = Type.bodyStrong)
                        Text("Loop: ${device.loop} · Trio: ${device.trio}")
                        Small(device.note)
                    }
                }
            }
        }
        HorizontalDivider(color = Tint.line)
        Fold(tr("Uyarılar"), null, false) { Bullets(view.warnings) }
    }
    view.name?.let { name ->
        GitHubCheck(model, view)
        Panel {
            Heading(tr("{0} kurulum adımları", name), style = Type.section)
            Small(view.progress)
            view.steps.forEachIndexed { index, step ->
                if (index > 0) HorizontalDivider(color = Tint.line)
                // Durum değişince sıradaki adım açılır.
                Fold("${index + 1}. ${step.title}", step.statusText, step.needsLook, step.code + step.status) { Step(model, view, step) }
            }
        }
    }
    Small(view.note, Modifier.padding(horizontal = 8.dp))
    Forget(model)
}

@Composable
private fun GitHubCheck(model: LoopSetupViewModel, view: LoopSetup) {
    var github by rememberSaveable(view.app) { mutableStateOf(view.github.orEmpty()) }
    Panel {
        Column(verticalArrangement = gap) {
            Heading(tr("Sonuçları GitHub'dan denetle"), style = Type.section)
            Field(tr("GitHub adınız"), github, !model.busy, KeyboardType.Ascii) { github = it }
            Small(tr("Yalnız hesabınızın herkese açık adını yazın; şifre, anahtar veya jeton yazmayın. Çalışmaların sonucu herkese açık sayfadan okunur."))
            MainButton(if (model.busy) tr("Bekleyin…") else tr("Denetle"), !model.busy && github.isNotBlank()) { model.check(github) }
            view.checkedAt?.let { Small(tr("Son denetim: {0}", formatDateTime(it))) }
        }
    }
}

@Composable
private fun Step(model: LoopSetupViewModel, view: LoopSetup, step: LoopStep) {
    Problem(step.message)
    Bullets(step.lines)
    step.links.forEach { link -> TextButton(opener(link.url)) { Text(link.name, style = Type.label) } }
    if (step.code == "build") {
        val context = LocalContext.current
        PickField(tr("Derleme günü (denetim kullanmıyorsanız)"), view.builtOn?.let(::formatFieldDate) ?: tr("Gün seçin"), !model.busy, Modifier.fillMaxWidth()) {
            pickDate(context, view.builtOn ?: model.today) { model.save(view.input.copy(builtOn = it)) }
        }
        Small(tr("Süre bu günden 90 gün sonra dolar; 30, 7 ve 1 gün kala hatırlatılır."))
        if (view.builtOn != null) SecondButton(tr("Günü sil"), !model.busy) { model.save(view.input.copy(builtOn = null)) }
    }
    // GitHub'da görülen sonuç elle değiştirilmez.
    if (step.by != "github") Tick(tr("Bu adımı tamamladım"), step.code in view.done, !model.busy) { model.save(view.marking(step.code)) }
}

@Composable
private fun Bullets(lines: List<String>) = Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
    lines.forEach { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text("•"); Text(it) } }
}

/** Başlığına dokununca açılan bölüm. [key] değişince ilk durumuna döner. */
@Composable
private fun Fold(title: String, status: String?, start: Boolean, key: String = title, content: @Composable () -> Unit) {
    var open by rememberSaveable(key) { mutableStateOf(start) }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { if (open) collapse { open = false; true } else expand { open = true; true } }.heightIn(min = 56.dp).padding(vertical = 8.dp),
            gap, Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.bodyStrong)
                status?.let { Small(it) }
            }
            Text(if (open) "−" else "+", color = Tint.muted, style = Type.section)
        }
        if (open) Column(Modifier.padding(bottom = 12.dp), gap) { content() }
    }
}

@Composable
private fun Forget(model: LoopSetupViewModel) {
    var asking by remember { mutableStateOf(false) }
    SecondButton(tr("Kurulum kaydını sil"), !model.busy) { asking = true }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Kurulum kaydını sil")) },
        text = { Text(tr("İşaretleriniz ve GitHub adınız bu günlükten silinir, süre hatırlatması durur. Telefondaki Loop veya Trio'ya dokunulmaz.")) },
        confirmButton = { TextButton({ asking = false; model.delete() }) { Text(tr("Evet, sil")) } },
        dismissButton = { TextButton({ asking = false }) { Text(tr("Hayır, kalsın")) } },
    )
}
