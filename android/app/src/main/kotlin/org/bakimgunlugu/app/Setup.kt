package org.bakimgunlugu.app

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.Instant
import org.bakimgunlugu.core.DeviceKind
import org.bakimgunlugu.core.KnownDevice
import org.bakimgunlugu.core.SetupLine
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.pumpLine
import org.bakimgunlugu.core.sensorLine
import org.bakimgunlugu.core.setupGaps
import org.bakimgunlugu.core.tr

/** İlk açılış rehberinin ve bilerek geçilen adımların bu telefonda saklanan durumu. */
object Setup {
    private fun saved(context: Context) = context.getSharedPreferences("setup", Context.MODE_PRIVATE)

    fun guideSeen(context: Context) = saved(context).getBoolean("guide-seen", false)
    fun sawGuide(context: Context) = saved(context).edit { putBoolean("guide-seen", true) }

    /** Kişi günlük kullanmayacağını söyledi; eksik diye hatırlatılmaz. */
    fun diarySkipped(context: Context) = saved(context).getBoolean("diary-skipped", false)
    fun skipDiary(context: Context, skip: Boolean) = saved(context).edit { putBoolean("diary-skipped", skip) }

    /** Dozların cihazı: seçilen [KnownDevice.id]. */
    fun pumpDevice(context: Context) = saved(context).getString("pump-device", null)
    fun choosePump(context: Context, id: String?) = saved(context).edit { putString("pump-device", id) }
}

internal fun LiveViewModel.sensorState(now: Instant) = sensorLine(login?.vendor, readings.lastOrNull(), loaded, error, now)
/** Dozların geldiği bağlantı: ayrı bağlanan pompa, yoksa insülini de veren sensör kaynağı. */
internal fun doses(live: LiveViewModel, pump: PumpViewModel): ConnectionViewModel? = pump.takeIf { it.login != null } ?: live.takeIf { it.readsInsulin }
internal fun pumpState(live: LiveViewModel, pump: PumpViewModel, device: String?, now: Instant) =
    doses(live, pump).let { pumpLine(it?.login?.vendor, it?.insulin, it?.insulinReadAt, it?.insulinError, now, usesPen(device)) }
internal fun usesPen(device: String?) = device == KnownDevice.PEN.id
internal val pumpTitle get() = tr("Pompa, Loop veya kalem")

internal val DayViewModel.line: SetupLine
    get() {
        val login = login ?: return SetupLine(SetupLine.State.MISSING, tr("Bağlı değil. Kayıt eklemek, raporlar ve bakım hatırlatmaları için gerekir."))
        return when (val now = state) {
            is DayState.SignedOut -> SetupLine(SetupLine.State.PROBLEM, tr("Oturum kapalı. Kayıtları görmek için giriş yapın."))
            is DayState.Failed -> SetupLine(SetupLine.State.PROBLEM, now.message)
            else -> SetupLine(SetupLine.State.WORKING, tr("Bağlı: {0}", login.address))
        }
    }

/** Bağlantının durumu: simge, ad ve ne olduğu. Renk tek başına anlam taşımaz. */
@Composable
internal fun SetupState(title: String, line: SetupLine) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, gap) {
    when (line.state) {
        SetupLine.State.WORKING -> Icon(Icons.check, tr("Hazır"), Modifier.size(24.dp), Tint.accent)
        SetupLine.State.PROBLEM -> Icon(Icons.warning, tr("Sorun var"), Modifier.size(24.dp), Tint.noticeText)
        SetupLine.State.MISSING -> Icon(Icons.circle, tr("Eksik"), Modifier.size(24.dp), Tint.muted)
    }
    Column(Modifier.weight(1f)) {
        Text(title, style = Type.bodyStrong)
        Small(line.text)
    }
}

