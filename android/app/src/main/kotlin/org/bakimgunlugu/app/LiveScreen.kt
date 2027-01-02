package org.bakimgunlugu.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.Forecast
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.LiveFact
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Trend
import org.bakimgunlugu.core.chartHours
import org.bakimgunlugu.core.chosenForecast
import org.bakimgunlugu.core.tr

/** Canlı ekranın üst bölümünde günlükten gelenler: günün toplamları, tek dokunuşluk kayıt ve öneri. */
class DiaryLink internal constructor(internal val facts: (Instant) -> List<LiveFact> = { emptyList() }, internal val add: ((Adding?) -> Unit)? = null, internal val ask: (() -> Unit)? = null,
    /** Günlükteki kayıtlardan hesaplanan tahmin. */
    internal val forecast: Forecast? = null)

@Composable
fun LiveScreen(
    model: LiveViewModel, export: GlucoseExport, pump: PumpViewModel, attention: AttentionViewModel? = null,
    openDevices: () -> Unit = {}, connectDiary: () -> Unit = {}, gaps: @Composable () -> Unit = {}, link: DiaryLink = DiaryLink(),
) {
    val login = model.login
    Scaffold { insets ->
        val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
        when {
            model.signingIn -> SourceSignIn(model, body)
            pump.signingIn -> SourceSignIn(pump, body)
            pump.showInsulin -> InsulinHistory(pump, body)
            model.showInsulin -> InsulinHistory(model, body)
            login != null -> Followed(model) { now -> if (model.showNight) NightScreen(model, now, Modifier.fillMaxSize()) else Live(model, login, now, export, pump, attention, openDevices, connectDiary, gaps, link, body) }
            else -> Column(body.verticalScroll(rememberScrollState())) {
                TopBar(tr("Canlı şeker"))
                Column(Modifier.padding(20.dp), gap) {
                    Heading(tr("Sensör bağlı değil"), style = Type.question)
                    Text(tr("Şeker değerini burada ve kilit ekranında görmek için sensörünüzün markasını seçip giriş yapın. Hangi hesabın gerektiği sonraki ekranda yazar."), Modifier.padding(bottom = 12.dp))
                    MainButton(tr("Sensörü bağla")) { model.openSignIn() }
                    PumpSection(pump, export, Instant.now())
                    SecondButton(tr("Cihazlarım"), onClick = openDevices)
                }
            }
        }
    }
}

/** Ekran açıkken geçen dakikayı ekrana bildirir. */
@Composable
internal fun Followed(model: LiveViewModel, content: @Composable (Instant) -> Unit) {
    var now by remember { mutableStateOf(Instant.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Ölçümün yaşı, yeni veri gelmese de ilerler.
    LaunchedEffect(lifecycle, model.readings) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = Instant.now()
                delay(15_000)
            }
        }
    }
    content(now)
}

@Composable
private fun Live(
    model: LiveViewModel, login: SourceLogin, now: Instant, export: GlucoseExport, pump: PumpViewModel, attention: AttentionViewModel?,
    openDevices: () -> Unit, connectDiary: () -> Unit, gaps: @Composable () -> Unit, link: DiaryLink, modifier: Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        LiveHero(LiveInfo(
            listOfNotNull(login.vendor.title, model.person).joinToString(" · "), model.readings, link.facts(now),
            when {
                model.loaded -> tr("Son {0} saatte ölçüm yok. {1}", login.vendor.historyHours, login.vendor.emptyNote)
                model.error == null -> tr("Yükleniyor…")
                else -> tr("Veri yok")
            },
            now, link.add, link.ask, { model.refreshNow(); pump.refreshNow() },
        ))
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 20.dp), Arrangement.spacedBy(20.dp)) {
            model.error?.let { error ->
                Notice {
                    NoticeText(error.text(login.vendor))
                    if (error.needsSignIn) TextButton(onClick = { model.openSignIn() }) { Text(tr("Yeniden giriş yap"), color = Tint.noticeText) }
                }
            }
            gaps()
        }
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) { SecondButton(tr("Gece ekranı")) { model.showNight = true } }
        if (model.readings.isNotEmpty()) {
            val (on, turn) = rememberForecastChoice()
            val forecast = if (on) chosenForecast(model.readings, now, model.loop, link.forecast) else null
            LiveChart(model.history, now, chartHours(model.history, login.vendor.historyHours, now), forecast = forecast)
            ForecastNote(forecast, turn)
        }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 24.dp), Arrangement.spacedBy(14.dp)) {
            attention?.let { AttentionCard(it) }
            if (model.readsLoop) LoopCard(model, login.vendor, now)
            if (model.readsInsulin && pump.login == null) InsulinSummary(model, login.vendor, now)
            PumpSection(pump, export, now)
            LiveUpdatesCards()
            ExportCard(export, pump.login == null, connectDiary)
            LinkCard(listOfNotNull(login.vendor.title, model.person).joinToString(" · "), tr("Kaynağı değiştir veya bağlantıyı kes")) { model.openSignIn() }
            LinkCard(tr("Cihazlarım"), tr("Sensör, pompa ve günlük: durumu ve bağlantısı"), openDevices)
            Small(tr("Sensörün kendi alarmının yerine geçmez. Sensörün kendi uygulamasını ve takip uygulamasını açık tutun; tedavi kararı için oradaki değere bakın."),
                Modifier.padding(horizontal = 4.dp))
        }
    }
}

/** Rapor, kişisel günlükte saklanan ölçümlerden çıkar; kaynaklar yalnız son saatleri verir. */
@Composable
private fun ExportCard(export: GlucoseExport, insulin: Boolean, connectDiary: () -> Unit) = Panel {
    ToggleRow(tr("Verileri kişisel günlüğe kaydet"), export.on, export.possible, export::turn)
    Small(export.status)
    if (!export.connected) Column(Modifier.padding(top = 12.dp)) { SecondButton(tr("Kişisel günlüğe bağlan"), onClick = connectDiary) }
    if (insulin) export.insulinProblem?.let { Small(it) }
}

@Composable
internal fun ToggleRow(label: String, on: Boolean, enabled: Boolean, turn: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = turn).heightIn(min = 48.dp),
    gap, Alignment.CenterVertically,
) {
    Text(label, Modifier.weight(1f), style = Type.bodyStrong)
    Switch(on, null, enabled = enabled)
}

internal val Trend.angle get() = when (this) {
    Trend.DOUBLE_UP, Trend.UP -> -90f
    Trend.SLIGHT_UP -> -45f
    Trend.FLAT -> 0f
    Trend.SLIGHT_DOWN -> 45f
    Trend.DOWN, Trend.DOUBLE_DOWN -> 90f
}

internal fun staleText(last: GlucoseReading, now: Instant): String {
    if (last.time > now) return tr("Ölçümün saati telefonun saatinden ileride. Telefonun saat ayarını kontrol edin; şu anki değer için sensörün kendi uygulamasına bakın.")
    val age = last.ageMinutes(now)
    return tr("{0} yeni ölçüm gelmedi. Şu anki değer için sensörün kendi uygulamasına bakın.", (if (age < 60) tr("{0} dakikadır", age) else tr("{0} saattir", age / 60)))
}
