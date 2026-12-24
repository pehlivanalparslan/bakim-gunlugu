package org.bakimgunlugu.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.trKey
import org.bakimgunlugu.core.trOf

class MainActivity : ComponentActivity() {
    /** Başka uygulamadan paylaşılan belgeler; form açılınca boşalır. */
    private var shared by mutableStateOf<List<Uri>>(emptyList())
    /** Uygulama simgesindeki "Acil durum kartı" kısayolu; kart açılınca kapanır. */
    private var card by mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        applyOverrideConfiguration(AppLanguage.configuration())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Ekran dönünce aynı paylaşım yeniden açılmasın.
        if (savedInstanceState == null) {
            shared = sharedDocuments(intent, packageName)
            card = intent.action == OPEN_CARD
        }
        setContent {
            AppTheme {
                val folder = applicationContext.noBackupFilesDir
                MainScreen(
                    viewModel { LiveViewModel(LiveUpdates.openStore(applicationContext), onChange = { LiveUpdates.sync(applicationContext) }) },
                    viewModel { DayViewModel(CredentialStore(File(folder, "diary"), DiaryLogin.serializer())) },
                    shared, { shared = emptyList() }, card, { card = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedDocuments(intent, packageName).let { if (it.isNotEmpty()) shared = it }
        if (intent.action == OPEN_CARD) card = true
    }

    /** Telefon güncelleme veya zorla durdurma sonrasında arka plan işini durdurmuş olabilir. */
    override fun onStart() {
        super.onStart()
        LiveUpdates.sync(applicationContext)
    }
}

private const val OPEN_CARD = "org.bakimgunlugu.app.CARD"

private enum class Tab(private val labelKey: String, val icon: ImageVector) {
    LIVE(trKey("Canlı"), Icons.live),
    DAILY(trKey("Günlük"), Icons.list),
    REPORT(trKey("Rapor"), Icons.report),
    CARE(trKey("Bakım"), Icons.care);

    val label get() = trOf(labelKey)
}

/** Canlı sensör verisi ile günlük ayrı sekmelerdedir; birbirine karışmaz. */
@Composable
fun MainScreen(live: LiveViewModel, diary: DayViewModel, shared: List<Uri> = emptyList(), onSharedTaken: () -> Unit = {}, card: Boolean = false, onCardOpened: () -> Unit = {}, health: HealthViewModel = viewModel(key = "health") { HealthViewModel(diary) }) {
    var tab by rememberSaveable { mutableStateOf(if (live.login != null) Tab.LIVE else Tab.DAILY) }
    val care = viewModel(key = "care") { CareViewModel(diary) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current.applicationContext
    val signedOut = diary.state is DayState.SignedOut
    // Başka cihazda yapılan değişiklik de hatırlatmalara yansısın diye uygulama her açıldığında Bakım bölümü okunur.
    LifecycleStartEffect(diary.who, diary.me, signedOut) {
        if (diary.personal && !signedOut && Reminders.isOn(context)) care.load()
        onStopOrDispose {}
    }
    // Sunucunun yazdığı metinler de yeni dilde gelsin; diğer sekmeler ekran yeniden çizilince kendileri okur.
    var shownIn by rememberSaveable { mutableStateOf(AppLanguage.code) }
    LaunchedEffect(AppLanguage.code) {
        if (shownIn == AppLanguage.code) return@LaunchedEffect
        shownIn = AppLanguage.code
        if (!signedOut) diary.retry()
    }
    // İzin geri alındıysa hatırlatmalar silinir; izinler henüz bilinmiyorken (çevrimdışı açılış) kurulu olanlar kalır.
    val remindersFor = diary.who.takeIf { diary.me?.may("care") != false }
    LaunchedEffect(remindersFor, care.view) { Reminders.update(context, remindersFor, care.view) }
    LaunchedEffect(diary.who, care.view) { OfflineCards.update(context, diary.who, care.view) }
    LaunchedEffect(card) {
        if (card) {
            tab = Tab.CARE
            care.openOffline(context)
            onCardOpened()
        }
    }
    val tasks = viewModel(key = "tasks") { TaskViewModel(diary) }
    val sharing = viewModel(key = "sharing") { SharingViewModel(diary) }
    // Davetli kişinin izinleri sunucuya ulaşılınca öğrenilir; telefondaki kart o zamana kadar da açılabilsin.
    val seesCare = diary.seesCare || diary.me == null && OfflineCards.isOn(context)
    val shown = Tab.entries.filter { it == Tab.LIVE || it == Tab.DAILY || (if (it == Tab.REPORT) diary.seesReport else seesCare) }
    // İzin daraldıysa kişi göremediği sekmede kalmaz.
    if (tab !in shown) tab = Tab.DAILY
    // Davetli kişinin izinleri ilk yanıtla öğrenilir; paylaşılan belge o zamana kadar bekler.
    LaunchedEffect(shared, diary.me) {
        if (shared.isEmpty()) return@LaunchedEffect
        if (diary.may("health", "write")) {
            tab = Tab.CARE
            care.close()
            health.receive { shared.map { readDocument(context, it) } }
            onSharedTaken()
        } else if (diary.me != null) {
            Toast.makeText(context, tr("Bu günlüğe belge ekleme izniniz yok."), Toast.LENGTH_LONG).show()
            onSharedTaken()
        }
    }
    val states = rememberSaveableStateHolder()
    val export = remember(live, diary) { GlucoseExport(live, diary) }
    LaunchedEffect(live.readings, live.toDiary, diary.login, diary.me, diary.state is DayState.SignedOut) { export.run() }
    LaunchedEffect(live.insulin, live.toDiary, diary.login, diary.me, diary.state is DayState.SignedOut) { export.runInsulin() }
    // Form açıkken sekmeler gizlenir; klavyeye yer kalır.
    val showTabs = when (tab) {
        Tab.LIVE -> !live.signingIn && !live.showInsulin
        Tab.DAILY -> !diary.formOpen && !sharing.formOpen
        Tab.REPORT -> true
        Tab.CARE -> !care.formOpen && !health.formOpen && !(tasks.opened && tasks.formOpen) && diary.state !is DayState.SignedOut
    }
    Column {
        Box(Modifier.weight(1f).then(if (showTabs) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
            states.SaveableStateProvider(tab) {
                when (tab) {
                    Tab.LIVE -> LiveScreen(live, export)
                    Tab.DAILY -> DailyScreen(diary, sharing)
                    Tab.REPORT -> ReportScreen(diary)
                    Tab.CARE -> CareScreen(care, tasks, health)
                }
            }
        }
        if (showTabs) TabBar(
            shown, tab, { tab = it },
            // Günlük açılamadıysa diğer sekmelerdeki düğme, nedenini gösteren günlük sekmesine götürür.
            // Kayıt ekleyemeyen kişide düğme hiç görünmez.
            canAdd = if (addings(diary).isEmpty()) null else if (tab == Tab.DAILY) diary.state is DayState.Loaded || diary.state is DayState.NotShared else diary.state !is DayState.Loading,
        ) { adding = true }
    }
    if (adding && showTabs) AddMenu(addings(diary), { adding = false }) { choice ->
        adding = false
        if (choice.entry != null) {
            sharing.leave()
            diary.add(today = tab != Tab.DAILY, choice.entry)
            tab = Tab.DAILY
        } else {
            tasks.leave()
            if (choice.measure != null) health.startMeasure(choice.measure) else choice.care?.let(care::start)
            tab = Tab.CARE
        }
    }
}

@Composable
private fun TabBar(shown: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit, canAdd: Boolean?, onAdd: () -> Unit) {
    @Composable
    fun RowScope.Item(tab: Tab) {
        if (tab !in shown) return
        val color = if (tab == selected) Tint.accent else Tint.muted
        Column(
            Modifier.weight(1f).clip(ControlShape).selectable(tab == selected, role = Role.Tab) { onSelect(tab) }.heightIn(min = 52.dp),
            Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            Icon(tab.icon, null, Modifier.size(22.dp), color)
            Text(tab.label, color = color, style = Type.tab)
        }
    }
    Column(Modifier.background(Tint.surface)) {
        HorizontalDivider(color = Tint.line)
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Item(Tab.LIVE)
            Item(Tab.DAILY)
            if (canAdd != null) FilledIconButton(
                onAdd, Modifier.size(58.dp), canAdd, RoundedCornerShape(20.dp),
                IconButtonDefaults.filledIconButtonColors(Tint.accent, Tint.onAccent, Tint.line, Tint.muted),
            ) { Icon(Icons.plus, tr("Kayıt ekle"), Modifier.size(26.dp)) }
            Item(Tab.REPORT)
            Item(Tab.CARE)
        }
    }
}
