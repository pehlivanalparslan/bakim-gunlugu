package org.bakimgunlugu.app

import android.app.TimePickerDialog
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.LocalTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DoseEstimate
import org.bakimgunlugu.core.DoseSettings
import org.bakimgunlugu.core.NowAdvice
import org.bakimgunlugu.core.NowQuestion
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.formatTime
import org.bakimgunlugu.core.formatUnits
import org.bakimgunlugu.core.instantOf
import org.bakimgunlugu.core.parseNumber
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.trendText

private val ketoneOptions get() = listOf("none" to tr("Yok"), "present" to tr("Var"), "unknown" to tr("Ölçmedim"))
private val steps = listOf(0.05, 0.1, 0.5, 1.0)

/** "Bütün dozlar günlükte" onayı bu kadar sonra düşer. */
private const val CONFIRMED_FOR = 5 * 60_000L

/** Gösterilen rakamın dayandığı kayıtlar bu aralıkla yeniden sorulur; bundan geç gelen yanıtın rakamı gösterilmez. */
private const val CHECK_EVERY = 30_000L

/** Bunun üstünde keton sorulur. */
private const val ASK_KETONES = 250

/** Telefon uyuyunca delay da durur; geçen süre ayrıca saatten ölçülür ki uyanınca eski değer kalmasın. */
private suspend fun wait(millis: Long) {
    val since = SystemClock.elapsedRealtime()
    var waited = 0L
    while (waited < millis && SystemClock.elapsedRealtime() - since < millis) {
        delay(1_000)
        waited += 1_000
    }
}

