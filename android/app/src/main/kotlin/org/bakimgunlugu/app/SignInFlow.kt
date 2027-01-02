package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.ProofResult
import org.bakimgunlugu.core.ProvenPerson
import org.bakimgunlugu.core.ServerInfo
import org.bakimgunlugu.core.SignInProvider
import org.bakimgunlugu.core.SignInReturn
import org.bakimgunlugu.core.SignInTicket
import org.bakimgunlugu.core.SignInWays
import org.bakimgunlugu.core.challengeOf
import org.bakimgunlugu.core.newVerifier
import org.bakimgunlugu.core.tr

/** Girilen sunucu ve varsa davet kodu. [server]: evdeki sunucunun güvenlik kodu, bulutta boş. */
@Serializable
data class SignInPlace(val address: String, val server: String, val invite: String? = null)

/** Kişi tarayıcıdayken telefon uygulamayı kapatabilir; dönüşte giriş kaldığı yerden sürsün diye şifreli saklanır. */
@Serializable
data class SignInWait(val place: SignInPlace, val verifier: String, val keep: Boolean)

/**
 * Google, Apple ve e-postayla giriş, kayıt ve şifre yenileme. Google ve Apple telefonun tarayıcısında açılır; şifreleri uygulamadan geçmez.
 * Yetkiyi ve kimliği sunucu denetler.
 */
class SignInFlow(private val day: DayViewModel, private val store: CredentialStore<SignInWait>?, private val scope: CoroutineScope) {
    enum class Step { WAYS, EMAIL, CODE, CHECKING, NEW, RESET, RECOVERY }

    /** null ise bu ekranlar kapalıdır. */
    var step by mutableStateOf<Step?>(null)
        private set
    val open get() = step != null
    var place by mutableStateOf<SignInPlace?>(null)
        private set
    /** [place] sunucusunun söyledikleri. */
    var server by mutableStateOf<ServerInfo?>(null)
        private set
    /** Bağlı olunan sunucunun yolları; giriş ekranında düğme olarak görünür. */
    var ways by mutableStateOf<SignInWays?>(null)
        private set
    /** Google veya Apple ile girişten sonra telefonda anahtar saklanır. */
    var keep by mutableStateOf(true)
    var email by mutableStateOf("")
        private set
    var result by mutableStateOf<ProofResult?>(null)
        private set
    var recoveryCode by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var proof: SignInTicket? = null
    private var wait: SignInWait? = null

    /** Ulaşılamazsa düğmeler görünmez; şifreyle giriş yine nedenini söyler. */
    suspend fun findWays(login: DiaryLogin) {
        ways = try { day.at(login.address, login.code) { _, info -> info.ways }.second } catch (_: DiaryException) { null }
    }

    /** Elle yazılan adresteki sunucunun yollarını sorar. */
    fun look(address: String, code: String) {
        val login = try { DiaryLogin.parse(address, code, null) } catch (e: DiaryException) { return day.openConnect(e.message) }
        begin(SignInPlace(login.address, login.code), Step.WAYS)
    }

    private fun begin(place: SignInPlace, step: Step, problem: String? = null) {
        if (busy) return
        this.place = place
        this.step = step
        server = null
        result = null
        proof = null
        email = ""
        message = problem
        load()
    }

    fun load() = run { place ->
        server = day.at(place.address, place.server) { _, info -> info }.second
    }

    fun close() {
        if (busy || step == Step.RECOVERY) return
        end()
    }

    private fun end() {
        step = null
        place = null
        server = null
        result = null
        proof = null
        message = null
    }

    /** Sayfanın adresini alır; tarayıcıyı ekran açar ve açılamadıysa [open] false döndürür. */
    fun startWith(provider: SignInProvider, place: SignInPlace, open: (String) -> Boolean) {
        if (busy) return
        this.place = place
        run {
            val verifier = newVerifier()
            val url = day.at(place.address, place.server) { diary, _ -> diary.startWith(provider, challengeOf(verifier)) }.second
            val waiting = SignInWait(place, verifier, keep)
            wait = waiting
            // Saklanamazsa giriş yalnız uygulama kapanmadan dönülürse tamamlanır.
            runCatching { store?.save(waiting) }
            if (!open(url)) message = tr("Bu telefonda sayfayı açacak tarayıcı bulunamadı.")
        }
    }

