@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.DexcomLogin
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Trend
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatClock
import org.bakimgunlugu.core.tr

@Composable
fun LiveScreen(model: LiveViewModel, export: GlucoseExport) {
    val login = model.login
    Scaffold { insets ->
        val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
        when {
            model.signingIn -> SourceSignIn(model, body)
            model.showInsulin -> InsulinHistory(model, body)
            login != null -> Live(model, login, export, body)
            else -> Column(body.verticalScroll(rememberScrollState())) {
                TopBar(tr("Canlı şeker"))
                Column(Modifier.padding(20.dp), gap) {
                    Heading(tr("Sensör bağlı değil"), style = Type.question)
                    Text(tr("Şeker değerini burada görmek için verinin geleceği kaynağı seçip bağlanın."), Modifier.padding(bottom = 12.dp))
                    MainButton(tr("Kaynak seç"), onClick = model::openSignIn)
                    LanguageSetting()
                }
            }
        }
    }
}

@Composable
private fun Live(model: LiveViewModel, login: SourceLogin, export: GlucoseExport, modifier: Modifier) {
    var now by remember { mutableStateOf(Instant.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, model.source, model.error?.needsSignIn == true) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.poll() }
    }
    // Ölçümün yaşı, yeni veri gelmese de ilerler.
    LaunchedEffect(lifecycle, model.readings) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = Instant.now()
                delay(15_000)
            }
        }
    }

    Column(modifier.verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 18.dp, top = 12.dp), gap, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Heading(tr("Canlı şeker"))
                // Hesap birden çok kişiyi takip edebilir; değerin kime ait olduğu hep görünür.
                login.person?.let { Small(it) }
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
        }
        if (model.readings.isNotEmpty()) LiveChart(model.readings, now, login.vendor.historyHours)
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 24.dp), Arrangement.spacedBy(14.dp)) {
            if (model.readsInsulin) InsulinSummary(model, login.vendor, now)
            LiveUpdatesCards()
            ExportCard(export)
            LinkCard(listOfNotNull(login.vendor.title, login.person).joinToString(" · "), tr("Kaynağı değiştir veya bağlantıyı kes"), model::openSignIn)
            Small(tr("Sensörün kendi alarmının yerine geçmez. Sensörün kendi uygulamasını ve takip uygulamasını açık tutun; tedavi kararı için oradaki değere bakın."),
                Modifier.padding(horizontal = 4.dp))
            LanguageSetting()
        }
    }
}

/** Rapor, kişisel günlükte saklanan ölçümlerden çıkar; kaynaklar yalnız son saatleri verir. */
@Composable
private fun ExportCard(export: GlucoseExport) = Panel {
    Row(
        Modifier.fillMaxWidth().toggleable(export.on, enabled = export.possible, role = Role.Switch) { export.turn(it) }.heightIn(min = 48.dp),
        gap, Alignment.CenterVertically,
    ) {
        Text(tr("Verileri kişisel günlüğe kaydet"), Modifier.weight(1f), style = Type.bodyStrong)
        Switch(export.on, null, enabled = export.possible)
    }
    Small(export.status)
    export.insulinProblem?.let { Small(it) }
}

@Composable
private fun SignOut(model: LiveViewModel) {
    var asking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    SecondButton(tr("Bağlantıyı kes"), enabled = !model.busy) { asking = true }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Bağlantı kesilsin mi?")) },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                failed = !model.signOut()
                if (!failed) model.closeSignIn()
            }) { Text(tr("Kes ve girişi sil")) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(tr("Vazgeç")) } },
    )
    if (failed) Problem(tr("Giriş bilgisi silinemedi. Yeniden deneyin."))
}

private val Trend.angle get() = when (this) {
    Trend.DOUBLE_UP, Trend.UP -> -90f
    Trend.SLIGHT_UP -> -45f
    Trend.FLAT -> 0f
    Trend.SLIGHT_DOWN -> 45f
    Trend.DOWN, Trend.DOUBLE_DOWN -> 90f
}

