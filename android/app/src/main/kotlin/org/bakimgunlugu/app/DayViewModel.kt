package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.CareEvent
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DiaryClient
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.EntryDraft
import org.bakimgunlugu.core.FoodPick
import org.bakimgunlugu.core.FoodTable
import org.bakimgunlugu.core.InvalidEntry
import org.bakimgunlugu.core.SeparateChoice
import org.bakimgunlugu.core.instantOf
import org.bakimgunlugu.core.savedText
import org.bakimgunlugu.core.total
import org.bakimgunlugu.core.turkeyDay

sealed interface DayState {
    data object Loading : DayState
    data class Failed(val message: String) : DayState
    data class Loaded(val view: DayView) : DayState
    /** Kişisel günlüğün oturumu yok; şifre istenir. */
    data object SignedOut : DayState
}

/** Karbonhidrat tahmininde seçilenler. [photo] son çekilen, küçültülmüş fotoğraftır; yalnız bellektedir. */
class MealEstimate(val table: FoodTable, val picks: List<FoodPick> = emptyList(), val photo: ByteArray? = null) {
    fun copy(picks: List<FoodPick> = this.picks, photo: ByteArray? = this.photo) = MealEstimate(table, picks, photo)
}

/** Örnek günlük veya bağlanılan kişisel günlük. Durum yalnız ana iş parçacığında değişir. */
class DayViewModel(
    private val store: CredentialStore<DiaryLogin>,
    private val sample: Diary = DiaryClient(BuildConfig.API_URL),
    private val makeDiary: (DiaryLogin) -> Diary = { it.makeDiary() },
    private val clock: () -> Instant = Instant::now,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    /** Yoksa örnek kiptir. */
    var login by mutableStateOf(store.load())
        private set
    val personal get() = login != null
    /** Bağlanılan sunucu; başka sunucudan okunan bakım verisi gösterilmesin diye değişimi izlenir. */
    var diary by mutableStateOf(login?.let(makeDiary) ?: sample)
        private set

    var state by mutableStateOf<DayState>(DayState.Loading)
        private set
    private var requested = "today"
    private var job: Job? = null
    private var fetchedAt = Instant.EPOCH

    /** Bağlanma formu açık. */
    var connecting by mutableStateOf(false)
        private set
    /** Açık kayıt formu. Oturum kapansa da yazılanlar durur. */
    var draft by mutableStateOf<EntryDraft?>(null)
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
    /** Şu anki durum önerisi açık. */
    var advising by mutableStateOf(false)
        private set
    val formOpen get() = connecting || draft != null || advising || state is DayState.SignedOut

    private var savedId by mutableStateOf<String?>(null)
    private var deleted by mutableStateOf(false)
    val noticeText: String?
        get() = if (deleted) "Kayıt silindi." else (state as? DayState.Loaded)?.view?.events?.firstOrNull { it.id == savedId }?.let(::savedText)

    init { load("today") }

    /** Yeni gün istenince eski veri hemen kaldırılır; yanlış tarih altında görünmez. */
    fun load(day: String) {
        clearNotice()
        show(day)
    }

    fun retry() = show(requested)

    private fun show(day: String) {
        requested = day
        job?.cancel()
        state = DayState.Loading
        fetch()
    }

    /** Bir dakikadan eskiyse ekrandaki günü yerinde yeniler; yenilenemezse eski değer güncel gibi kalmasın diye hata gösterilir. */
    fun refresh() {
        val stale = Duration.between(fetchedAt, clock()).abs() >= Duration.ofMinutes(1)
        if (stale && state is DayState.Loaded && job?.isActive != true) fetch()
    }

    private fun fetch() {
        val day = requested
        fetchedAt = clock()
        job = viewModelScope.launch {
            try {
                state = DayState.Loaded(ask { it.day(day) })
            } catch (e: DiaryException) {
                if (!signedOut(e)) state = DayState.Failed(e.message)
            }
        }
    }

    /** Oturum kapandıysa ve şifre saklıysa bir kez yeniden giriş yapıp isteği yineler. */
    private suspend fun <T> ask(action: (Diary) -> T): T {
        val current = diary
        val password = login?.password
        return withContext(io) {
            try {
                action(current)
            } catch (e: DiaryException) {
                if (e.problem != DiaryProblem.SIGNED_OUT || password == null) throw e
                current.signIn(password)
                action(current)
            }
        }
    }

    /** Rapor ve ölçüm aktarma gibi günlük ekranı dışındaki istekler. Oturum kapandıysa giriş istenir ve hata yine fırlatılır. */
    suspend fun <T> request(action: (Diary) -> T): T =
        try {
            ask(action)
        } catch (e: DiaryException) {
            signedOut(e)
            throw e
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
        if (!busy) connecting = false
    }

    fun connect(address: String, code: String, password: String, keep: Boolean) = submit {
        signIn(DiaryLogin.parse(address, code, password.takeIf { keep }), password)
    }

    fun signIn(password: String, keep: Boolean) {
        val login = login ?: return
        submit { signIn(login.copy(password = password.takeIf { keep }), password) }
    }

    /** Giriş önce sunucuda denenir; yalnız kabul edilirse saklanır. */
    private suspend fun signIn(newLogin: DiaryLogin, password: String) {
        val candidate = makeDiary(newLogin)
        withContext(io) { candidate.signIn(password) }
        try {
            store.save(newLogin)
        } catch (e: Exception) {
            message = "Bağlantı bu telefona kaydedilemedi. Yeniden deneyin."
            return
        }
        login = newLogin
        diary = candidate
        connecting = false
        retry()
    }

    fun signOut() {
        val current = diary
        forgetPassword()
        job?.cancel()
        clearNotice()
        message = null
        state = DayState.SignedOut
        // Sunucuya ulaşılamazsa oturum orada 30 dakikada kapanır; telefon çerezi her durumda unutur.
        viewModelScope.launch { try { withContext(io) { current.signOut() } } catch (_: DiaryException) {} }
    }

    /** Adresi, kodu ve şifreyi siler; örnek kipe döner. Silinemezse false döner ve bağlantı kalır. */
    fun disconnect(): Boolean {
        if (busy) return true
        if (!store.delete()) return false
        val current = diary
        viewModelScope.launch { try { withContext(io) { current.signOut() } } catch (_: DiaryException) {} }
        login = null
        diary = sample
        draft = null
        meal = null
        advising = false
        message = null
        load("today")
        return true
    }

    /** Örnek kipte saat sabittir. */
    private fun now() = if (personal) clock() else instantOf((state as DayState.Loaded).view.now)

    /** [today] doğruysa ekrandaki gün ne olursa olsun bugüne eklenir. */
    fun add(today: Boolean = false) = openDraft { EntryDraft.new(if (today) turkeyDay(now()) else it.day, now()) }
    fun edit(event: CareEvent) = openDraft { EntryDraft.of(event) }

    private fun openDraft(make: (DayView) -> EntryDraft) {
        val view = (state as? DayState.Loaded)?.view ?: return
        clearNotice()
        message = null
        draft = make(view)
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
        draft = next
    }

    /** Sonucu doğrulanamayan kayıt sunucuya ulaşmış olabilir; gün yeniden okunur. */
    fun closeDraft() {
        if (busy) return
        draft = null
        meal = null
        retry()
    }

    fun openMeal() = submit { meal = MealEstimate(ask { it.foods() }) }

    fun changeMeal(next: MealEstimate) {
        message = null
        meal = next
    }

    fun closeMeal() {
        if (busy) return
        message = null
        meal = null
    }

    /** [load] fotoğrafı küçültülmüş JPEG olarak verir; açılamazsa null. Yeni fotoğraf öncekinin sonucunun yerine geçer. */
    fun readPhoto(load: () -> ByteArray?) = submit {
        val jpeg = withContext(io) { load() }
        if (jpeg == null) {
            message = "Fotoğraf açılamadı. Başka bir fotoğraf deneyin."
            return@submit
        }
        meal = meal?.copy(photo = jpeg, picks = meal?.picks.orEmpty().filterNot { it.seen })
        val result = ask { it.readPhoto(jpeg) }
        meal = meal?.let { m -> m.copy(picks = m.picks + result.items.map { FoodPick.of(it, m.table, result.test) }) }
        if (result.items.isEmpty()) message = "Fotoğrafta yiyecek bulunamadı. Listeden seçebilirsiniz."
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
