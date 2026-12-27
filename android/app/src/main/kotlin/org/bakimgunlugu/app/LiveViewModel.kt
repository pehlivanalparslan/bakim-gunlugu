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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.InsulinLog
import org.bakimgunlugu.core.InsulinSource
import org.bakimgunlugu.core.LoopStatus
import org.bakimgunlugu.core.LoopStatusSource
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceDraft
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.connectionResult
import org.bakimgunlugu.core.findPeople
import org.bakimgunlugu.core.nextPoll
import org.bakimgunlugu.core.tr

private const val DAY_MINUTES = 1440

/** Bağlı kaynağın verisi ve giriş formunun durumu. Kayıt yalnız ana iş parçacığında değişir; işlemler yarışmaz. */
class LiveViewModel(
    private val store: CredentialStore<SavedSource>,
    private val makeSource: (SourceLogin) -> GlucoseSource = { it.makeSource() },
    private val askPeople: (SourceDraft.Request.People) -> List<SourceLogin> = { findPeople(it) },
    val io: CoroutineDispatcher = Dispatchers.IO,
    /** Giriş veya son ölçüm değişti; bildirim ve bileşen yenilenir. */
    private val onChange: () -> Unit = {},
) : ViewModel() {
    var login by mutableStateOf<SourceLogin?>(null)
        private set
    /** Kişinin bağlantı ekranında yazdığı ad. */
    private var name by mutableStateOf<String?>(null)
    /** Değerin yanında yazan ad; yazılmadıysa kaynağın verdiği ad. */
    val person get() = name ?: login?.person
    /** Her bağlanmada yenidir; aynı bilgilerle yeniden girişte de sorgulama baştan başlar. */
    var source by mutableStateOf<GlucoseSource?>(null)
        private set
    var readings by mutableStateOf(emptyList<GlucoseReading>())
        private set
    var error by mutableStateOf<SourceError?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    private var failures = 0
    /** Ölçümleri kişisel günlüğe kaydetme seçimi; null ise seçilmedi. Yalnız bu hesap içindir; hesap değişince kapanır. */
    var toDiary by mutableStateOf<Boolean?>(null)
        private set
    /** Birden çok günlüklü sunucuda ölçümlerin yazılacağı tek günlük. */
    var toWhom by mutableStateOf<String?>(null)
        private set
    var historySent = false
        private set
    var insulinSentTo: Instant? = null
        private set

    val readsInsulin get() = source is InsulinSource
    /** Son okunan insülin kayıtları; telefona yazılmaz. */
    var insulin by mutableStateOf<InsulinLog?>(null)
        private set
    var insulinReadAt by mutableStateOf<Instant?>(null)
        private set
    /** Şeker okunurken insülin okunamayabilir; ayrı gösterilir. */
    var insulinError by mutableStateOf<SourceError?>(null)
        private set
    val readsLoop get() = source is LoopStatusSource
    var loop by mutableStateOf<LoopStatus?>(null)
        private set
    private var loopReadAt: Instant? = null
    var loopError by mutableStateOf<SourceError?>(null)
        private set
    var showInsulin by mutableStateOf(false)
    /** Başucunda açık duran siyah ekran. */
    var showNight by mutableStateOf(false)

    var signingIn by mutableStateOf(false)
        private set
    /** Şifre içerir; yalnız bellektedir ve form kapanınca silinir. */
    var draft by mutableStateOf(SourceDraft.of(null))
        private set
    /** Yeni bağlantıda önce kaynak seçilir. */
    var choosingVendor by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var checking by mutableStateOf(false)
        private set
    /** Başarılı bağlantı denemesinin sonucu. */
    var checked by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    /** Takip hesabı birden çok kişiyi takip ediyorsa seçim için gösterilir. */
    var people by mutableStateOf(emptyList<SourceLogin>())
        private set

    init {
        store.load()?.let {
            use(it.login, makeSource(it.login))
            name = it.name
            error = it.rejected
            toDiary = it.toDiary
            toWhom = it.diary
            historySent = it.historySent
            insulinSentTo = it.insulinSentTo?.let(Instant::ofEpochSecond)
        }
    }

    private fun use(newLogin: SourceLogin?, newSource: GlucoseSource?) {
        login = newLogin
        name = null
        source = newSource
        readings = emptyList()
        error = null
        loaded = false
        failures = 0
        insulin = null
        insulinReadAt = null
        insulinError = null
        loop = null
        loopReadAt = null
        loopError = null
        showInsulin = false
        showNight = false
        toDiary = null
        toWhom = null
        historySent = false
        insulinSentTo = null
    }

    /** Saklanamazsa seçim değişmez. */
    fun saveToDiary(on: Boolean?, whom: String? = toWhom) {
        val login = login ?: return
        val saved = store.load()?.takeIf { it.login == login } ?: SavedSource(login, error?.takeIf { it.needsSignIn }, name = name)
        if (whom != toWhom) {
            // Yeni günlük eski kayıtları almadı.
            historySent = false
            insulinSentTo = null
        }
        if (runCatching { store.save(saved.copy(toDiary = on, diary = whom, historySent = historySent, insulinSentTo = insulinSentTo?.epochSecond)) }.isSuccess) {
            toDiary = on
            toWhom = whom
        }
    }

    fun markHistorySent() {
        historySent = true
        saveToDiary(toDiary)
    }

    fun markInsulinSent(until: Instant) {
        insulinSentTo = until
        saveToDiary(toDiary)
    }

    /** Bağlıyken form, şu anki bağlantının bilgileriyle dolu açılır. */
    fun openSignIn() {
        draft = SourceDraft.of(login?.let { SavedSource(it, error, name = name) })
        choosingVendor = login == null
        clearOutcome()
        signingIn = true
    }

    fun closeSignIn() {
        if (busy) return
        signingIn = false
        draft = SourceDraft.of(null)
    }

    fun changeVendor() {
        choosingVendor = true
    }

    /** Bağlantı yokken seçim ekranının gerisi yoktur; form kapanır. */
    fun closeVendors() {
        if (login == null) closeSignIn() else choosingVendor = false
    }

    fun choose(vendor: Vendor) {
        edit(draft.choose(vendor))
        choosingVendor = false
    }

    fun edit(changed: SourceDraft) {
        // Sonuç, hata ve kişi listesi girilen hesaba aittir; ad değişince geçerli kalır.
        if (changed.copy(name = draft.name) != draft) clearOutcome()
        draft = changed
    }

    private fun clearOutcome() {
        message = null
        checked = null
        people = emptyList()
    }

    fun save() = attempt { requested()?.let { connect(it) } }

    /** Girişi kaynakta dener; hiçbir şey saklanmaz ve şu anki bağlantı değişmez. */
    fun check() {
        checking = true
        attempt {
            requested()?.let { login ->
                val found = withContext(io) { makeSource(login).readings(DAY_MINUTES) }
                checked = connectionResult(found, login.vendor, Instant.now())
            }
        }
    }

    fun choosePerson(person: SourceLogin) = attempt { connect(person) }

    /** null dönerse kişinin önce adresi düzeltmesi veya listeden birini seçmesi gerekir. */
    private suspend fun requested(): SourceLogin? = when (val request = draft.request) {
        is SourceDraft.Request.Login -> request.login
        SourceDraft.Request.InvalidSite -> {
            message = tr("Site adresi geçerli değil. Adres https:// ile başlamalı.")
            null
        }
        is SourceDraft.Request.People -> {
            val found = withContext(io) { askPeople(request) }
            if (found.size > 1) people = found
            found.singleOrNull()
        }
    }

    private fun attempt(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        checked = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                message = e.error.text(draft.vendor)
            } catch (e: Exception) {
                message = tr("Giriş bu telefona kaydedilemedi. Yeniden deneyin.")
            } finally {
                busy = false
                checking = false
            }
        }
    }

    private suspend fun connect(newLogin: SourceLogin) {
        val newName = draft.chosenName(newLogin)
        // Yalnız ad değiştiyse kaynağa yeniden giriş yapılmaz.
        if (newLogin == login && error?.needsSignIn != true) {
            store.save((store.load()?.takeIf { it.login == newLogin } ?: SavedSource(newLogin)).copy(name = newName))
            name = newName
            onChange()
        } else {
            signIn(newLogin, newName)
        }
        signingIn = false
        draft = SourceDraft.of(null)
    }

    /** Giriş önce kaynakta denenir; yalnız kabul edilirse saklanır. */
    private suspend fun signIn(newLogin: SourceLogin, newName: String?) {
        val candidate = makeSource(newLogin)
        val first = withContext(io) { candidate.readings(DAY_MINUTES) }
        // Aynı hesaba yeniden girişte seçim korunur; başka kişinin verisi günlüğe kendiliğinden karışmaz.
        val same = login?.let { it.vendor == newLogin.vendor && it.account == newLogin.account && it.person == newLogin.person } == true
        val saved = SavedSource(newLogin, toDiary = if (same) toDiary else if (login == null) null else false, diary = toWhom.takeIf { same }, historySent = same && historySent,
            insulinSentTo = insulinSentTo?.epochSecond?.takeIf { same }, name = newName).received(first.lastOrNull(), Instant.now())
        store.save(saved)
        use(newLogin, candidate)
        name = newName
        toDiary = saved.toDiary
        toWhom = saved.diary
        historySent = saved.historySent
        insulinSentTo = saved.insulinSentTo?.let(Instant::ofEpochSecond)
        readings = first
        loaded = true
        onChange()
    }

    /** Giriş bilgisi silinemezse false döner ve bağlantı kalır. */
    fun signOut(): Boolean {
        if (!store.delete()) return false
        use(null, null)
        onChange()
        return true
    }

    /** Elle yenileme: insülin de beklemeden yeniden okunur. */
    fun refreshNow() {
        viewModelScope.launch {
            refresh()
            refreshInsulin()
            refreshLoop()
        }
    }

    private suspend fun refreshInsulin() {
        val current = source as? InsulinSource ?: return
        if (error?.needsSignIn == true) return
        try {
            val latest = withContext(io) { Instant.now().let { current.insulin(it.minusSeconds(DAY_MINUTES * 60L), it) } }
            if (current !== source) return
            insulin = latest
            insulinReadAt = Instant.now()
            insulinError = null
        } catch (e: SourceException) {
            if (current === source) insulinError = e.error
        }
    }

    private suspend fun refreshLoop() {
        val current = source as? LoopStatusSource ?: return
        if (error?.needsSignIn == true) return
        try {
            val latest = withContext(io) { current.loopStatus(Instant.now()) }
            if (current !== source) return
            loop = latest
            loopReadAt = Instant.now()
            loopError = null
        } catch (e: SourceException) {
            if (current === source) loopError = e.error
        }
    }

    private val loopDue get() = loopError?.needsSignIn != true &&
        loopReadAt.let { it == null || Duration.between(it, Instant.now()) > Duration.ofMinutes(4) }

    /** İnsülin 5 dakikada bir okunur. İzin verilmediyse kendiliğinden yeniden denenmez. */
    private val insulinDue get() = insulinError?.needsSignIn != true &&
        insulinReadAt.let { it == null || Duration.between(it, Instant.now()) > Duration.ofMinutes(4) }

    private suspend fun refresh() {
        val current = source ?: return
        if (refreshing) return
        refreshing = true
        try {
            val latest = withContext(io) { current.readings(DAY_MINUTES) }
            // Bu sırada çıkış yapıldıysa veya hesap değiştiyse eski hesabın verisi gösterilmez.
            if (current !== source) return
            // Elle yenileme başarılı olduysa giriş yeniden geçerlidir.
            if (error?.needsSignIn == true || latest.lastOrNull() != readings.lastOrNull()) {
                save { it.copy(rejected = null).received(latest.lastOrNull(), Instant.now()) }
            }
            readings = latest
            error = null
            loaded = true
            failures = 0
        } catch (e: SourceException) {
            if (current !== source) return
            error = e.error
            failures += 1
            if (e.error.needsSignIn) save { it.copy(rejected = e.error) }
        } finally {
            refreshing = false
        }
    }

    private fun save(change: (SavedSource) -> SavedSource) {
        store.update(login ?: return, change)
        onChange()
    }

    /** Ekran açıkken çalışır; ekran kapanınca iptal edilir. */
    suspend fun poll() {
        while (source != null && error?.needsSignIn != true) {
            refresh()
            if (insulinDue) refreshInsulin()
            if (loopDue) refreshLoop()
            delay(nextPoll(readings.lastOrNull()?.time, Instant.now(), failures).toMillis())
        }
    }
}
