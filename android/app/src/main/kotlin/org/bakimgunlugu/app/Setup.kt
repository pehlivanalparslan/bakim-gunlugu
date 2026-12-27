package org.bakimgunlugu.app

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import org.bakimgunlugu.core.SetupLine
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
}

internal fun LiveViewModel.sensorState(now: Instant) = sensorLine(login?.vendor, readings.lastOrNull(), loaded, error, now)
internal fun LiveViewModel.pumpState(now: Instant) = pumpLine(login?.vendor.takeIf { readsInsulin }, insulinReadAt, insulinError, now)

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

/** Pompa, Loop veya kalem kullananın dozlarının günlüğe nasıl geleceği. Yalnız bugün çalışan yolları yazar. */
@Composable
internal fun PumpHelp(live: LiveViewModel) = Column(verticalArrangement = gap) {
    var kind by rememberSaveable { mutableStateOf("pump") }
    Text(tr("Ne kullanıyorsunuz?"), style = Type.label)
    Choice(listOf("pump", "loop", "pen"), kind, { if (it == "pump") tr("Pompa") else if (it == "loop") tr("Loop") else tr("Kalem") }) { kind = it }
    Text(
        when (kind) {
            "pump" -> tr("Pompanın verisi Nightscout sitenize gidiyorsa dozlar oradan kendiliğinden gelir. Gitmiyorsa dozları \"+\" düğmesinden İnsülin'i seçerek yazın.")
            "loop" -> tr("Loop, Trio, iAPS ve AndroidAPS dozlarını Nightscout'a yazabilir. Kullandığınız uygulamanın ayarlarında Nightscout'u açın, sonra burada kaynak olarak Nightscout'u seçin.")
            else -> tr("Kalemle yapılan dozu \"+\" düğmesinden İnsülin'i seçerek yazın.")
        },
    )
    if (kind != "pen") {
        if (live.readsInsulin) Small(tr("Nightscout zaten bağlı."))
        else {
            if (live.login != null) Small(tr("Şimdilik tek kaynak seçilebilir: Nightscout'u seçerseniz şeker de oradan okunur."))
            SecondButton(tr("Nightscout'u bağla"), onClick = live::openSignIn)
        }
    }
    Small(tr("Dozlar günlükte durur; yazmak için günlüğün bağlı olması gerekir. Kendiliğinden gelen dozu elle yazmayın; iki kez sayılabilir. Uygulama pompaya komut göndermez."))
}

/** Rehber ve cihazlar ekranı; açtıkları giriş formu kapanınca kaldıkları yere dönülür. */
@Composable
internal fun SetupPages(live: LiveViewModel, diary: DayViewModel, page: @Composable (Modifier) -> Unit) = Scaffold { insets ->
    val body = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
    val states = rememberSaveableStateHolder()
    when {
        live.signingIn -> SourceSignIn(live, body)
        diary.connecting -> DiarySignIn(diary, body)
        else -> states.SaveableStateProvider("page") { page(body) }
    }
}

/** Sensör, pompa ve günlük: her birinin durumu ve tek düğmesi. [openDiary] günlük sekmesini açar; oturum kapalıysa giriş formu oradadır. */
@Composable
internal fun DevicesScreen(live: LiveViewModel, diary: DayViewModel, openDiary: () -> Unit, modifier: Modifier, close: () -> Unit) = Followed(live) { now ->
    val context = LocalContext.current
    BackHandler(onBack = close)
    var pump by rememberSaveable { mutableStateOf(false) }
    var remind by remember { mutableStateOf(!Setup.diarySkipped(context)) }
    Column(modifier) {
        TopBar(tr("Cihazlarım"), Icons.close, tr("Kapat"), onClose = close)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp), gap) {
            Device(live.login?.let { "${tr("Sensör")}: ${it.vendor.title}" } ?: tr("Sensör"), live.sensorState(now)) {
                SecondButton(if (live.login == null) tr("Sensörü bağla") else if (live.error?.needsSignIn == true) tr("Yeniden giriş yap") else tr("Sensörü değiştir"), onClick = live::openSignIn)
            }
            Device(tr("Pompa, Loop veya kalem"), live.pumpState(now)) {
                SecondButton(if (pump) tr("Açıklamayı gizle") else tr("Nasıl bağlanır?")) { pump = !pump }
                if (pump) PumpHelp(live)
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
