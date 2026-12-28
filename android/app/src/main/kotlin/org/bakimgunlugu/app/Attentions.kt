package org.bakimgunlugu.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.AttentionKind
import org.bakimgunlugu.core.AttentionView
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.SharedSignIn
import org.bakimgunlugu.core.detail
import org.bakimgunlugu.core.news
import org.bakimgunlugu.core.title
import org.bakimgunlugu.core.tr

internal const val ATTENTION_ID = 11
private const val CHANNEL = "attention"
private const val WHO = "who"

/**
 * "Ben ilgileniyorum" ve "Bakabilir misiniz?" haberlerinin uygulama kapalıyken alınıp verilmesi. Haber, LiveService her
 * uyandığında kişisel günlükten okunur; bu yüzden birkaç dakika gecikebilir. Kimsenin şeker uyarısını susturmaz.
 */
object Attentions {
    // Testlerde değiştirilir.
    internal var openStore: (Context) -> CredentialStore<DiaryLogin> =
        { CredentialStore(File(it.applicationContext.noBackupFilesDir, "diary"), DiaryLogin.serializer()) }
    internal var makeDiary: (DiaryLogin) -> Diary = { it.makeDiary() }

    /** Aynı oturum sürer; her okumada yeniden giriş yapılmaz. */
    private var diary: Triple<DiaryLogin, Diary, SharedSignIn>? = null
    /** Yanlış şifre yeniden denenirse sunucu girişi kilitler. */
    private var rejected: DiaryLogin? = null

    private fun saved(context: Context) = context.getSharedPreferences("attention", Context.MODE_PRIVATE)

    /** Yalnız kayıtlı şifreyle arka planda okunabilir. */
    private fun login(context: Context) = openStore(context).load()?.takeIf { it.password != null }

    fun isOn(context: Context) = saved(context).getBoolean("on", false) && login(context) != null

    /** Düşük şeker sensörden gelir; birden çok günlük varsa haber yalnız o sensörün günlüğü açıkken verilebilir. */
    internal fun canAnswer(context: Context): Boolean {
        val login = login(context) ?: return false
        return isOn(context) && (!login.many || login.who == LiveUpdates.openStore(context).load()?.diary)
    }

    fun setOn(context: Context, on: Boolean) {
        saved(context).edit { putBoolean("on", on) }
        if (!on) NotificationManagerCompat.from(context).cancel(ATTENTION_ID)
    }

    private suspend fun <T> ask(login: DiaryLogin, action: (Diary) -> T): T {
        if (login == rejected) throw DiaryException(DiaryProblem.WRONG_PASSWORD, tr("Oturum kapandı. Yeniden giriş yapın."))
        val (_, current, entrance) = diary?.takeIf { it.first == login } ?: Triple(login, makeDiary(login), SharedSignIn()).also { diary = it }
        return try {
            withContext(LiveUpdates.io) { entrance.ask(current, login.password, action) }
        } catch (e: DiaryException) {
            if (e.problem == DiaryProblem.WRONG_PASSWORD) rejected = login
            throw e
        }
    }

    /** Başkasının yeni haberi varsa bildirir. Günlüğe ulaşılamazsa sessiz kalır; bir sonraki uyanmada yeniden bakılır. */
    internal suspend fun check(context: Context, now: Instant = Instant.now()) {
        if (!isOn(context)) return
        val login = login(context)?.takeIf { !it.many || it.diary != null } ?: return
        val view = try { ask(login) { it.attention() } } catch (_: DiaryException) { return }
        if (view.signal == null) NotificationManagerCompat.from(context).cancel(ATTENTION_ID)
        val signal = view.news(saved(context).getString("seen", null), now) ?: return
        seen(context, signal.id)
        show(context, if (login.many) "${login.person}: ${signal.title}" else signal.title, signal.detail, answer = signal.kind == AttentionKind.HELP)
    }

    /** Uygulamada görülen haber ayrıca bildirilmez. */
    internal fun seen(context: Context, id: String) = saved(context).edit { putString("seen", id) }

    /** [whom]: bildirimin ait olduğu günlük; arada başka günlük açıldıysa haber ona gitmez. */
    internal suspend fun tell(context: Context, kind: AttentionKind, whom: String? = null) {
        val login = login(context)
        val problem = try {
            if (login != null && whom != null && login.who != whom) tr("Bu bildirim başka bir günlüğe ait.")
            else if (login == null) tr("Günlüğe giriş yapılmamış. Önce giriş yapın.") else { ask(login) { it.tell(kind) }; null }
        } catch (e: DiaryException) { e.message }
        if (problem != null) show(context, tr("Haber verilemedi"), tr("{0} Diğer kişileri telefonla arayın.", problem))
        else show(context, tr("Haber verildi"), tr("Diğer kişilerin telefonu bir sonraki okumada bildirir; birkaç dakika sürebilir."), quiet = true)
    }

