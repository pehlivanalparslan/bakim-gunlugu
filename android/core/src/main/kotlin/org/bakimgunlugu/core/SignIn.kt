package org.bakimgunlugu.core

import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.Serializable

/** contract/openapi.yaml: Google, Apple ve e-postayla giriş. [open]: davetsiz hesap açılabilir. */
@Serializable data class SignInWays(val google: Boolean = false, val apple: Boolean = false, val email: Boolean = false, val open: Boolean = false)
enum class SignInProvider { GOOGLE, APPLE }
/** Doğrulamanın sonucu. Bilet yalnız [verifier] ile geçer; o telefondan çıkana kadar yalnız telefonda durur. */
data class SignInTicket(val ticket: String, val verifier: String)
/** [signedIn] false ise hesap yoktur. [deviceKey]: telefonun şifre yerine sakladığı anahtar. [account]: e-postanın hesabı vardır. [emailInUse]: aynı adresle başka bir hesap vardır. */
@Serializable data class ProofResult(
    val signedIn: Boolean, val deviceKey: String? = null, val account: Boolean = false, val name: String? = null, val email: String? = null, val emailInUse: Boolean = false,
)
/** [password] yalnız e-postayla açılan hesapta vardır. [code]: davet kodu. [notice]: okunan aydınlatma metninin sürümü. */
data class ProvenPerson(val name: String, val code: String? = null, val password: String? = null, val notice: String? = null)

interface SignInDiary {
    /** Tarayıcıda açılacak adres. */
    fun startWith(provider: SignInProvider, challenge: String): String
    /** Biletin kendisini verir; kod girilene kadar geçmez. Adresin kayıtlı olup olmadığı yanıttan anlaşılmaz. */
    fun askCode(email: String, invite: String?, challenge: String): String
    fun enterCode(proof: SignInTicket, code: String)
    /** [keep] ise giriş yapılınca telefon için anahtar da istenir. */
    fun useProof(proof: SignInTicket, keep: Boolean): ProofResult
    fun signUpWith(proof: SignInTicket, person: ProvenPerson, keep: Boolean): ProofResult
    /** Yeni kurtarma kodunu verir ve giriş yapar. */
    fun resetPassword(proof: SignInTicket, password: String): String
}

private val base64 = Base64.getUrlEncoder().withoutPadding()
fun newVerifier(): String = base64.encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
fun challengeOf(verifier: String): String = base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

/** Tarayıcıdan uygulamaya dönüş: bilet veya hatanın kodu. Bağlantıyı başka uygulama da gönderebilir; bilet sunucuda denetlenir. */
data class SignInReturn(val ticket: String?, val error: String?) {
    companion object {
        private val value = Regex("[\\w-]{1,200}")

        fun parse(text: String): SignInReturn? {
            val uri = try { URI(text) } catch (e: URISyntaxException) { return null }
            if (!uri.scheme.equals("bakimgunlugu", ignoreCase = true) || uri.host != "giris") return null
            val (name, found) = uri.rawQuery.orEmpty().split('=', limit = 2).takeIf { it.size == 2 && value.matches(it[1]) } ?: return null
            return when (name) {
                "bilet" -> SignInReturn(found, null)
                "hata" -> SignInReturn(null, found)
                else -> null
            }
        }

        fun text(error: String?) = when (error) {
            "iptal" -> tr("Girişten vazgeçtiniz.")
            "sure" -> tr("Doğrulamanın süresi doldu. Baştan başlayın.")
            else -> tr("Giriş doğrulanamadı. Yeniden deneyin.")
        }
    }
}