/** Şu anki duruma göre öneri ve kişinin kendi ayarlarıyla doz hesabı. Hesap kaydedilmez, hiçbir cihaza gönderilmez. */
@Composable
internal fun NowScreen(model: DayViewModel, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf<DoseSettings?>(null) }
    var settingsKnown by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var estimating by remember { mutableStateOf(false) }
    /** Kayıtlardan çıkan, forma taşınan ama henüz kaydedilmemiş değerler. */
    var draft by remember { mutableStateOf<List<DoseEstimate.Draft>?>(null) }
    var advice by remember { mutableStateOf<NowAdvice?>(null) }
    /** Gösterilen öneri, girilen değerlerle yapılmış hesaptır. */
    var calculated by remember { mutableStateOf(false) }
    var carbs by remember { mutableStateOf("") }
    var complete by remember { mutableStateOf(false) }
    var ketones by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    /** Rakamın neden kalktığı; yeni hesap veya değişiklikte silinir. */
    var gone by remember { mutableStateOf<String?>(null) }
    /** Gösterilen yanıtın sorusu ve sorulduğu an; geçerlilik yanıtın gelişinden değil buradan sayılır. */
    var asked by remember { mutableStateOf(NowQuestion()) }
    var askedAt by remember { mutableStateOf(0L) }
    /** Her yanıtta artar; süre bununla yeniden başlar. */
    var answers by remember { mutableStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var calculating by remember { mutableStateOf(false) }

    fun show(answer: NowAdvice, question: NowQuestion, at: Long, dose: Boolean) {
        advice = answer
        calculated = dose
        asked = question
        askedAt = at
        answers++
        // Gizlenen yanıt saklanmaz ve gönderilmez. "Var" hesabı durdurduğu için kişi değiştirene kadar görünür kalır.
        if ((answer.glucose?.mgDl ?: 0) <= ASK_KETONES && ketones != "present") ketones = null
    }
    // Yalnız son sorunun yanıtı gösterilir.
    fun ask(question: NowQuestion, dose: Boolean) {
        job?.cancel()
        // Hesabın yanıtı beklenirken durum yenilendi; geç gelecek rakam gösterilmez.
        if (busy && calculating && !dose) gone = tr("Yanıt geç geldiği için doz rakamı gösterilmedi. Yeniden hesaplayın.")
        busy = true
        calculating = dose
        error = null
        calculated = false
        job = scope.launch {
            try {
                if (!settingsKnown) {
                    settings = model.request { it.doseSettings() }
                    settingsKnown = true
                }
                val before = advice?.activeDoses
                val at = SystemClock.elapsedRealtime()
                val answer = model.request { it.now(question) }
                val late = model.personal && dose && answer.dose != null && SystemClock.elapsedRealtime() - at >= CHECK_EVERY
                show(answer, question, at, dose && !late)
                if (late) gone = tr("Yanıt geç geldiği için doz rakamı gösterilmedi. Yeniden hesaplayın.")
                // Onay tek bir hesap içindir: hesaptan sonra doz verilmiş olabilir. Günlükteki dozlar değiştiyse de eskimiştir.
                if (dose || before != null && before != answer.activeDoses) complete = false
            } catch (e: DiaryException) {
                advice = null
                complete = false
                error = e.message
            }
            busy = false
        }
    }
    /** Girdi değişince eski sonuç ve bekleyen hesap kalkar; durumun kendiliğinden yenilenmesi sürer. */
    fun changed() {
        calculated = false
        error = null
        gone = null
        if (busy && calculating) {
            job?.cancel()
            busy = false
        }
    }
    LaunchedEffect(Unit) { ask(NowQuestion(), false) }
    // Ölçüm eskiyince rakam ekranda kalmaz. Örnek kipte saat ilerlemez.
    LaunchedEffect(answers, calculated) {
        val shown = advice ?: return@LaunchedEffect
        if (!model.personal) return@LaunchedEffect
        val dose = shown.dose
        val life = when {
            !calculated -> 60_000L
            dose == null -> 300_000L
            else -> Duration.between(instantOf(shown.now), instantOf(dose.validUntil)).toMillis().coerceAtLeast(1_000)
        }
        fun left() = life - (SystemClock.elapsedRealtime() - askedAt)
        // Gösterilen rakam başkasının girdiği kayıtla veya yeni ölçümle eskiyebilir. Yeni rakam gösterilmez, yalnız eskisi kalkar.
        var remaining = left()
        while (calculated && dose != null && remaining > CHECK_EVERY) {
            wait(CHECK_EVERY)
            remaining = minOf(remaining - CHECK_EVERY, left())
            if (remaining <= 0) break
            val at = SystemClock.elapsedRealtime()
            val again = try {
                model.request { it.now(asked) }
            } catch (e: DiaryException) {
                if (!calculated) return@LaunchedEffect
                advice = null
                calculated = false
                complete = false
                error = e.message
                return@LaunchedEffect
            }
            if (!calculated) return@LaunchedEffect
            if (again.dose != null && again.sameBasis(shown)) continue
            show(again, NowQuestion(), at, false)
            complete = false
            gone = tr("Şeker ölçümü veya günlükteki kayıtlar değişti, önceki rakam kaldırıldı. Yeniden hesaplayın.")
            return@LaunchedEffect
        }
        wait(remaining)
        ask(NowQuestion(), false)
    }
    LaunchedEffect(complete) {
        if (!complete) return@LaunchedEffect
        wait(CONFIRMED_FOR)
        complete = false
    }

    val ai = rememberAiComment(model) { diary, again -> diary.askAiNow(again) }
    LaunchedEffect(advice?.level, advice?.basis, advice?.rulesOnly) {
        ai.update(advice?.let { it.level to it.rulesOnly }, advice?.basis, advice?.rulesOnly == true)
    }

    if (editing) {
        SettingsForm(settings, draft, model, modifier, onClose = { editing = false; draft = null }) {
            settings = it
            editing = false
            draft = null
            ask(NowQuestion(), false)
        }
        return
    }
    if (estimating) {
        EstimateScreen(model, modifier, onClose = { estimating = false; ask(NowQuestion(), false) }, onChanged = { settings = it }) {
            draft = it
            estimating = false
            editing = true
        }
        return
    }
    BackHandler(onBack = model::closeAdvice)
    val current = advice
    val asksKetones = (current?.glucose?.mgDl ?: 0) > ASK_KETONES || ketones == "present"
    val ready = current != null && !current.low && settings != null
    FormPage(modifier, tr("Şimdi ne yapmalı?"), true, model::closeAdvice, actions = {
        Problem(error ?: gone)
        when {
            current == null && !busy -> MainButton(tr("Yeniden dene")) { ask(NowQuestion(), false) }
            ready -> MainButton(if (busy) tr("Hesaplanıyor…") else tr("Hesapla"), !busy) {
                val amount = parseNumber(carbs)
                if (carbs.isNotBlank() && amount == null) error = tr("Karbonhidratı sayı olarak yazın, örneğin 45. Yemeyecekseniz boş bırakın.")
                else {
                    gone = null
                    ask(NowQuestion(amount, complete, ketones.takeIf { asksKetones }), true)
                }
            }
        }
    }) {
        if (!model.personal) Small(tr("Örnek kip: değerler sentetiktir, gerçek karar için kullanmayın."))
        if (current == null) {
            if (busy) Text(tr("Yükleniyor…"), color = Tint.muted)
            return@FormPage
        }
        // Sonuç, düğmeye basınca görünsün diye en üsttedir.
        if (calculated) Result(current)
        State(current)
        AiPanel(ai, quiet = current.low)
        if (current.low) {
            RecheckCard()
            return@FormPage
        }
        if (settings == null) {
            Panel {
                Heading(tr("Doz hesabı"), style = Type.section)
                Text(tr("Karbonhidrat oranınızı, düzeltme faktörünüzü, hedefinizi ve insülin etki sürenizi bir kez girin. Uygulama bunları kendiliğinden doldurmaz."),
                    Modifier.padding(vertical = 10.dp))
                if (model.may("settings")) SecondButton(tr("Doz ayarlarımı gir")) { editing = true } else Small(tr("Bu ayarları değiştirme izniniz yok."))
            }
            if (model.may("history")) SecondButton(ESTIMATE) { estimating = true }
            return@FormPage
        }
        BigField(tr("Şimdi yiyeceğim karbonhidrat"), carbs, tr("gram"), Tint.meal, true, KeyboardType.Decimal, tr("Yemeyecekseniz boş bırakın; yalnız düzeltme hesaplanır.")) {
            carbs = it
            changed()
        }
        if (asksKetones) Labelled(tr("Keton")) {
            Choice(ketoneOptions, ketoneOptions.firstOrNull { it.first == ketones }, { it!!.second }) {
                ketones = it!!.first
                changed()
            }
        }
        Row(
            Modifier.fillMaxWidth().toggleable(complete, role = Role.Checkbox) {
                complete = it
                changed()
            }.heightIn(min = 48.dp),
            gap, Alignment.CenterVertically,
        ) {
            Checkbox(complete, onCheckedChange = null)
            Text(tr("Son {0} saatte verilen bütün hızlı etkili dozlar (kalem ve pompa) günlükte", formatNumber(settings!!.actionHours)), style = Type.label)
        }
        Small(tr("Her hesaptan önce yeniden işaretleyin."))
        if (model.may("history")) SecondButton(ESTIMATE) { estimating = true }
        if (model.may("settings")) SecondButton(tr("Doz ayarlarımı değiştir")) { editing = true }
    }
}