    private fun show(context: Context, title: String, text: String, answer: Boolean = false, quiet: Boolean = false) {
        NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH).setName(tr("Kim ilgileniyor?"))
                .setDescription(tr("Şekeri izleyen diğer kişilerin haberleri.")).setVibrationEnabled(true).build(),
        )
        post(context, ATTENTION_ID, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_drop)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_MESSAGE).setSilent(quiet)
            .setAutoCancel(true).setContentIntent(openApp(context))
            .apply { if (answer) addAction(0, AttentionKind.HANDLING.label, tellIntent(context, AttentionKind.HANDLING)) }.build())
    }

    /** Günlük, işlemin adında da yazar; yoksa Android eski bildirimin düğmesini yeni günlüğe çevirir. */
    internal fun tellIntent(context: Context, kind: AttentionKind): PendingIntent = PendingIntent.getBroadcast(
        context, kind.ordinal, login(context)?.who.let { Intent(context, AttentionReceiver::class.java).setAction(it).putExtra(KIND, kind.name).putExtra(WHO, it) }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Bildirimdeki "Ben ilgileniyorum" düğmesi. */
class AttentionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val kind = AttentionKind.entries.firstOrNull { it.name == intent.getStringExtra(KIND) } ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch { try { Attentions.tell(context, kind, intent.getStringExtra(WHO)) } finally { pending?.finish() } }
    }
}

/** Uygulama açıkken gösterilen son haber. */
class AttentionViewModel(val day: DayViewModel) : ViewModel() {
    private var loaded by mutableStateOf<Pair<String?, AttentionView>?>(null)
    /** Başka bağlantıdan okunan haber gösterilmez. */
    val signal get() = loaded?.takeIf { it.first == day.who }?.second?.signal
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    /** Örnek kipte haber verilecek kimse yoktur. */
    val possible get() = day.personal && day.state !is DayState.SignedOut && day.may("glucose")

    suspend fun load() {
        if (!possible || busy) return
        val source = day.who
        try {
            loaded = source to day.request { it.attention() }
            problem = null
        } catch (e: DiaryException) {
            // Son haber güncel sanılmasın.
            loaded = null
            if (e.problem == DiaryProblem.OTHER) problem = e.message
        }
    }

    fun tell(kind: AttentionKind) = change { it.tell(kind) }
    fun withdraw() = change { it.withdrawAttention() }

    private fun change(action: (Diary) -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val failure = try {
                day.request(action)
                null
            } catch (e: DiaryException) { e.message }
            busy = false
            load()
            if (failure != null) problem = failure
        }
    }
}

@Composable
internal fun AttentionCard(model: AttentionViewModel) {
    if (!model.possible) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, model.day.who) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.load()
                delay(30_000)
            }
        }
    }
    val signal = model.signal
    LaunchedEffect(signal?.id) { signal?.let { Attentions.seen(context, it.id) } }
    var on by remember(model.day.login) { mutableStateOf(Attentions.isOn(context)) }
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(tr("Kim ilgileniyor?"), style = Type.section)
            if (signal == null) Small(tr("Şeker düştüğünde ilgilendiğinizi buradan yazın; şekeri izleyen diğer kişiler görür. Haber 30 dakika kalır ve kimsenin uyarısını susturmaz."))
            else {
                Text(signal.title, style = Type.bodyStrong)
                Small(signal.detail)
            }
            model.problem?.let { Notice { NoticeText(it) } }
            if (signal?.mine != true || signal.kind != AttentionKind.HANDLING) SecondButton(AttentionKind.HANDLING.label, enabled = !model.busy) { model.tell(AttentionKind.HANDLING) }
            if (signal?.mine != true || signal.kind != AttentionKind.HELP) SecondButton(AttentionKind.HELP.label, enabled = !model.busy) { model.tell(AttentionKind.HELP) }
            if (signal?.mine == true) SecondButton(tr("Haberi geri al"), enabled = !model.busy) { model.withdraw() }
            val keeps = model.day.login?.password != null
            Row(
                Modifier.fillMaxWidth().toggleable(on, enabled = keeps, role = Role.Switch) {
                    on = it
                    Attentions.setOn(context, it)
                }.heightIn(min = 48.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Text(tr("Uygulama kapalıyken de haber al"), Modifier.weight(1f), style = Type.bodyStrong)
                Switch(on, null, enabled = keeps)
            }
            Small(if (keeps) tr("Kilit ekranında gösterme açıkken çalışır ve birkaç dakika gecikebilir. Düşük şeker bildirimine \"Ben ilgileniyorum\" düğmesi de eklenir.")
            else tr("Bunun için günlüğe şifreyi telefonda saklayarak giriş yapın."))
        }
    }
}