/** Günlük bağlı değilken Günlük, Rapor ve Bakım sekmelerinde ne görüneceğini ve ne yapılacağını yazar. */
@Composable
internal fun NoDiary(title: String, about: String, connect: () -> Unit, openLive: () -> Unit) = Scaffold { insets ->
    Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).verticalScroll(rememberScrollState())) {
        TopBar(title)
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 24.dp), Arrangement.spacedBy(16.dp)) {
            Panel {
                Column(verticalArrangement = gap) {
                    Heading(tr("Günlük bağlı değil"), style = Type.question)
                    Text(about)
                    Text(tr("Kayıtlar bir günlük sunucusunda durur ve bu telefon henüz birine bağlı değil."), color = Tint.muted)
                    MainButton(tr("Kişisel günlüğe bağlan"), onClick = connect)
                    SecondButton(tr("Canlı şekere git"), onClick = openLive)
                }
            }
            Small(tr("Canlı şeker, kilit ekranı ve şeker uyarısı günlük olmadan da çalışır."), Modifier.padding(horizontal = 4.dp))
        }
    }
}

/** Canlı ekranda, kurulumda eksik veya bozuk kalanlar. */
@Composable
internal fun SetupGaps(diary: DayViewModel, openDevices: () -> Unit) {
    val context = LocalContext.current
    var blocked by remember { mutableStateOf(notificationsBlocked(context)) }
    LifecycleResumeEffect(Unit) {
        blocked = notificationsBlocked(context)
        onPauseOrDispose {}
    }
    val gaps = setupGaps(blocked, diary.line, Setup.diarySkipped(context))
    if (gaps.isNotEmpty()) LinkCard(tr("Kurulumda eksik var"), gaps.joinToString(" "), openDevices)
}

/** Cihaz seçilince verisinin buraya nasıl geleceği ve yapılacaklar. [connected], verinin şu an geldiği kaynaktır. */
@Composable
internal fun DeviceHelp(devices: List<KnownDevice>, connection: ConnectionViewModel, connected: Vendor?, id: String?, choose: (String) -> Unit) = Column(verticalArrangement = gap) {
    val device = devices.find { it.id == id }
    var open by remember { mutableStateOf(false) }
    Text(tr("Ne kullanıyorsunuz?"), style = Type.label)
    Box {
        ChoiceRow(tr("Cihaz"), device?.label ?: tr("Seçin"), true) { open = true }
        DropdownMenu(open, { open = false }, containerColor = Tint.surface) {
            devices.forEach {
                DropdownMenuItem({ Text(it.label) }, onClick = { open = false; choose(it.id) })
            }
        }
    }
    device?.note?.let { Small(it) }
    device?.routes?.forEach { route ->
        HorizontalDivider(color = Tint.line)
        Text(route.title, style = Type.bodyStrong)
        Text(route.arrives)
        if (route.untried) Small(tr("Bu yol gerçek bir hesapla henüz denenmedi."))
        route.steps.forEachIndexed { i, step -> Small("${i + 1}. $step") }
        route.vendor?.let { vendor ->
            if (vendor == connected) Small(tr("{0} zaten bağlı.", vendor.title))
            else SecondButton(tr("{0} ile bağlan", vendor.title)) { connection.openSignIn(vendor) }
        }
    }
}

/** Sensörün verisinin hangi hesaptan veya uygulamadan geleceği. */
@Composable
internal fun SensorHelp(live: LiveViewModel) {
    var id by rememberSaveable { mutableStateOf<String?>(null) }
    DeviceHelp(KnownDevice.entries.filter { it.kind == DeviceKind.SENSOR }, live, live.login?.vendor, id) { id = it }
}

/** Dozların cihazı; seçim telefonda saklanır. */
@Composable
internal fun rememberPumpDevice(): MutableState<String?> {
    val context = LocalContext.current
    return remember { mutableStateOf(Setup.pumpDevice(context)) }
}

/** Pompa, Loop veya kalem kullananın dozlarının günlüğe nasıl geleceği. */
@Composable
internal fun PumpHelp(live: LiveViewModel, pump: PumpViewModel, device: MutableState<String?>) = Column(verticalArrangement = gap) {
    val context = LocalContext.current
    DeviceHelp(KnownDevice.entries.filter { it.kind != DeviceKind.SENSOR }, pump, doses(live, pump)?.login?.vendor, device.value) {
        device.value = it
        Setup.choosePump(context, it)
    }
    Small(tr("Dozlar günlükte durur; yazmak için günlüğün bağlı olması gerekir. Kendiliğinden gelen dozu elle yazmayın; iki kez sayılabilir. Uygulama pompaya komut göndermez."))
}