@Composable
private fun State(advice: NowAdvice) = Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(CardShape).background(Tint.surface).outlined(CardShape)) {
    val color = when (advice.level) {
        "VERY_LOW" -> Tint.rangeVeryLow
        "LOW", "FALLING" -> Tint.rangeLow
        "IN_RANGE" -> if (advice.rulesOnly) Tint.rangeLow else Tint.glucose
        "HIGH" -> Tint.rangeHigh
        "VERY_HIGH" -> Tint.rangeVeryHigh
        else -> Tint.muted
    }
    Box(Modifier.width(6.dp).fillMaxHeight().background(color))
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        advice.glucose?.let {
            val age = Duration.between(instantOf(it.at), instantOf(advice.now)).toMinutes()
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                // Güncel ölçüm yoksa son değer büyük yazılmaz ve yönü söylenmez.
                if (advice.level == "UNKNOWN") {
                    Text(tr("Güncel değil"), style = Type.compare)
                    Text(tr("Son: {0}, {1}", "${it.mgDl} mg/dL", formatTime(it.at)), style = Type.bodyStrong)
                    Small("${formatAge(age)}, ${it.source}")
                } else {
                    Text("${it.mgDl} mg/dL", style = Type.compare)
                    Small("${formatTime(it.at)}, ${formatAge(age)}, ${trendText(it.changePerMinute)}, ${it.source}")
                }
            }
        }
        Heading(advice.title, style = Type.section)
        Text(advice.action)
        Small(tr("Etkisi süren insülin: {0}", (advice.activeUnits?.let { tr("{0} (günlükteki kayıtlara göre)", formatUnits(it)) } ?: tr("bilinmiyor, belirsiz kayıt var"))))
    }
}

