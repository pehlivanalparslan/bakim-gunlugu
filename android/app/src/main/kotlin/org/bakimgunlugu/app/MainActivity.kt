package org.bakimgunlugu.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import java.time.Instant
import org.bakimgunlugu.core.FoodPick
import org.bakimgunlugu.core.Asked
import org.bakimgunlugu.core.Command
import org.bakimgunlugu.core.Design
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.GlucoseLimits
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.Spot
import org.bakimgunlugu.core.answer
import org.bakimgunlugu.core.liveAnswer
import org.bakimgunlugu.core.liveFacts
import org.bakimgunlugu.core.notShared
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.trKey
import org.bakimgunlugu.core.trOf

class MainActivity : ComponentActivity() {
    /** Başka uygulamadan paylaşılan belgeler; form açılınca boşalır. */
    private var shared by mutableStateOf<List<Uri>>(emptyList())
    /** Uygulama simgesindeki "Acil durum kartı" kısayolu; kart açılınca kapanır. */
    private var card by mutableStateOf(false)
    /** Web sayfasındaki "Uygulamada aç" düğmesiyle gelen davet. */
    private var invite by mutableStateOf<InviteLink?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        applyOverrideConfiguration(AppLanguage.configuration(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLimits.restore(this)
        enableEdgeToEdge()
        // Ekran dönünce aynı paylaşım yeniden açılmasın.
        if (savedInstanceState == null) {
            shared = sharedDocuments(intent, packageName)
            card = intent.action == OPEN_CARD
            // Son uygulamalar listesinden açılınca kullanılmış davet yeniden gelmesin.
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) invite = intent.dataString?.let(InviteLink::parse)
        }
        setContent {
            AppTheme {
                val folder = applicationContext.noBackupFilesDir
                MainScreen(
                    viewModel { LiveViewModel(LiveUpdates.openStore(applicationContext), onChange = { LiveUpdates.sync(applicationContext) }) },
                    viewModel { DayViewModel(CredentialStore(File(folder, "diary"), DiaryLogin.serializer())) },
                    shared, { shared = emptyList() }, card, { card = false }, invite = invite, onInviteTaken = { invite = null },
                    firstRun = !Setup.guideSeen(applicationContext),
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedDocuments(intent, packageName).let { if (it.isNotEmpty()) shared = it }
        if (intent.action == OPEN_CARD) card = true
        intent.dataString?.let(InviteLink::parse)?.let { invite = it }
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

@Composable
private fun pumpModel(): PumpViewModel {
    val folder = LocalContext.current.applicationContext.noBackupFilesDir
    return viewModel(key = "pump") { PumpViewModel(CredentialStore(File(folder, "pump"), SavedSource.serializer())) }
}

/** Sekmelerin yerine açılan kurulum ekranları. */
private enum class SetupPage { GUIDE, DEVICES }

/** Canlı sensör verisi hangi sekme açık olursa olsun okunur ve kişisel günlük bağlıysa oraya yazılır. */
@Composable
fun MainScreen(
    live: LiveViewModel, diary: DayViewModel, shared: List<Uri> = emptyList(), onSharedTaken: () -> Unit = {}, card: Boolean = false, onCardOpened: () -> Unit = {},
    health: HealthViewModel = viewModel(key = "health") { HealthViewModel(diary) }, firstRun: Boolean = false, pump: PumpViewModel = pumpModel(),
    invite: InviteLink? = null, onInviteTaken: () -> Unit = {},
) {
    val unconnected = diary.state is DayState.NotConnected
    var tab by rememberSaveable { mutableStateOf(if (live.login != null || unconnected) Tab.LIVE else Tab.DAILY) }
    var setup by rememberSaveable { mutableStateOf(SetupPage.GUIDE.takeIf { firstRun }) }
    val care = viewModel(key = "care") { CareViewModel(diary) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var needsConnection by rememberSaveable { mutableStateOf(false) }
    var listening by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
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
    LaunchedEffect(remindersFor, care.view) { 
        // Bir günlükte bakım bölümü kapandıysa yalnız onunkiler silinir.
        if (diary.person != null && remindersFor == null) others(diary)?.let { Reminders.keepOnly(context, it - diary.who.orEmpty()) }
        else Reminders.update(context, remindersFor, care.view, person = diary.person)
    }
    LaunchedEffect(diary.account) { 
        others(diary)?.let {
            Reminders.keepOnly(context, it)
            OfflineCards.keepOnly(context, it)
        }
    }
    val people = viewModel(key = "people") { PeopleViewModel(diary) }
    LaunchedEffect(invite) {
        invite?.let(people::receive)
        onInviteTaken()
    }
    LaunchedEffect(diary.who, care.view) { OfflineCards.update(context, diary.who, care.view, diary.person) }
    LaunchedEffect(card) {
        if (card) {
            tab = Tab.CARE
            setup = null
            care.openOffline(context)
            onCardOpened()
        }
    }
    val tasks = viewModel(key = "tasks") { TaskViewModel(diary) }
    val news = viewModel(key = "news") { NewsViewModel(diary) }
    val appointments = viewModel(key = "appointments") { AppointmentsViewModel(diary) }
    val recipes = viewModel(key = "recipes") { RecipeViewModel(diary) }
    val sharing = viewModel(key = "sharing") { SharingViewModel(diary) }
    // Davetli kişinin izinleri sunucuya ulaşılınca öğrenilir; telefondaki kart o zamana kadar da açılabilsin.
    val seesCare = diary.seesCare || diary.me == null && OfflineCards.isOn(context)
    val shown = Tab.entries.filter { it == Tab.LIVE || it == Tab.DAILY || (if (it == Tab.REPORT) diary.seesReport else seesCare) }
    // İzin daraldıysa kişi göremediği sekmede kalmaz.
    if (tab !in shown) tab = Tab.DAILY
    // Davetli kişinin izinleri ilk yanıtla öğrenilir; paylaşılan belge o zamana kadar bekler.
    LaunchedEffect(shared, diary.me) {
        if (shared.isEmpty()) return@LaunchedEffect
        if (unconnected) {
            Toast.makeText(context, tr("Önce kişisel günlüğe bağlanın."), Toast.LENGTH_LONG).show()
            onSharedTaken()
            return@LaunchedEffect
        }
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
    val attention = viewModel(key = "attention") { AttentionViewModel(diary) }
    val export = remember(live, diary, pump) { GlucoseExport(live, diary, pump) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, live.source, live.error?.needsSignIn == true) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { live.poll() }
    }
    LaunchedEffect(lifecycle, pump.source, pump.error?.needsSignIn == true) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { pump.poll() }
    }
    LaunchedEffect(live.readings, export.on, diary.login, diary.me, diary.state is DayState.SignedOut) { export.run() }
    LaunchedEffect(if (pump.login == null) live.insulin else pump.insulin, export.on, export.pumpOn, diary.login, diary.me, diary.state is DayState.SignedOut) { export.runInsulin() }
    // Form açıkken sekmeler gizlenir; klavyeye yer kalır.
    val showTabs = when (tab) {
        Tab.LIVE -> !live.signingIn && !live.showInsulin && !pump.signingIn && !pump.showInsulin && !(live.showNight && live.login != null)
        Tab.DAILY -> !diary.formOpen && !sharing.formOpen
        Tab.REPORT -> true
        Tab.CARE -> !care.formOpen && !health.formOpen && !appointments.formOpen && !(tasks.opened && tasks.formOpen) && diary.state !is DayState.SignedOut
    }
    fun connectDiary() {
        sharing.leave()
        tab = Tab.DAILY
        diary.openConnect()
    }
    fun pick(choice: Adding) {
        if (choice.entry != null) {
            sharing.leave()
            diary.add(today = tab != Tab.DAILY, choice.entry)
            tab = Tab.DAILY
        } else {
            tasks.leave()
            news.leave()
            recipes.leave()
            if (choice.measure != null) health.startMeasure(choice.measure) else choice.care?.let(care::start)
            tab = Tab.CARE
        }
    }
    /** Sesli komutu uygular; uygulanamazsa nedenini döndürür. */
    fun obey(command: Command, text: String): String? {
        fun open(next: Tab, sharedToo: Boolean = true, then: () -> Unit = {}): String? {
            if (next !in shown || !sharedToo) return tr("Bu bölüm sizinle paylaşılmadı.")
            then()
            tab = next
            return null
        }
        val problem = when (command) {
            is Command.Entry -> diary.add(command, text) ?: run {
                sharing.leave()
                diary.heard?.let { Talk.say(context, it.read) }
                tab = Tab.DAILY
                null
            }
            is Command.Add -> if (diary.needsConnection) tr("Önce Günlük sekmesinden kişisel günlüğe bağlanın.") else {
                val choice = addings(diary).find { it.name.equals(command.what, ignoreCase = true) }
                choice?.let(::pick)
                if (choice == null) tr("Bu kayıt türünü ekleme izniniz yok.") else null
            }
            is Command.Ask -> if (!diary.may("dose")) tr("\"Şimdi ne yapmalı?\" sizinle paylaşılmadı.") else open(Tab.DAILY) { sharing.leave(); diary.advise() }
            is Command.Go -> when (command.to) {
                Spot.LIVE -> open(Tab.LIVE)
                Spot.DIARY -> open(Tab.DAILY) { sharing.leave() }
                Spot.TODAY -> open(Tab.DAILY) { sharing.leave(); diary.load("today") }
                Spot.PREVIOUS -> open(Tab.DAILY, diary.may("history")) { sharing.leave(); diary.step(-1) }
                Spot.NEXT -> open(Tab.DAILY, diary.may("history")) { sharing.leave(); diary.step(1) }
                Spot.REPORT -> open(Tab.REPORT)
                Spot.CARE -> open(Tab.CARE) { tasks.leave(); news.leave(); recipes.leave() }
                Spot.TASKS -> open(Tab.CARE, diary.may("tasks")) { tasks.open() }
                Spot.NEWS -> open(Tab.CARE) { tasks.leave(); recipes.leave(); news.open() }
                Spot.SHARING -> open(Tab.DAILY, diary.may("sharing") && diary.me != null) { sharing.open() }
                Spot.SETTINGS -> { settings = true; null }
            }
            else -> null
        }
        if (problem == null) listening = false
        return problem
    }
    /** Bağlı sensör varsa onun son ölçümü, yoksa günlükteki bugün. */
    suspend fun ask(what: Asked): String {
        val last = live.readings.lastOrNull()
        if (what == Asked.GLUCOSE && live.login != null && (diary.person == null || export.on) && last != null) return liveAnswer(last, Instant.now())
        if (diary.state is DayState.SignedOut) return tr("Günlüğe giriş yapılmamış. Önce giriş yapın.")
        if (diary.needsConnection) return tr("Önce Günlük sekmesinden kişisel günlüğe bağlanın.")
        if (!diary.may(when (what) { Asked.INSULIN -> "insulin"; Asked.CARBS -> "meals"; else -> "glucose" })) return notShared()
        return try { listOfNotNull(diary.person, answer(what, diary.request { it.day("today") })).joinToString(": ") } catch (_: DiaryException) { tr("Günlüğe ulaşılamadı. Bu, kayıt olmadığı anlamına gelmez.") }
    }
    if (people.covers) return PeoplePages(people)
    setup?.let { page ->
        // Rehberden açılan davet bitince rehber kaldığı adımdan sürer.
        states.SaveableStateProvider("setup") {
            SetupPages(live, pump, diary) { body ->
                when (page) {
                    SetupPage.GUIDE -> SetupGuide(live, pump, diary, firstRun, body) {
                        Setup.sawGuide(context)
                        tab = if (diary.personal && live.login == null) Tab.DAILY else Tab.LIVE
                        setup = null
                    }
                    SetupPage.DEVICES -> DevicesScreen(live, pump, diary, { setup = null; tab = Tab.DAILY }, body) { setup = null }
                }
            }
        }
        return
    }
    fun open() { if (diary.needsConnection) needsConnection = true else adding = true }
    val choices = addings(diary)
    val app = LocalContext.current.applicationContext
    // Canlı ekran, günlükte belirlenen aralıkla çizer.
    // Birden çok günlükte sensör, açık günlüğün sahibine ait olmayabilir; ölçümler o günlüğe yazılmıyorsa onun aralığı ve toplamları kullanılmaz.
    val same = diary.person == null || export.on
    val limits = if (same) diary.liveLimits else GlucoseLimits.GENERAL
    LaunchedEffect(limits) { limits?.let { AppLimits.save(app, it) } }
    val link = DiaryLink(
        { now -> if (same) liveFacts((diary.state as? DayState.Loaded)?.view, diary.personal, now) else emptyList() },
        // Tür seçilmediyse veya kişi o türü ekleyemiyorsa "+" menüsü açılır.
        if (choices.isEmpty()) null else { choice -> if (choice != null && !diary.needsConnection && choice in choices) pick(choice) else open() },
        // Bugünün günlüğünü ve kişinin ayarlarını kullanır.
        if (diary.personal && !signedOut && diary.may("dose")) ({ sharing.leave(); tab = Tab.DAILY; diary.advise() }) else null,
    )
    // Giriş formunda da ayarlara ulaşılır: yazıyı büyütmek için önce giriş gerekmesin.
    val showTools = showTabs || tab == Tab.DAILY && (diary.connecting || diary.state is DayState.SignedOut)
    val top = remember { mutableStateOf<Color?>(null) }
    val bar = top.value ?: Tint.background
    // Günlüğün kime ait olduğunu yazan şerit varsa durum çubuğu onun rengindedir.
    val status = if (diary.person != null && !signedOut) Tint.accentSoft else bar
    val window = LocalActivity.current?.window
    val screen = LocalView.current
    // Üst bölümün rengi koyuysa durum çubuğunun simgeleri açık renkte çizilir.
    SideEffect { window?.let { WindowCompat.getInsetsController(it, screen).isAppearanceLightStatusBars = status.luminance() > 0.35f } }
    CompositionLocalProvider(LocalTop provides top) {
        Whose(people, showTabs, bar, tr("Canlı ekrandaki sensörün ölçümleri bu günlüğe yazılmıyor. Kimin sensörü olduğunu kontrol edin.").takeIf { tab == Tab.LIVE && live.login != null && !export.on }) {
        if (showTools) FlowRow(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 6.dp),
            Arrangement.spacedBy(8.dp, Alignment.End), Arrangement.spacedBy(8.dp),
        ) {
            ToolButton(Icons.phone, tr("Acil yardım")) { help = true }
            if (showTabs) ToolButton(Icons.mic, tr("Sesli komut")) { listening = true }
            ToolButton(Icons.settings, tr("Ayarlar")) { settings = true }
        }
        Box(
            Modifier.weight(1f).then(if (showTools) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)
                .then(if (showTabs) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
        ) {
            // Bir günlükte açılan ayrıntı ve rapor ötekinde kalmaz.
            states.SaveableStateProvider("$tab ${diary.login?.diary}") {
                val about = when (tab) {
                    Tab.LIVE -> null
                    Tab.DAILY -> tr("Öğün, insülin ve ölçüm kayıtlarınız gün gün burada görünür.")
                    Tab.REPORT -> tr("Hedef aralıkta geçen süre, ortalama şeker ve öğün sonuçları burada görünür. Raporlar günlükteki kayıtlardan çıkar.")
                    Tab.CARE -> tr("Set ve sensör değişimi, malzeme, hatırlatmalar, haberler ve acil durum kartı burada görünür.").takeIf { care.offline == null }
                }
                if (unconnected && !diary.connecting && about != null) NoDiary(tab.label, about, ::connectDiary) { tab = Tab.LIVE }
                else when (tab) {
                    Tab.LIVE -> LiveScreen(live, export, pump, attention, { setup = SetupPage.DEVICES }, ::connectDiary, { SetupGaps(diary) { setup = SetupPage.DEVICES } }, link)
                    Tab.DAILY -> DailyScreen(diary, sharing) {
                        if (export.possible) LinkCard(live.login?.let { listOfNotNull(it.vendor.title, live.person).joinToString(" · ") } ?: pump.title ?: tr("Otomatik kayıt"), export.summary) { tab = Tab.LIVE }
                    }
                    Tab.REPORT -> ReportScreen(diary)
                    Tab.CARE -> CareScreen(care, tasks, health, news, appointments, recipes) {
                        recipes.leave()
                        sharing.leave()
                        diary.add(FoodPick.of(it))
                        tab = Tab.DAILY
                    }
                }
            }
        }
        if (showTabs) TabBar(
            shown, tab, { tab = it },
            // Günlük açılamadıysa diğer sekmelerdeki düğme, nedenini gösteren günlük sekmesine götürür.
            // Kayıt ekleyemeyen kişide düğme hiç görünmez.
            // Bağlanılmamış günlükte düğme açıktır ve nedenini söyler.
            canAdd = if (addings(diary).isEmpty()) null else if (diary.needsConnection) true else if (tab == Tab.DAILY) diary.state is DayState.Loaded || diary.state is DayState.NotShared else diary.state !is DayState.Loading,
        ) { open() }
    } }
    if (adding && showTabs) AddMenu(addings(diary), { adding = false }) { choice ->
        adding = false
        pick(choice)
    }
    if (needsConnection) AlertDialog(
        onDismissRequest = { needsConnection = false },
        title = { Text(tr("Önce kişisel günlüğe bağlanın")) },
        text = { Text(tr("Kayıtlar kendi sunucunuzdaki günlüğe yazılır. Bu telefon henüz bir günlüğe bağlı değil.")) },
        confirmButton = {
            TextButton(onClick = {
                needsConnection = false
                connectDiary()
            }) { Text(tr("Kişisel günlüğe bağlan")) }
        },
        dismissButton = { TextButton(onClick = { needsConnection = false }) { Text(tr("Vazgeç")) } },
    )
    if (listening) BottomSheet(tr("Sesli komut"), { listening = false }) { VoicePanel(::ask, ::obey) }
    // Günlüğe girilmemişse arama yapılamaz; numara ve harita yine görünür.
    if (help) HelpSheet(find = if (diary.needsConnection || signedOut) null else { kind, here -> diary.request { it.places(kind, here) } }) { help = false }
    if (settings) BottomSheet(tr("Ayarlar"), { settings = false }) {
        SettingsPanel({ settings = false; setup = SetupPage.DEVICES }) { settings = false; setup = SetupPage.GUIDE }
    }
}

/** Bu telefonda hatırlatması durabilecek günlükler; hesap henüz okunmadıysa null. */
private fun others(diary: DayViewModel) = diary.login?.let { login -> diary.account?.diaries?.map { login.copy(diary = it.id).who }?.toSet() }

@Composable
private fun TabBar(shown: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit, canAdd: Boolean?, onAdd: () -> Unit) {
    @Composable
    fun RowScope.Item(tab: Tab) {
        if (tab !in shown) return
        val color = if (tab == selected) Tint.accent else Tint.muted
        Column(
            Modifier.weight(1f).clip(ControlShape).selectable(tab == selected, role = Role.Tab) { onSelect(tab) }.heightIn(min = tall(52)),
            Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            Icon(tab.icon, null, Modifier.size(22.dp), color)
            Text(tab.label, color = color, style = Type.tab)
        }
    }
    val design = AppDesign.current
    // Ufuk'ta yüzen hap, Kadran'da düz şerit, Damla'da üstü yuvarlak kat.
    val pill = RoundedCornerShape(36.dp)
    val shape = when (design) {
        Design.UFUK -> Modifier.background(Tint.background).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp).clip(pill).background(Tint.surface).outlined(pill)
        Design.KADRAN -> Modifier.background(Tint.surface)
        Design.DAMLA -> RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp).let { Modifier.background(Tint.background).background(Tint.surface, it).outlined(it) }
    }
    Column(shape) {
        if (design == Design.KADRAN) HorizontalDivider(color = Tint.line)
        Row(
            Modifier.fillMaxWidth().then(if (design == Design.UFUK) Modifier else Modifier.navigationBarsPadding()).padding(horizontal = if (design == Design.UFUK) 10.dp else 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Item(Tab.LIVE)
            Item(Tab.DAILY)
            if (canAdd != null) FilledIconButton(
                onAdd, Modifier.size(tall(58)), canAdd, if (design == Design.KADRAN) ButtonShape else CircleShape,
                IconButtonDefaults.filledIconButtonColors(Tint.add, Tint.onAdd, Tint.line, Tint.muted),
            ) { Icon(Icons.plus, tr("Kayıt ekle"), Modifier.size(26.dp)) }
            Item(Tab.REPORT)
            Item(Tab.CARE)
        }
    }
}
