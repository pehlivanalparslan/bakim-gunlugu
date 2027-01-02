package org.bakimgunlugu.app

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.Account
import org.bakimgunlugu.core.CareEvent
import org.bakimgunlugu.core.Command
import org.bakimgunlugu.core.ConsentInfo
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryChoice
import org.bakimgunlugu.core.DiaryClient
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.EntryDraft
import org.bakimgunlugu.core.EntryType
import org.bakimgunlugu.core.Food
import org.bakimgunlugu.core.FoodPick
import org.bakimgunlugu.core.FoodTable
import org.bakimgunlugu.core.FrequentMeal
import org.bakimgunlugu.core.GlucoseLimits
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.InviteInfo
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.LabelDraft
import org.bakimgunlugu.core.LabelReading
import org.bakimgunlugu.core.Me
import org.bakimgunlugu.core.NewPerson
import org.bakimgunlugu.core.Portion
import org.bakimgunlugu.core.SeparateChoice
import org.bakimgunlugu.core.ServerInfo
import org.bakimgunlugu.core.SharedSignIn
import org.bakimgunlugu.core.addDays
import org.bakimgunlugu.core.fill
import org.bakimgunlugu.core.instantOf
import org.bakimgunlugu.core.readBack
import org.bakimgunlugu.core.readLabel
import org.bakimgunlugu.core.refusalText
import org.bakimgunlugu.core.savedText
import org.bakimgunlugu.core.total
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.turkeyDay
import org.bakimgunlugu.core.understand

sealed interface DayState {
    data object Loading : DayState
    data class Failed(val message: String) : DayState
    data class Loaded(val view: DayView) : DayState
    /** Şeker, insülin ve öğün bu kişiyle paylaşılmıyor. "Kayıt yok" anlamına gelmez. */
    data object NotShared : DayState
    /** Kişisel günlüğün oturumu yok; şifre istenir. */
    data object SignedOut : DayState
    /** Giriş yapıldı ama kimin günlüğünün açılacağı seçilmedi. */
    data object Choosing : DayState
    /** Günlük sahibi açık rıza vermeden hiçbir kayıt alınmaz ve gösterilmez. */
    data class Consent(val info: ConsentInfo) : DayState
    /** Bağlı günlük yok ve örnek sunucu da yok; gerçek telefonda ilk açılış böyledir. */
    data object NotConnected : DayState
}

/** Emülatörden geliştirme bilgisayarındaki örnek arka uç. Gerçek telefonda yoktur; orada boşuna beklenmez. */
private fun sampleDiary(): Diary? {
    val emulator = Build.HARDWARE in setOf("goldfish", "ranchu")
    return BuildConfig.API_URL.ifEmpty { if (emulator) "http://10.0.2.2:8080" else null }?.let(::DiaryClient)
}

/** Etiketi okunan besin; kişi onaylayana kadar tahmine girmez. [strip], etiketin okunan bölümüdür. */
data class LabelEntry(
    val draft: LabelDraft = LabelDraft(), val reading: LabelReading? = null, val strip: Bitmap? = null, val keep: Boolean = true,
    val id: String = UUID.randomUUID().toString(),
)

/** Karbonhidrat tahmininde seçilenler. [photo] son çekilen, küçültülmüş fotoğraftır; yalnız bellektedir. [asked]: miktarı sorulacak, öğünde henüz olmayan tarif. */
class MealEstimate(val table: FoodTable, val picks: List<FoodPick> = emptyList(), val photo: ByteArray? = null, val label: LabelEntry? = null, val asked: FoodPick? = null) {
    fun copy(
        table: FoodTable = this.table, picks: List<FoodPick> = this.picks, photo: ByteArray? = this.photo, label: LabelEntry? = this.label, asked: FoodPick? = this.asked,
    ) = MealEstimate(table, picks, photo, label, asked)
}

/** Söylenen söz ve ondan anlaşılan. */
class Heard(val text: String, val read: String)