@Composable
private fun Result(advice: NowAdvice) {
    val dose = advice.dose
    if (dose == null) {
        Notice {
            NoticeText(tr("Doz rakamı verilmiyor"), strong = true)
            advice.noDose.forEach { NoticeText("• $it") }
        }
        return
    }
    Panel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Heading(tr("Ayarlarınıza göre hesap"), style = Type.section)
        Text(formatUnits(dose.units), Modifier.padding(vertical = 6.dp), style = Type.total)
        dose.steps.forEach { Text(it, Modifier.padding(bottom = 4.dp)) }
        advice.notes.forEach { Text("• $it", Modifier.padding(top = 6.dp), style = Type.label.copy(fontWeight = null)) }
        Small(tr("{0} saatine kadar geçerli. Karar sizin; hiçbir cihaza gönderilmez ve günlüğe yazılmaz. Dozu verdiyseniz kaydını ekleyin.", formatTime(dose.validUntil)),
            Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun Labelled(title: String, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, style = Type.label)
    content()
}

private data class PeriodDraft(val from: String?, val grams: String = "", val factor: String = "")

@Composable
private fun SettingsForm(saved: DoseSettings?, draft: List<DoseEstimate.Draft>?, model: DayViewModel, modifier: Modifier, onClose: () -> Unit, onSaved: (DoseSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val periods = remember {
        mutableStateListOf<PeriodDraft>().apply {
            addAll(saved?.periods?.map { PeriodDraft(it.from, formatNumber(it.gramsPerUnit), formatNumber(it.mgDlPerUnit)) }
                ?: draft?.map { PeriodDraft(it.from, it.gramsPerUnit?.let(::formatNumber).orEmpty(), it.mgDlPerUnit?.let(::formatNumber).orEmpty()) }
                ?: listOf(PeriodDraft("00:00")))
        }
    }
    var target by remember { mutableStateOf(saved?.targetMgDl?.toString().orEmpty()) }
    var hours by remember { mutableStateOf(saved?.actionHours?.let(::formatNumber).orEmpty()) }
    var max by remember { mutableStateOf(saved?.maxUnits?.let(::formatNumber).orEmpty()) }
    var step by remember { mutableStateOf(saved?.stepUnits) }
    var automatic by remember { mutableStateOf(saved?.automatic) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    /** Eksik değer varsa neden yazılır ve null döner. */
    fun read(): DoseSettings? {
        val rows = periods.map {
            DoseSettings.Period(
                it.from ?: return null.also { error = tr("Her dilimin başlangıç saatini seçin.") },
                parseNumber(it.grams) ?: return null.also { error = NUMBERS }, parseNumber(it.factor) ?: return null.also { error = NUMBERS },
            )
        }
        return DoseSettings(
            rows.sortedBy { it.from },
            target.trim().toIntOrNull() ?: return null.also { error = tr("Hedef şekeri tam sayı olarak yazın.") },
            parseNumber(hours) ?: return null.also { error = NUMBERS },
            step ?: return null.also { error = tr("Kaleminizin veya pompanızın doz adımını seçin.") },
            parseNumber(max) ?: return null.also { error = NUMBERS },
            automatic ?: return null.also { error = tr("Otomatik insülin veren bir sistem kullanıp kullanmadığınızı seçin.") },
        )
    }

    BackHandler { if (!busy) onClose() }
    FormPage(modifier, tr("Doz ayarlarım"), !busy, onClose, actions = {
        Problem(error)
        MainButton(if (busy) tr("Gönderiliyor…") else tr("Ayarları kaydet"), !busy) {
            error = null
            val next = read() ?: return@MainButton
            busy = true
            scope.launch {
                try {
                    model.request { it.saveDoseSettings(next) }
                    onSaved(next)
                } catch (e: DiaryException) {
                    error = e.message
                } finally {
                    busy = false
                }
            }
        }
    }) {
        Text(tr("Pompanızda, doz hesaplayıcınızda veya tedavi planınızda yazan kendi değerlerinizi girin. Rapordaki örüntüler, oranın hangi saatte gözden geçirileceğini gösterir."))
        if (draft != null) Notice { NoticeText(tr("Kayıtlarınızdan çıkan değerler dolduruldu; kaydetmeden kullanılmaz. Boş kalanları kendi planınızdan yazın.")) }
        periods.forEachIndexed { i, p ->
            Panel {
                Column(verticalArrangement = gap) {
                    Heading(p.from?.let { tr("{0} itibarıyla", it) } ?: tr("Yeni dilim"), style = Type.section)
                    if (i > 0) PickField(tr("Başlangıç saati"), p.from ?: tr("Saat seçin"), !busy, Modifier) {
                        val time = p.from?.let(LocalTime::parse) ?: LocalTime.NOON
                        TimePickerDialog(context, { _, hour, minute -> periods[i] = periods[i].copy(from = "%02d:%02d".format(hour, minute)) }, time.hour, time.minute, true).show()
                    }
                    Field(tr("1 ünite kaç g karbonhidratı karşılar?"), p.grams, !busy, KeyboardType.Decimal) { periods[i] = p.copy(grams = it) }
                    Field(tr("1 ünite şekeri kaç mg/dL düşürür?"), p.factor, !busy, KeyboardType.Decimal) { periods[i] = p.copy(factor = it) }
                    if (i > 0) SecondButton(tr("Dilimi kaldır"), !busy) { periods.removeAt(i) }
                }
            }
        }
        if (periods.size < 12) SecondButton(tr("Saat dilimi ekle"), !busy) { periods += PeriodDraft(null) }
        Field(tr("Hedef şeker (mg/dL)"), target, !busy, KeyboardType.Number) { target = it }
        Field(tr("İnsülinin etki süresi (saat)"), hours, !busy, KeyboardType.Decimal) { hours = it }
        Small(tr("En az 4 saat olabilir; kısa girilen süre etkisi süren insülini gizler ve dozların üst üste binmesine yol açar."))
        Field(tr("Tek seferde en yüksek doz (ünite)"), max, !busy, KeyboardType.Decimal) { max = it }
        Labelled(tr("Doz adımı (ünite)")) { Choice(steps, step, { formatNumber(it!!) }, enabled = !busy) { step = it } }
        Labelled(tr("İnsülini kendisi ayarlayan bir sistem (Loop, kapalı döngü) kullanıyor musunuz?")) {
            Choice(listOf(true, false), automatic, { if (it!!) tr("Evet") else tr("Hayır") }, enabled = !busy) { automatic = it }
            if (automatic == true) Small(tr("Bu durumda doz rakamı verilmez: sistemin verdiği ve kıstığı insülin burada tam bilinmez. Durum önerileri çalışır."))
        }
    }
}

private val ESTIMATE get() = tr("K/İ ve İDF'yi kayıtlardan hesapla")
private val NUMBERS get() = tr("Bütün değerleri sayı olarak yazın, örneğin 10 veya 4,5.")