private fun staleText(last: GlucoseReading, now: Instant): String {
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

@Composable
private fun SourceSignIn(model: LiveViewModel, modifier: Modifier) {
    var vendor by rememberSaveable { mutableStateOf(model.login?.vendor ?: Vendor.DEXCOM) }
    var username by rememberSaveable { mutableStateOf("") }
    var region by rememberSaveable { mutableStateOf(DexcomRegion.OUTSIDE_US) }
    var site by rememberSaveable { mutableStateOf("") }
    // Şifre, ekranın kaydedilen durumuna yazılmaz; telefon döndürülürse yeniden girilir.
    var secret by remember { mutableStateOf("") }
    val enabled = !model.busy
    val account = username.trim()

    @Composable
    fun Input(label: String, value: String, keyboard: KeyboardType, hint: String? = null, onChange: (String) -> Unit) =
        Field(label, value, enabled, keyboard, hint = hint) { onChange(it); model.formChanged() }

    BackHandler(onBack = model::closeSignIn)
    val complete = if (vendor == Vendor.NIGHTSCOUT) site.isNotBlank() else account.isNotEmpty() && secret.isNotEmpty()
    FormPage(modifier, tr("Kaynağa bağlan"), enabled, model::closeSignIn, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Bağlanılıyor…") else tr("Bağlan"), enabled && complete) {
            when (vendor) {
                Vendor.DEXCOM -> model.connect(DexcomLogin(account, secret, region))
                Vendor.LIBRE -> model.connectLibre(account, secret)
                Vendor.NIGHTSCOUT -> model.connectNightscout(site, secret)
            }
        }
    }) {
        // Seçim, uzun formun altında kalıp gözden kaçmasın diye en üsttedir.
        if (model.people.isNotEmpty()) {
            Heading(tr("Kimin değeri gösterilsin?"), style = Type.section)
            model.people.forEach { person -> SecondButton(person.person, enabled) { model.connect(person) } }
        }
        Text(tr("Şeker değeri hangi sistemden gelsin?"), style = Type.section.copy(fontWeight = null))
        VendorList(vendor, enabled) {
            vendor = it
            // Bir kaynağın şifresi yanlışlıkla ötekine gönderilmesin.
            secret = ""
            model.formChanged()
        }
        when (vendor) {
            Vendor.DEXCOM -> {
                Input(tr("E-posta veya kullanıcı adı"), username, KeyboardType.Email, "ornek@eposta.com") { username = it }
                Input(tr("Dexcom şifresi"), secret, KeyboardType.Password) { secret = it }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("Bölge"), style = Type.label)
                    Choice(DexcomRegion.entries, region, { it.title }, enabled = enabled) { region = it; model.formChanged() }
                }
            }
            Vendor.LIBRE -> {
                Input(tr("LibreLinkUp e-postası"), username, KeyboardType.Email, "ornek@eposta.com") { username = it }
                Input(tr("LibreLinkUp şifresi"), secret, KeyboardType.Password) { secret = it }
            }
            Vendor.NIGHTSCOUT -> {
                Input(tr("Site adresi"), site, KeyboardType.Uri, "https://") { site = it }
                Input(tr("Erişim anahtarı (gerekiyorsa)"), secret, KeyboardType.Password) { secret = it }
            }
        }
        Small(vendor.loginNote)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.lock, null, Modifier.size(18.dp), Tint.muted)
            Small(tr("Giriş bilgisi yalnız bu telefonda, şifrelenmiş olarak saklanır ve yalnız seçtiğiniz kaynağa gönderilir."))
        }
        model.login?.let {
            HorizontalDivider(color = Tint.line)
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(tr("Bağlı: {0}", it.vendor.title), style = Type.bodyStrong)
                Small(tr("Hesap: {0}", it.account))
            }
            SignOut(model)
        }
    }
}

@Composable
private fun VendorList(selected: Vendor, enabled: Boolean, onSelect: (Vendor) -> Unit) =
    Column(Modifier.fillMaxWidth().clip(CardShape).background(Tint.surface).selectableGroup()) {
        Vendor.entries.forEachIndexed { i, vendor ->
            val on = vendor == selected
            if (i > 0) HorizontalDivider(color = Tint.line)
            Row(
                Modifier.fillMaxWidth().background(if (on) Tint.accentSoft else Tint.surface)
                    .selectable(on, enabled, Role.RadioButton) { onSelect(vendor) }.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(26.dp).clip(CircleShape).background(if (on) Tint.accent else Color.Transparent)
                        .border(2.dp, if (on) Tint.accent else Tint.muted, CircleShape), Alignment.Center,
                ) { if (on) Icon(Icons.check, null, Modifier.size(16.dp), Tint.onAccent) }
                Column {
                    Text(vendor.title, style = Type.bodyStrong)
                    Small(vendor.via)
                }
            }
        }
    }