/** Rehber ve cihazlar ekranı; açtıkları giriş formu kapanınca kaldıkları yere dönülür. */
@Composable
internal fun SetupPages(live: LiveViewModel, pump: PumpViewModel, diary: DayViewModel, page: @Composable (Modifier) -> Unit) = Scaffold { insets ->
    val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
    val states = rememberSaveableStateHolder()
    when {
        live.signingIn -> SourceSignIn(live, body)
        pump.signingIn -> SourceSignIn(pump, body)
        diary.connecting -> DiarySignIn(diary, body)
        else -> states.SaveableStateProvider("page") { page(body) }
    }
}

/** Sensör, pompa ve günlük: her birinin durumu ve tek düğmesi. [openDiary] günlük sekmesini açar; oturum kapalıysa giriş formu oradadır. */
@Composable
internal fun DevicesScreen(live: LiveViewModel, pump: PumpViewModel, diary: DayViewModel, openDiary: () -> Unit, modifier: Modifier, close: () -> Unit) = Followed(live) { now ->
    val context = LocalContext.current
    BackHandler(onBack = close)
    var sensorHelp by rememberSaveable { mutableStateOf(false) }
    val pumpDevice = rememberPumpDevice()
    var pumpHelp by rememberSaveable { mutableStateOf(false) }
    var remind by remember { mutableStateOf(!Setup.diarySkipped(context)) }
    Column(modifier) {
        TopBar(tr("Cihazlarım"), Icons.close, tr("Kapat"), onClose = close)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp), gap) {
            Device(live.login?.let { "${tr("Sensör")}: ${it.vendor.title}" } ?: tr("Sensör"), live.sensorState(now)) {
                SecondButton(if (live.login == null) tr("Sensörü bağla") else if (live.error?.needsSignIn == true) tr("Yeniden giriş yap") else tr("Sensörü değiştir")) { live.openSignIn() }
                TextButton({ sensorHelp = !sensorHelp }) { Text(if (sensorHelp) tr("Açıklamayı gizle") else tr("Sensörüm nasıl bağlanır?")) }
                if (sensorHelp) SensorHelp(live)
            }
            Device(pump.login?.let { "${tr("Pompa")}: ${it.vendor.title}" } ?: pumpTitle, pumpState(live, pump, pumpDevice.value, now)) {
                if (pump.login != null) SecondButton(if (pump.error?.needsSignIn == true) tr("Yeniden giriş yap") else tr("Pompayı değiştir veya bağlantıyı kes")) { pump.openSignIn() }
                SecondButton(if (pumpHelp) tr("Açıklamayı gizle") else tr("Nasıl bağlanır?")) { pumpHelp = !pumpHelp }
                if (pumpHelp) PumpHelp(live, pump, pumpDevice)
            }
            Device(tr("Günlük"), diary.line) {
                if (diary.personal) SecondButton(if (diary.state is DayState.SignedOut) tr("Giriş yap") else tr("Günlüğü aç"), onClick = openDiary)
                else {
                    SecondButton(tr("Kişisel günlüğe bağlan"), onClick = diary::openConnect)
                    Row(
                        Modifier.fillMaxWidth().toggleable(remind, role = Role.Switch) { remind = it; Setup.skipDiary(context, !it) }.heightIn(min = tall(48)),
                        gap, Alignment.CenterVertically,
                    ) {
                        Text(tr("Bağlanmadığını Canlı ekranında hatırlat"), Modifier.weight(1f))
                        Switch(remind, null)
                    }
                }
            }
            Heading(tr("Kilit ekranı ve bildirimler"), Modifier.padding(top = 8.dp), Type.section)
            LiveUpdatesCards(brief = true)
        }
    }
}

@Composable
private fun Device(title: String, line: SetupLine, action: @Composable () -> Unit) = Panel {
    Column(verticalArrangement = gap) {
        SetupState(title, line)
        action()
    }
}
