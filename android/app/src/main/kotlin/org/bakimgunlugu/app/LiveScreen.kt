@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Trend
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

@Composable
fun LiveScreen(
    model: LiveViewModel, export: GlucoseExport, attention: AttentionViewModel? = null,
    openDevices: () -> Unit = {}, connectDiary: () -> Unit = {}, gaps: @Composable () -> Unit = {},
) {
    val login = model.login
    Scaffold { insets ->
        val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
        when {
            model.signingIn -> SourceSignIn(model, body)
            model.showInsulin -> InsulinHistory(model, body)
            login != null -> Followed(model) { now -> if (model.showNight) NightScreen(model, now, Modifier.fillMaxSize()) else Live(model, login, now, export, attention, openDevices, connectDiary, gaps, body) }
            else -> Column(body.verticalScroll(rememberScrollState())) {
                TopBar(tr("Canlı şeker"))
                Column(Modifier.padding(20.dp), gap) {
                    Heading(tr("Sensör bağlı değil"), style = Type.question)
                    Text(tr("Şeker değerini burada ve kilit ekranında görmek için sensörünüzün markasını seçip giriş yapın. Hangi hesabın gerektiği sonraki ekranda yazar."), Modifier.padding(bottom = 12.dp))
                    MainButton(tr("Kaynak seç"), onClick = model::openSignIn)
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
    model: LiveViewModel, login: SourceLogin, now: Instant, export: GlucoseExport, attention: AttentionViewModel?,
    openDevices: () -> Unit, connectDiary: () -> Unit, gaps: @Composable () -> Unit, modifier: Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 18.dp, top = 12.dp), gap, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Heading(tr("Canlı şeker"))
                // Hesap birden çok kişiyi takip edebilir; değerin kime ait olduğu hep görünür.
                model.person?.let { Small(it) }
            }
            SquareButton(Icons.refresh, tr("Yenile"), onClick = model::refreshNow)
        }
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 28.dp), Arrangement.spacedBy(20.dp)) {
            Latest(model, login, now)
            model.error?.let { error ->
                Notice {
                    NoticeText(error.text(login.vendor))
                    if (error.needsSignIn) TextButton(onClick = model::openSignIn) { Text(tr("Yeniden giriş yap"), color = Tint.noticeText) }
                }
            }
            gaps()
        }
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) { SecondButton(tr("Gece ekranı")) { model.showNight = true } }
        if (model.readings.isNotEmpty()) LiveChart(model.readings, now, login.vendor.historyHours)
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 24.dp), Arrangement.spacedBy(14.dp)) {
            attention?.let { AttentionCard(it) }
            if (model.readsLoop) LoopCard(model, login.vendor, now)
            if (model.readsInsulin) InsulinSummary(model, login.vendor, now)
            LiveUpdatesCards()
            ExportCard(export, connectDiary)
            LinkCard(listOfNotNull(login.vendor.title, model.person).joinToString(" · "), tr("Kaynağı değiştir veya bağlantıyı kes"), model::openSignIn)
            LinkCard(tr("Cihazlarım"), tr("Sensör, pompa ve günlük: durumu ve bağlantısı"), openDevices)
            Small(tr("Sensörün kendi alarmının yerine geçmez. Sensörün kendi uygulamasını ve takip uygulamasını açık tutun; tedavi kararı için oradaki değere bakın."),
                Modifier.padding(horizontal = 4.dp))
        }
    }
}

/** Rapor, kişisel günlükte saklanan ölçümlerden çıkar; kaynaklar yalnız son saatleri verir. */
@Composable
private fun ExportCard(export: GlucoseExport, connectDiary: () -> Unit) = Panel {
    Row(
        Modifier.fillMaxWidth().toggleable(export.on, enabled = export.possible, role = Role.Switch) { export.turn(it) }.heightIn(min = 48.dp),
        gap, Alignment.CenterVertically,
    ) {
        Text(tr("Verileri kişisel günlüğe kaydet"), Modifier.weight(1f), style = Type.bodyStrong)
        Switch(export.on, null, enabled = export.possible)
    }
    Small(export.status)
    if (!export.connected) Column(Modifier.padding(top = 12.dp)) { SecondButton(tr("Kişisel günlüğe bağlan"), onClick = connectDiary) }
    export.insulinProblem?.let { Small(it) }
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

@Composable
private fun Latest(model: LiveViewModel, login: SourceLogin, now: Instant) {
    val vendor = login.vendor
    val last = model.readings.lastOrNull()
    if (last == null) {
        Text(
            when {
                model.loaded -> tr("Son {0} saatte ölçüm yok. {1}", vendor.historyHours, vendor.emptyNote)
                model.error == null -> tr("Yükleniyor…")
                else -> tr("Veri yok")
            },
            style = Type.section,
        )
        return
    }
    val stale = last.isStale(now)
    val age = last.ageMinutes(now)
    Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), itemVerticalAlignment = Alignment.Bottom) {
            // Büyük yazı ayarında değer ekrana sığacak kadar küçülür, kesilmez.
            val style = if (stale) Type.liveStale else Type.live
            Text(last.shortText, color = if (stale) Tint.muted else Tint.text, style = style, maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 32.sp, maxFontSize = style.fontSize, stepSize = 2.sp))
            // Eski ölçümün yönü bugünkü gidişi göstermez.
            val trend = last.trend.takeIf { !stale }
            Column(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
                trend?.let {
                    Box(Modifier.size(52.dp).clip(CircleShape).background(Tint.accent), Alignment.Center) {
                        val fast = it == Trend.DOUBLE_UP || it == Trend.DOUBLE_DOWN
                        Icon(if (fast) Icons.rightDouble else Icons.right, null, Modifier.size(28.dp).rotate(it.angle), Tint.onAccent)
                    }
                }
                Text(listOfNotNull(last.rangeText, trend?.spoken).joinToString(", "), color = Tint.muted, style = Type.section.copy(fontWeight = null))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            // Her nokta 5 dakikadır; süre geçtikçe boşalır. Aynı bilgi yanında yazar.
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val full = if (stale) 0 else (3 - (age / 5).toInt()).coerceAtLeast(1)
                val color = if (stale) Tint.muted else Tint.glucose
                repeat(3) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(if (it < full) color else Color.Transparent).border(2.dp, color, CircleShape))
                }
            }
            Text(if (stale) tr("Güncel değil") else formatAge(age), style = Type.bodyStrong)
            Text(if (stale) "${formatClock(last.time)} · ${formatAge(age)}" else tr("Ölçüm {0}", formatClock(last.time)), color = Tint.muted)
        }
    }
    if (stale) Notice { NoticeText(staleText(last, now)) }
}