/** Örnek günlük veya bağlanılan kişisel günlük. Durum yalnız ana iş parçacığında değişir. */
class DayViewModel(
    private val store: CredentialStore<DiaryLogin>,
    private val sample: Diary? = sampleDiary(),
    private val makeDiary: (DiaryLogin) -> Diary = { it.makeDiary() },
    private val clock: () -> Instant = Instant::now,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    /** Yoksa örnek kiptir. */
    var login by mutableStateOf(store.load())
        private set
    val personal get() = login != null
    /** Bağlanılan günlük ve giren kişi; örnek kipte null. Birinin ekranı veya formu diğerine taşınmasın diye karşılaştırılır. */
    val who get() = login?.who
    /** Birden çok günlüklü sunucuda açık olan günlüğün kime ait olduğu; diğerlerinde null. */
    val person get() = login?.takeIf { it.many && it.diary != null }?.person
    /** O sunucudaki hesap ve günlükleri; henüz okunmadıysa null. */
    var account by mutableStateOf<Account?>(null)
        private set
    /** Bağlantıyla gelen veya elle yazılan davet; kabul edilene veya vazgeçilene kadar durur. */
    var invitation by mutableStateOf<InviteLink?>(null)
    /** Giren kişi ve izinleri; sunucu her gün yanıtından önce yeniden söyler. */
    var me by mutableStateOf<Me?>(null)
        private set

    /** Yalnız görünüm içindir: yapılamayacak işin düğmesi gösterilmez. Yetkiyi sunucu denetler. */
    fun may(vararg needed: String): Boolean = me?.may(*needed) ?: login?.name.isNullOrBlank()
    /** Not, soru, uyku, seyahat ve randevu özeti yalnız günlük sahibine açıktır. */
    val owner get() = me?.owner ?: login?.name.isNullOrBlank()
    fun mayAny(vararg codes: String) = codes.any { may(it) }
    val seesReport get() = may("glucose", "insulin", "meals", "history")
    val seesCare get() = mayAny("care", "card", "health", "tasks")
    /** Eklenebilecek kayıt türleri. */
    val entryTypes get() = if (!may("write")) emptyList() else EntryType.entries.filter {
        may(when (it) { EntryType.MEAL -> "meals"; EntryType.FINGERSTICK -> "glucose"; EntryType.INSULIN -> "insulin" })
    }
    private var entrance = SharedSignIn()
    private var diary = login?.let(makeDiary) ?: sample
        set(value) {
            field = value
            entrance = SharedSignIn()
        }

    var state by mutableStateOf<DayState>(DayState.Loading)
        private set
    /** Canlı grafiklerin aralığı. Örnek günlüğün hedefi gerçek ölçümlere uygulanmaz; yanıt henüz gelmediyse null. */
    val liveLimits: GlucoseLimits?
        get() = if (!personal) GlucoseLimits.GENERAL else when (val now = state) {
            is DayState.Loaded -> GlucoseLimits.of(now.view.target)
            DayState.NotShared, DayState.NotConnected -> GlucoseLimits.GENERAL
            else -> null
        }
    private var requested = "today"
    private var job: Job? = null
    private var fetchedAt = Instant.EPOCH
    /** Sensör veya pompadan günlüğe yeni kayıt yazıldıkça artar; açık olan gün ekranı bir dakikayı beklemeden yenilenir. */
    var arrivals by mutableStateOf(0)
        private set

    /** Bağlanma formu açık. */
    var connecting by mutableStateOf(false)
        private set
    /** Açık kayıt formu. Oturum kapansa da yazılanlar durur. */
    var draft by mutableStateOf<EntryDraft?>(null)
        private set
    /** Formu dolduran söz ve ondan anlaşılan; elle bir şey değişince kalkar. */
    var heard by mutableStateOf<Heard?>(null)
        private set
    /** Form gönderiliyor. */
    var busy by mutableStateOf(false)
        private set
    /** Açık formun hatası. */
    var message by mutableStateOf<String?>(null)
        private set
    /** Açık formun üstündeki karbonhidrat tahmini. */
    var meal by mutableStateOf<MealEstimate?>(null)
        private set
    /** Son 30 günde sık yenenler; öğün formunda önerilir. */
    var frequent by mutableStateOf<List<FrequentMeal>>(emptyList())
        private set
    /** Şu anki durum önerisi açık. */
    var advising by mutableStateOf(false)
        private set
    val formOpen get() = connecting || draft != null || advising || state is DayState.SignedOut

    private var savedId by mutableStateOf<String?>(null)
    private var deleted by mutableStateOf(false)
    val noticeText: String?
        get() = if (deleted) tr("Kayıt silindi.") else (state as? DayState.Loaded)?.view?.events?.firstOrNull { it.id == savedId }?.let(::savedText)

    init { load("today") }

    /** Yeni gün istenince eski veri hemen kaldırılır; yanlış tarih altında görünmez. */
    fun load(day: String) {
        clearNotice()
        show(day)
    }

    /** Ekrandaki günden önceki veya sonraki gün; bugünden sonrası yoktur. */
    fun step(days: Long) {
        val view = (state as? DayState.Loaded)?.view ?: return
        if (days > 0 && view.day == view.today) return
        addDays(view.day, days).let { load(if (it == view.today) "today" else it) }
    }

    fun retry() = show(requested)

    private fun show(day: String) {
        requested = day
        job?.cancel()
        if (diary == null) {
            state = DayState.NotConnected
            return
        }
        state = DayState.Loading
        if (login?.many == true && (login?.diary == null || account == null)) findDiary() else fetch()
    }

    /** Hesabın günlüklerini okur; seçilmiş olan artık yoksa seçim ekranına döner. */
    private fun findDiary() {
        job = viewModelScope.launch {
            try {
                val before = login?.diary
                loadAccount()
                // Değiştiyse yeni günlük zaten açılıyor.
                if (login?.diary == before) if (before == null) state = DayState.Choosing else fetch()
            } catch (e: DiaryException) {
                if (!signedOut(e)) state = DayState.Failed(e.message)
            }
        }
    }

    /** Günlüğün adı değiştiyse ekranda da değişir; erişim bittiyse veya günlük silindiyse kapanır. */
    suspend fun loadAccount() {
        val before = who
        val account = ask { it.account() }
        if (who != before) return
        this.account = account
        val opened = account.diaries.find { it.id == login?.diary } ?: account.diaries.singleOrNull()
        if (opened?.id != login?.diary) use(opened)
        else if (opened != null && opened.person != login?.person) login?.copy(person = opened.person)?.let { if (keep(it)) login = it }
    }

    /** Başka günlüğü açar. Öncekinin ekranı ve formu ondan önce kapanır; gönderilmekte olan kayıt varken geçilmez. */
    fun openDiary(choice: DiaryChoice?): Boolean {
        if (busy || login?.many != true) return false
        use(choice)
        return true
    }

    private fun use(choice: DiaryChoice?) {
        val next = login?.copy(diary = choice?.id, person = choice?.person.orEmpty()) ?: return
        clearNotice()
        forgetPerson()
        // Saklanamazsa yalnız uygulama yeniden açılınca önceki günlük gelir; adı ekranda yazar.
        keep(next)
        login = next
        diary = diary?.open(next.diary)
        if (choice == null) {
            job?.cancel()
            state = DayState.Choosing
        } else load("today")
    }

    private fun keep(login: DiaryLogin) = runCatching { store.save(login) }.isSuccess

    /** Bir dakikadan eskiyse ekrandaki günü yerinde yeniler; yenilenemezse eski değer güncel gibi kalmasın diye hata gösterilir. */
    fun refresh() {
        val stale = Duration.between(fetchedAt, clock()).abs() >= Duration.ofMinutes(1)
        if (stale && (state is DayState.Loaded || state is DayState.NotShared) && job?.isActive != true) fetch()
    }

    /** Hedef değişince açık gün de yeni aralıkla çizilir. */
    fun targetChanged() { if (state is DayState.Loaded) fetch() }

    fun received() {
        fetchedAt = Instant.EPOCH
        arrivals++
    }

    private fun fetch() {
        val day = requested
        fetchedAt = clock()
        job = viewModelScope.launch {
            try {
                val (person, view, missing) = ask { diary ->
                    val me = diary.me()
                    val missing = diary.consent?.takeIf { it.givenAt == null }
                    Triple(me, if (missing != null) null else if (me == null || listOf("glucose", "insulin", "meals").any { me.may(it) }) diary.day(day) else null, missing)
                }
                me = person
                missing?.let {
                    state = DayState.Consent(it)
                    return@launch
                }
                state = if (view == null) DayState.NotShared else DayState.Loaded(view)
            } catch (e: DiaryException) {
                if (!signedOut(e)) state = DayState.Failed(e.message)
            }
        }
    }

    /** Oturum kapandıysa ve şifre saklıysa bir kez yeniden giriş yapıp isteği yineler. */
    private suspend fun <T> ask(action: (Diary) -> T): T {
        val current = diary ?: throw DiaryException(DiaryProblem.OTHER, tr("Önce kişisel günlüğe bağlanın."))
        val password = login?.password
        val shared = entrance
        return withContext(io) { shared.ask(current, password, action) }
    }

    /** Rapor ve ölçüm aktarma gibi günlük ekranı dışındaki istekler. Oturum kapandıysa giriş istenir ve hata yine fırlatılır. */
    suspend fun <T> request(action: (Diary) -> T): T =
        try {
            ask(action)
        } catch (e: DiaryException) {
            signedOut(e)
            throw e
        }

    /** Birden çok istekten oluşan iş: arada başka günlük açıldıysa kalanı ona gitmez. Ana iş parçacığında çağrılır. */
    suspend fun <T> requestFor(who: String?, action: (Diary) -> T): T {
        if (who != this.who) throw CancellationException("Başka günlük açıldı")
        return request(action)
    }

    /** Hata giriş gerektiriyorsa giriş formuna geçer. */
    private fun signedOut(e: DiaryException): Boolean {
        if (e.problem == DiaryProblem.OTHER) return false
        // Yanlış şifre yeniden denenirse sunucu girişi kilitler.
        if (e.problem == DiaryProblem.WRONG_PASSWORD) forgetPassword()
        job?.cancel()
        state = DayState.SignedOut
        message = e.message
        return true
    }

    private fun forgetPassword() {
        val login = login ?: return
        if (login.password == null) return
        this.login = login.copy(password = null)
        // Üzerine yazılamazsa şifre telefonda kalmasın diye kayıt silinir.
        if (runCatching { store.save(login.copy(password = null)) }.isFailure) store.delete()
    }

    fun openConnect() {
        message = null
        connecting = true
    }

    fun closeConnect() {
        if (busy) return
        connecting = false
        invitation = null
    }

    /** Bağlanma ekranına yapıştırılan davet, dokunulan bağlantı gibi açılır. */
    fun openInvite(link: InviteLink) {
        closeConnect()
        invitation = link
    }

    /** [name] boşsa günlük sahibi girer. [invite] varsa kişi davet koduyla katılır ve [password] yeni şifresi olur. */
    fun connect(address: String, code: String, password: String, keep: Boolean, name: String = "", invite: String? = null) = submit {
        val link = invite?.let(InviteLink::parse)
        val login = DiaryLogin.parse(link?.address ?: address, if (link == null) code else link.server, password.takeIf { keep })
        signIn(login.copy(name = name.trim()), password, link?.invite ?: invite)
    }

    fun signIn(password: String, keep: Boolean, name: String = login?.name.orEmpty(), invite: String? = null) {
        val login = login ?: return
        // Bağlantının tamamı yapıştırıldıysa yalnız kodu kullanılır; sunucu değişmez.
        val code = invite?.let { InviteLink.parse(it)?.invite ?: it }
        submit { signIn(login.copy(password = password.takeIf { keep }, name = name.trim()), password, code) }
    }

    /** Giriş önce sunucuda denenir; yalnız kabul edilirse saklanır. */
    private suspend fun signIn(login: DiaryLogin, password: String, invite: String?) {
        val candidate = makeDiary(login)
        if (invite != null && withContext(io) { candidate.server().many }) {
            // Bu sunucuda önce kişisel hesap açılır; ayrı ekranı vardır.
            invitation = InviteLink(login.address, login.code, invite)
            connecting = false
            return
        }
        val name = withContext(io) { if (invite != null) candidate.join(invite, password) else { candidate.signIn(password); login.name } }
        enter(candidate, login.copy(name = name))
    }

    /** Sunucunun kabul ettiği bağlantıya geçer. Birden çok günlük varsa [wanted], o yoksa önceki seçim veya tek günlük açılır. */
    private suspend fun enter(candidate: Diary, login: DiaryLogin, wanted: String? = null) {
        val account = withContext(io) { if (candidate.server().many) candidate.account() else null }
        val before = this.login?.takeIf { it.address == login.address && it.name == account?.login }?.diary
        val choice = account?.diaries?.let { all -> all.find { it.id == (wanted ?: before) } ?: all.singleOrNull() }
        val newLogin = login.copy(name = account?.login ?: login.name, many = account != null, diary = choice?.id, person = choice?.person.orEmpty())
        // Başka kişi girdiyse öncekinin yarım formu ve izinleri kalmaz.
        if (newLogin.who != this.login?.who) forgetPerson()
        try {
            store.save(newLogin)
        } catch (e: Exception) {
            message = tr("Bağlantı bu telefona kaydedilemedi. Yeniden deneyin.")
            return
        }
        this.login = newLogin
        this.account = account
        diary = if (account == null) candidate else candidate.open(newLogin.diary)
        connecting = false
        // Tek günlüklü sunucuda davet girişle birlikte kullanıldı; ötekinde katılma ayrıca onaylanır.
        if (account == null) invitation = null
        retry()
    }

    /** Davetle yeni hesap açar ve günlüğe katılır. Kurtarma kodunu verir; kod yalnız bir kez gösterilir. */
    internal suspend fun signUp(link: InviteLink, info: InviteInfo, person: NewPerson, keep: Boolean): String {
        val candidate = makeDiary(DiaryLogin(link.address, link.server))
        val (code, joined) = withContext(io) {
            candidate.server()
            val code = candidate.signUp(person)
            // Katılma başarısız olursa davet durur ve girişten sonra yeniden sorulur.
            code to if (info.newFamily) null else try { candidate.joinDiary(link.invite).id } catch (_: DiaryException) { null }
        }
        if (info.newFamily || joined != null) invitation = null
        try {
            enter(candidate, DiaryLogin(link.address, link.server, person.password.takeIf { keep }, person.login), joined)
        } catch (_: DiaryException) {
            // Hesap açıldı ve kod kaybolmamalı; kişi giriş ekranından girer.
            connecting = true
            message = tr("Hesabınız açıldı ama günlük açılamadı. Kullanıcı adınız ve şifrenizle giriş yapın.")
        }
        return code
    }

    /** Hesabı olan kişi davetin sunucusuna girer; katılmayı girişten sonra onaylar. */
    internal suspend fun signInFor(link: InviteLink, name: String, password: String, keep: Boolean) =
        signIn(DiaryLogin(link.address, link.server, password.takeIf { keep }, name.trim()), password, null)

    internal suspend fun look(link: InviteLink): Pair<ServerInfo, InviteInfo?> = withContext(io) {
        val candidate = makeDiary(DiaryLogin(link.address, link.server))
        candidate.server().let { it to if (it.many) candidate.lookAtInvite(link.invite) else null }
    }

    private fun forgetPerson() {
        me = null
        draft = null
        meal = null
        frequent = emptyList()
        advising = false
    }

    /** Günlük sahibi adını değiştirdi; telefon eski adla giriş denemesin. */
    fun ownerRenamed() {
        val next = login?.takeIf { !it.many }?.copy(name = "") ?: return
        if (runCatching { store.save(next) }.isSuccess) login = next
    }

    fun signOut() {
        val current = diary
        forgetPassword()
        job?.cancel()
        clearNotice()
        message = null
        state = DayState.SignedOut
        // Sunucuya ulaşılamazsa oturum orada 30 dakikada kapanır; telefon çerezi her durumda unutur.
        viewModelScope.launch { try { withContext(io) { current?.signOut() } } catch (_: DiaryException) {} }
    }

    /** Adresi, kodu ve şifreyi siler; örnek kipe döner. Silinemezse false döner ve bağlantı kalır. */
    fun disconnect(): Boolean {
        if (busy) return true
        if (!store.delete()) return false
        val current = diary
        viewModelScope.launch { try { withContext(io) { current?.signOut() } } catch (_: DiaryException) {} }
        login = null
        account = null
        diary = sample
        forgetPerson()
        message = null
        load("today")
        return true
    }

    /** Örnek kipte saat sabittir. */
    internal fun now() = if (personal) clock() else (state as? DayState.Loaded)?.view?.now?.let(::instantOf) ?: clock()

    /** Kaydın gideceği yer yok: günlük bağlı değil, örnek sunucu da yok veya yanıt vermiyor. */
    val needsConnection get() = state is DayState.NotConnected || !personal && state is DayState.Failed

    /** [today] doğruysa ekrandaki gün ne olursa olsun bugüne eklenir. */
    fun add(today: Boolean = false, type: EntryType = EntryType.MEAL) {
        openDraft { EntryDraft.new(if (today) turkeyDay(now()) else it.day, now()).copy(type = type) }
        loadFrequent()
    }

    val canAddMeal get() = EntryType.MEAL in entryTypes && state is DayState.Loaded

    /** Bugüne yeni bir öğün açar ve yiyeceğin miktarını sordurur; kayıt oluşturmaz. */
    fun add(pick: FoodPick) {
        if (busy || !canAddMeal) return
        add(today = true)
        submit { meal = MealEstimate(ask { it.foods() }, emptyList(), asked = pick) }
    }

    /** Söylenen kaydın formunu açar. Açılamazsa nedenini döndürür. */
    fun add(said: Command.Entry, text: String): String? {
        if (said.type !in entryTypes && me != null) return tr("Bu kayıt türünü ekleme izniniz yok.")
        if (state is DayState.SignedOut) return tr("Günlüğe giriş yapılmamış. Önce giriş yapın.")
        if (needsConnection) return tr("Önce Günlük sekmesinden kişisel günlüğe bağlanın.")
        if (state !is DayState.Loaded) return tr("Günlük şu an açık değil. Günlük sekmesine bakıp yeniden deneyin.")
        add(today = true, said.type)
        fill(said, text)
        return null
    }

    /** Açık formu söylenenle doldurur; kayıt oluşturmaz. */
    fun dictate(text: String) {
        if (busy || draft == null) return
        heard = null
        when (val command = understand(text)) {
            is Command.Entry -> if (command.type in entryTypes) fill(command, text) else message = tr("Bu kayıt türünü ekleme izniniz yok.")
            is Command.Refused -> message = refusalText(command.why)
            else -> message = tr("\"{0}\" kayıt olarak anlaşılamadı.", text)
        }
    }

    private fun fill(said: Command.Entry, text: String) {
        val next = draft?.fill(said, now()) ?: return
        message = null
        draft = next
        heard = Heard(text, readBack(said, now()))
    }

    fun edit(event: CareEvent) = openDraft { EntryDraft.of(event) }

    /** Öneri gelmezse form onsuz da tamdır; hata gösterilmez. */
    private fun loadFrequent() {
        if (draft == null || !may("meals", "history")) return
        val person = who
        viewModelScope.launch {
            try {
                val list = ask { it.frequentMeals() }
                if (who == person) frequent = list
            } catch (_: DiaryException) {}
        }
    }

    private fun openDraft(make: (DayView) -> EntryDraft) {
        val view = (state as? DayState.Loaded)?.view ?: return
        clearNotice()
        message = null
        heard = null
        val next = make(view)
        draft = if (next.editing || next.type in entryTypes) next else next.copy(type = entryTypes.firstOrNull() ?: return)
    }

    fun advise() {
        clearNotice()
        advising = true
    }

    fun closeAdvice() {
        advising = false
        retry()
    }

    fun change(next: EntryDraft) {
        if (busy) return
        message = null
        heard = null
        draft = next
    }

    /** Sonucu doğrulanamayan kayıt sunucuya ulaşmış olabilir; gün yeniden okunur. */
    fun closeDraft() {
        if (busy) return
        draft = null
        meal = null
        retry()
    }

    fun openMeal() = submit { meal = MealEstimate(ask { it.foods() }, draft?.picks.orEmpty()) }

    fun changeMeal(next: MealEstimate) {
        message = null
        meal = next
    }

    /** Etiket açıkken yalnız etiketi kapatır. */
    fun closeMeal() {
        if (busy) return
        message = null
        if (meal?.label != null) {
            meal = meal?.copy(label = null)
            return
        }
        meal = null
    }

    /** [load] fotoğrafı küçültülmüş JPEG olarak verir; açılamazsa null. Yeni fotoğraf öncekinin sonucunun yerine geçer. */
    fun readPhoto(load: () -> ByteArray?) = submit {
        val jpeg = withContext(io) { load() }
        if (jpeg == null) {
            message = tr("Fotoğraf açılamadı. Başka bir fotoğraf deneyin.")
            return@submit
        }
        meal = meal?.copy(photo = jpeg, picks = meal?.picks.orEmpty().filterNot { it.seen })
        val result = ask { it.readPhoto(jpeg) }
        meal = meal?.let { m -> m.copy(picks = m.picks + result.items.map { FoodPick.of(it, m.table, result.test) }) }
        if (result.items.isEmpty()) message = tr("Fotoğrafta yiyecek bulunamadı. Listeden seçebilirsiniz.")
    }

    fun openLabel() = changeLabel(LabelEntry())

    fun changeLabel(next: LabelEntry) {
        message = null
        meal = meal?.copy(label = next)
    }

    /** [load] etiketi telefonda okur; açılamazsa null. Önceki fotoğrafın sayısı yenisinin yanında kalmaz. */
    fun readLabel(load: () -> LabelPhoto?) = submit {
        val old = meal?.label ?: return@submit
        val empty = old.copy(draft = LabelDraft(old.draft.name), reading = null, strip = null)
        meal = meal?.copy(label = empty)
        val (reading, strip) = withContext(io) { load()?.let { photo -> readLabel(photo.words).let { it to photo.strip(it) } } } ?: run {
            message = tr("Fotoğraf okunamadı. Başka bir fotoğraf deneyin veya değerleri etikete bakıp yazın.")
            return@submit
        }
        meal = meal?.copy(label = empty.copy(draft = reading?.let(empty.draft::filled) ?: empty.draft, reading = reading, strip = strip))
        if (reading?.carbs?.any == null) message = tr("Karbonhidrat sayısı okunamadı. Etikete bakıp yazın veya daha yakından, düz ve aydınlık bir fotoğraf çekin.")
    }

    /** Kişinin etiketle karşılaştırıp onayladığı besini tahmine katar; isterse besinlerine kaydeder. */
    fun addLabel() = submit {
        val label = meal?.label ?: return@submit
        val own = label.draft.toFood()
        if (label.keep) ask { it.saveFood(label.id, own) }
        meal = meal?.let { m ->
            val food = Food(label.id, own.name, own.carbsPer100g, m.table.labelMargin, listOfNotNull(own.portion?.let { Portion(tr("porsiyon"), it) }), own.measure, own = label.keep)
            m.copy(table = if (label.keep) m.table.with(food) else m.table, picks = m.picks + FoodPick.of(food), label = null)
        }
    }

    fun deleteFood(food: Food) = submit {
        ask { it.deleteFood(food.id) }
        meal = meal?.let { it.copy(table = it.table.without(food.id)) }
    }

    /** Tahmini forma yazar; kaydı kullanıcı ayrıca onaylar. */
    fun useMeal() {
        val meal = meal ?: return
        val estimate = meal.picks.total(meal.table) ?: return
        if (busy) return
        message = null
        draft = draft?.with(meal.picks, estimate)
        this.meal = null
    }

    fun save() {
        val draft = draft ?: return
        submit {
            val entry = draft.toEntry(if (state is DayState.Loaded) now() else clock())
            ask { it.saveEntry(draft.id, entry) }
            this.draft = null
            savedId = draft.id
            show(if (draft.date == (state as? DayState.Loaded)?.view?.today) "today" else draft.date)
        }
    }

    fun delete() {
        val draft = draft ?: return
        submit {
            ask { it.deleteEntry(draft.id) }
            this.draft = null
            deleted = true
            retry()
        }
    }

    private fun submit(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: InvalidEntry) {
                message = e.message
            } catch (e: DiaryException) {
                // Giriş formundaki yanlış şifre formu kapatmaz.
                if (connecting || !signedOut(e)) message = e.message
            } finally {
                busy = false
            }
        }
    }

    private fun clearNotice() {
        savedId = null
        deleted = false
    }

    /** Başarılıysa gün yeniden yüklenir; toplam yalnız arka uçta hesaplanır. */
    suspend fun setSeparate(id: String, choice: SeparateChoice): Boolean {
        try {
            ask { it.setSeparate(id, choice.otherId, choice.separate) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DiaryException) {
            signedOut(e)
            return false
        }
        clearNotice()
        retry()
        return true
    }
}
