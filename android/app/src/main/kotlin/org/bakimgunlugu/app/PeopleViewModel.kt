package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.InviteInfo
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.NewPerson
import org.bakimgunlugu.core.ServerInfo
import org.bakimgunlugu.core.tr

/** Birden çok günlüklü sunucuda davet, hesap ve günlük seçimi. Yetkiyi sunucu denetler. */
class PeopleViewModel(val day: DayViewModel) : ViewModel() {
    enum class Page { ACCOUNT, CREATE, CODE }

    /** Açık olan hesap sayfası; null ise günlüğün kendisi görünür. */
    var page by mutableStateOf<Page?>(null)
        private set
    /** Yeni hesabın kurtarma kodu; kişi kaydettiğini söyleyene kadar durur ve telefona yazılmaz. */
    var recoveryCode by mutableStateOf<String?>(null)
        private set
    /** Davetin ne için olduğu ve sunucunun aydınlatma metniyle giriş yolları. */
    var invited by mutableStateOf<Pair<InviteInfo, ServerInfo>?>(null)
        private set
    /** Davet açılamadı. */
    var refused by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null
    private var formShown: InviteLink? = null

    private val signedIn get() = day.login?.many == true && day.state !is DayState.SignedOut
    /** Davet, bu telefondaki açık hesapla kabul edilebilir. */
    val hasAccount get() = signedIn && day.invitation?.address == day.login?.address
    /** Sekmelerin yerine bu ekranlar açılır. */
    val covers get() = recoveryCode != null || day.signIn.open || day.invitation != null && !day.connecting || page != null && signedIn || day.state is DayState.Choosing || day.state is DayState.Consent

    fun show(next: Page?) {
        if (busy) return
        message = null
        page = next
        if (next == Page.ACCOUNT) submit { day.loadAccount() }
    }

    /** Bağlantıyla gelen davet. Evdeki sunucuda ve tek günlüklü sunucuda bilinen bağlanma formu dolu açılır. */
    fun receive(link: InviteLink) {
        page = null
        // Web'den gelen bağlantıda evdeki sunucunun güvenlik kodu yazmaz.
        val known = day.login?.takeIf { it.address == link.address }
        day.invitation = if (known != null && link.server.isEmpty()) link.copy(server = known.code) else link
    }

    fun drop() {
        if (busy) return
        job?.cancel()
        day.invitation = null
        invited = null
        refused = null
        message = null
    }

    /** Davetin ne olduğunu sunucuya sorar. */
    fun look() {
        val link = day.invitation ?: return
        job?.cancel()
        invited = null
        refused = null
        message = null
        val login = day.login
        if (login != null && login.address != link.address) {
            refused = tr("Bu telefon başka bir sunucuya bağlı: {0}. Daveti kullanmak için önce Günlük sekmesinin altından bağlantıyı kaldırın, sonra daveti yeniden açın.", login.address)
            return
        }
        // Android ev ağı izni bağlanma formunda istenir.
        // Oradan geri gelen davet kişisel hesap ister ve izin artık verilmiştir.
        if (link.server.isNotEmpty() && login == null && link != formShown) {
            formShown = link
            return day.openConnect()
        }
        job = viewModelScope.launch {
            try {
                val (server, info) = day.look(link)
                if (info != null) invited = info to server
                else if (login == null) day.openConnect()
                else refused = tr("Bu telefon davetin sunucusuna zaten bağlı.")
            } catch (e: DiaryException) {
                refused = e.message
            }
        }
    }

    fun signUp(name: String, login: String, password: String, keep: Boolean) = submit {
        val link = day.invitation ?: return@submit
        val (info, server) = invited ?: return@submit
        recoveryCode = day.signUp(link, info, NewPerson(link.invite, login.trim(), name.trim(), password, server.consent?.version), keep)
    }

    fun signIn(login: String, password: String, keep: Boolean) = submit { day.signInFor(day.invitation ?: return@submit, login, password, keep) }

    fun join() = submit {
        val link = day.invitation ?: return@submit
        val joined = day.request { it.joinDiary(link.invite) }
        day.invitation = null
        invited = null
        day.loadAccount()
        day.openDiary(joined)
    }

    fun saved() { recoveryCode = null }

    fun create(person: String) = submit {
        val made = day.request { it.createDiary(person.trim()) }
        day.loadAccount()
        page = null
        day.openDiary(made)
    }

    fun open(diary: org.bakimgunlugu.core.DiaryChoice?) {
        if (!busy && day.openDiary(diary)) page = null
    }

    fun consent(version: String) = submit {
        day.request { it.giveConsent(version) }
        day.retry()
    }

    private fun submit(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: DiaryException) {
                message = e.message
            } finally {
                busy = false
            }
        }
    }
}
