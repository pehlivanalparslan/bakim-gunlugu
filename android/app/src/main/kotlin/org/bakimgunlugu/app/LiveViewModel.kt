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
import org.bakimgunlugu.core.LibreLogin
import org.bakimgunlugu.core.NightscoutLogin
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.nextPoll
import org.bakimgunlugu.core.tr

private const val DAY_MINUTES = 1440

/** Bağlı kaynağın verisi ve giriş formunun durumu. Kayıt yalnız ana iş parçacığında değişir; işlemler yarışmaz. */
class LiveViewModel(
    private val store: CredentialStore<SavedSource>,
    private val makeSource: (SourceLogin) -> GlucoseSource = { it.makeSource() },
    private val librePeople: (email: String, password: String) -> List<LibreLogin> = { email, password -> LibreLogin.signIn(email, password) },
    val io: CoroutineDispatcher = Dispatchers.IO,
    /** Giriş veya son ölçüm değişti; bildirim ve bileşen yenilenir. */
    private val onChange: () -> Unit = {},
) : ViewModel() {
    var login by mutableStateOf<SourceLogin?>(null)
        private set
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
    /** Ölçümler kişisel günlüğe de kaydedilir. Yalnız bu hesap içindir; hesap değişince kapanır. */
    var toDiary by mutableStateOf(false)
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
    var showInsulin by mutableStateOf(false)

    var signingIn by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    /** Libre hesabı birden çok kişiyi takip ediyorsa seçim için gösterilir. */
    var people by mutableStateOf(emptyList<LibreLogin>())
        private set

    init {
        store.load()?.let {
            use(it.login, makeSource(it.login))
            error = it.rejected
            toDiary = it.toDiary
            historySent = it.historySent
            insulinSentTo = it.insulinSentTo?.let(Instant::ofEpochSecond)
        }
    }

    private fun use(newLogin: SourceLogin?, newSource: GlucoseSource?) {
        login = newLogin
        source = newSource
        readings = emptyList()
        error = null
        loaded = false
        failures = 0
        insulin = null
        insulinReadAt = null
        insulinError = null
        showInsulin = false
        toDiary = false
        historySent = false
        insulinSentTo = null
    }

    /** Saklanamazsa seçim değişmez. */
    fun saveToDiary(on: Boolean) {
        val login = login ?: return
        val saved = store.load()?.takeIf { it.login == login } ?: SavedSource(login, error?.takeIf { it.needsSignIn })
        if (runCatching { store.save(saved.copy(toDiary = on, historySent = historySent, insulinSentTo = insulinSentTo?.epochSecond)) }.isSuccess) toDiary = on
    }

    fun markHistorySent() {
        historySent = true
        saveToDiary(toDiary)
    }

    fun markInsulinSent(until: Instant) {
        insulinSentTo = until
        saveToDiary(toDiary)
    }

    fun openSignIn() {
        formChanged()
        signingIn = true
    }

    fun closeSignIn() {
        if (!busy) signingIn = false
    }

    /** Hata ve kişi listesi girilen bilgiye aittir; bilgi değişince geçersizdir. */
    fun formChanged() {
        message = null
        people = emptyList()
    }

    fun connect(login: SourceLogin) = attempt(login.vendor) { signIn(login) }

    /** Hesap tek kişiyi takip ediyorsa bağlanır; birden çok kişi varsa seçim ister. */
    fun connectLibre(email: String, password: String) = attempt(Vendor.LIBRE) {
        val found = withContext(io) { librePeople(email, password) }
        if (found.size == 1) signIn(found.single()) else people = found
    }

    fun connectNightscout(site: String, token: String) {
        val login = NightscoutLogin.parse(site, token)
        if (login != null) connect(login) else message = tr("Site adresi geçerli değil. Adres https:// ile başlamalı.")
    }

    private fun attempt(vendor: Vendor, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                message = e.error.text(vendor)
            } catch (e: Exception) {
                message = tr("Giriş bu telefona kaydedilemedi. Yeniden deneyin.")
            } finally {
                busy = false
            }
        }
    }

    /** Giriş önce kaynakta denenir; yalnız kabul edilirse saklanır. */
    private suspend fun signIn(newLogin: SourceLogin) {
        val candidate = makeSource(newLogin)
        val first = withContext(io) { candidate.readings(DAY_MINUTES) }
        // Aynı hesaba yeniden girişte seçim korunur; başka kişinin verisi günlüğe kendiliğinden karışmaz.
        val same = login?.let { it.vendor == newLogin.vendor && it.account == newLogin.account && it.person == newLogin.person } == true
        val saved = SavedSource(newLogin, toDiary = same && toDiary, historySent = same && historySent,
            insulinSentTo = insulinSentTo?.epochSecond?.takeIf { same }).received(first.lastOrNull(), Instant.now())
        store.save(saved)
        use(newLogin, candidate)
        toDiary = saved.toDiary
        historySent = saved.historySent
        insulinSentTo = saved.insulinSentTo?.let(Instant::ofEpochSecond)
        readings = first
        loaded = true
        signingIn = false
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
            delay(nextPoll(readings.lastOrNull()?.time, Instant.now(), failures).toMillis())
        }
    }
}