    /** Tarayıcıdan dönüş. Bu telefonda başlamamış girişin bağlantısı yok sayılır. */
    fun returned(back: SignInReturn) {
        val waiting = wait ?: store?.load() ?: return
        wait = null
        store?.delete()
        if (busy) return
        val (place, verifier, keep) = waiting
        this.keep = keep
        // Uygulama bu arada kapandıysa davet de geri gelir.
        if (place.invite != null && day.invitation == null) day.invitation = InviteLink(place.address, place.server, place.invite)
        val ticket = back.ticket ?: return begin(place, Step.WAYS, SignInReturn.text(back.error))
        this.place = place
        step = Step.CHECKING
        check(SignInTicket(ticket, verifier))
    }

    private fun check(ticket: SignInTicket) = run { place ->
        proof = ticket
        var info: ServerInfo? = null
        val (candidate, found) = try {
            day.at(place.address, place.server) { diary, server -> info = server; diary.useProof(ticket, keep) }
        } catch (e: DiaryException) {
            step = Step.WAYS
            throw e
        } finally {
            server = info
        }
        result = found
        if (found.signedIn) enter(candidate, place, found.deviceKey, null)
        else step = if (found.account) Step.RESET else Step.NEW
    }

    fun withEmail(place: SignInPlace) = begin(place, Step.EMAIL)

    fun askCode(address: String) = run { place ->
        val verifier = newVerifier()
        proof = SignInTicket(day.at(place.address, place.server) { diary, _ -> diary.askCode(address.trim(), place.invite, challengeOf(verifier)) }.second, verifier)
        email = address.trim()
        step = Step.CODE
    }

    fun changeEmail() {
        if (busy) return
        message = null
        step = Step.EMAIL
    }

    fun enterCode(code: String) {
        val ticket = proof ?: return
        run { place ->
            val (_, found) = day.at(place.address, place.server) { diary, info ->
                diary.enterCode(ticket, code.trim())
                info to diary.useProof(ticket, false)
            }
            server = found.first
            result = found.second
            step = if (found.second.account) Step.RESET else Step.NEW
        }
    }

    /** [password] e-postayla açılan hesabın şifresidir; Google ve Apple'da yoktur. */
    fun signUp(name: String, typed: String, password: String?, keepPassword: Boolean) {
        val ticket = proof ?: return
        // Bağlantının tamamı yapıştırıldıysa yalnız kodu kullanılır; sunucu değişmez.
        val code = typed.trim().ifEmpty { null }?.let { InviteLink.parse(it)?.invite ?: it }
        run { place ->
            val person = ProvenPerson(name.trim(), code, password, server?.consent?.version)
            val (candidate, made) = day.at(place.address, place.server) { diary, _ ->
                val family = code?.let { diary.lookAtInvite(it).newFamily }
                val key = diary.signUpWith(ticket, person, keep && password == null).deviceKey
                // Katılma başarısız olursa davet durur ve girişten sonra yeniden sorulur.
                Triple(key, family, if (family == false) try { diary.joinDiary(code).id } catch (_: DiaryException) { null } else null)
            }
            val (key, family, joined) = made
            if (code != null) day.invitation = if (family == true || joined != null) null else InviteLink(place.address, place.server, code)
            enter(candidate, place, if (password == null) key else password.takeIf { keepPassword }, joined)
        }
    }

    fun reset(password: String, keepPassword: Boolean) {
        val ticket = proof ?: return
        run { place ->
            val (candidate, code) = day.at(place.address, place.server) { diary, _ -> diary.resetPassword(ticket, password) }
            recoveryCode = code
            enter(candidate, place, password.takeIf { keepPassword }, null)
            step = Step.RECOVERY
        }
    }

    fun saved() {
        recoveryCode = null
        end()
    }

    /** Sunucu kişiyi tanıdı; bilet bitti. Günlük açılamazsa kişi giriş ekranından sürdürür. */
    private suspend fun enter(candidate: Diary, place: SignInPlace, password: String?, joined: String?) {
        try {
            day.enter(candidate, DiaryLogin(place.address, place.server, password), joined)
            day.message?.let(day::openConnect)
        } catch (_: DiaryException) {
            day.openConnect(tr("Girişiniz kabul edildi ama günlük açılamadı. Yeniden giriş yapın."))
        }
        end()
    }

    private fun run(block: suspend (SignInPlace) -> Unit) {
        val place = place ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                block(place)
            } catch (e: DiaryException) {
                message = e.message
            } finally {
                busy = false
            }
        }
    }
}
