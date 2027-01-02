package org.bakimgunlugu.core

import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.serialization.Serializable

/** contract/openapi.yaml: birden çok günlüklü sunucuda hesap, günlükler ve davetler. [person]: günlüğün kime ait olduğu. */
@Serializable data class DiaryChoice(val id: String, val person: String, val role: String, val owner: Boolean)
@Serializable data class Account(val login: String, val name: String, val mayCreate: Boolean = false, val operator: Boolean = false, val diaries: List<DiaryChoice> = emptyList())
@Serializable data class InviteInfo(val newFamily: Boolean, val owner: Boolean = false, val person: String = "", val name: String = "", val validUntil: String)
/** [notice]: okunan aydınlatma metninin sürümü. */
@Serializable data class NewPerson(val code: String, val login: String, val name: String, val password: String, val notice: String? = null)
/** Açık rıza isteniyorsa metnin bilgileri; [givenAt] yoksa kayıt alınmaz. */
@Serializable data class ConsentInfo(val version: String, val controller: String, val place: String, val givenAt: String? = null)
/** Girişten önce bilinenler. [ways]: Google, Apple ve e-postadan hiçbiri açık değilse null. */
class ServerInfo(val many: Boolean, val consent: ConsentInfo? = null, val ways: SignInWays? = null)

interface PeopleDiary : SignInDiary {
    /** Sunucuya sorar; giriş gerekmez. */
    fun server(): ServerInfo
    /** Aynı oturumla başka bir günlük; null ise yalnız hesap istekleri yapılabilir. */
    fun open(diary: String?): Diary
    fun account(): Account
    fun lookAtInvite(code: String): InviteInfo
    /** Hesabı açıp giriş yapar; bir kez gösterilen kurtarma kodunu verir. */
    fun signUp(person: NewPerson): String
    fun joinDiary(code: String): DiaryChoice
    fun createDiary(person: String): DiaryChoice
    /** Son [Diary.me] yanıtındaki açık rıza bilgisi; istenmiyorsa null. */
    val consent: ConsentInfo?
    fun giveConsent(version: String)
}

/** Davetin ne için olduğu; hesap açmadan önce ve katılmadan önce aynı cümle gösterilir. */
val InviteInfo.text get() = when {
    newFamily -> tr("Kendi hesabınızı açıp kendiniz veya bakım verdiğiniz kişi için günlük kurmaya davet edildiniz. Sizi davet eden kişi kuracağınız günlüğü uygulamada göremez.")
    owner -> tr("{0} için tutulan günlüğün sahibi olarak davet edildiniz.", person)
    else -> tr("{0} için tutulan günlüğe \"{1}\" adıyla davet edildiniz.", person, name)
}

/**
 * Davet bağlantısı: sunucunun adresi, evdeki sunucunun güvenlik kodu ([server], bulutta boş) ve bir kez kullanılan davet kodu.
 * Web bağlantısında kodlar # sonrasındadır; tarayıcı bu parçayı sunucuya göndermez, sunucu günlüklerine yazılmaz.
 */
data class InviteLink(val address: String, val server: String, val invite: String) {
    val web get() = "https://${address.removeSuffix(":443")}/#davet=${part(invite)}" + if (server.isEmpty()) "" else "&kod=$server"

    companion object {
        /** Web bağlantısını veya sayfadaki "Uygulamada aç" düğmesinin bağlantısını okur; ikisi de değilse null. */
        fun parse(text: String): InviteLink? {
            val uri = try { URI(text.trim()) } catch (e: URISyntaxException) { return null }
            val app = uri.scheme.equals("bakimgunlugu", ignoreCase = true)
            if (!app && !uri.scheme.equals("https", ignoreCase = true)) return null
            val values = (if (app) uri.rawQuery else uri.rawFragment).orEmpty().split('&').mapNotNull { pair ->
                pair.split('=', limit = 2).takeIf { it.size == 2 }?.let { (name, value) ->
                    try { name to URLDecoder.decode(value, "UTF-8").trim() } catch (e: IllegalArgumentException) { null }
                }
            }.toMap()
            val invite = values["davet"].orEmpty()
            if (invite.isEmpty()) return null
            val login = try { DiaryLogin.parse((if (app) values["sunucu"] else uri.rawAuthority).orEmpty(), values["kod"].orEmpty(), null) } catch (e: DiaryException) { return null }
            return InviteLink(login.address, login.code, invite)
        }

        private fun part(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}

/** Kayıtlar "adres ad" ile, birden çok günlüklü sunucuda ayrıca günlüğün kimliğiyle ayrılır. */
fun sameAccount(who: String, other: String) = '\n' in who && who.substringBeforeLast('\n') == other.substringBeforeLast('\n') && '\n' in other

/** Aydınlatma metni; web'deki Privacy.tsx ile aynıdır ve sunucudaki Consent.TEXTS sürümünü taşır. */
fun privacyLines(info: ConsentInfo): List<Pair<String?, String>> = listOf(
    tr("Veri sorumlusu") to tr("Sunucuyu işleten kişi. Adı ve başvuru adresi: {0}", info.controller),
    tr("Ne saklanır") to tr("Eklediğiniz veya telefonun aktardığı şeker, insülin, öğün, bakım, sağlık ölçümü ve belge kayıtları; paylaştığınız kişilerin adı, izinleri ve hangi bölüme ne zaman baktıkları; şifrelerin geri çevrilemeyen özeti; bu metni onayladığınız zaman."),
    tr("Giriş") to tr("Google veya Apple ile girerseniz o şirket uygulamaya girdiğinizi bilir; bize adınız, e-postanız ve hesabınızın numarası gelir. E-postayla girerseniz adresiniz doğrulama kodunu gönderen posta hizmetine gider. Hiçbirine sağlık kaydı gitmez."),
    tr("Sensör hesabınız") to tr("Girişi telefonunuzda kalır. Yalnız \"Uzaktan güncelle\" özelliğini siz açarsanız sunucuya da şifreli yazılır; kapatınca silinir."),
    tr("Hangi amaçla") to tr("Günlüğü, raporu ve sizin girdiğiniz ayarlarla yapılan doz hesabını göstermek için. Reklam veya profil çıkarma için kullanılmaz, satılmaz."),
    tr("Nerede durur") to tr("{0}. Veri Türkiye dışında olabilir. Kayıtların içeriği şifreli saklanır; sunucuyu işleten kişi anahtara sahip olduğu için teknik olarak açabilir.", info.place),
    tr("Kim görür") to tr("Günlükte siz ve izin verdiğiniz kişiler. Başka bir kişinin günlüğü ayrı veritabanı alanında ve ayrı anahtarla durur. Aşağıdaki şirketlere yalnız o özelliği kullanırsanız veri gider."),
    tr("Yapay zeka") to tr("Bu özellik açıksa ABD'deki Anthropic'e şeker, insülin, karbonhidrat ve doz ayarlarınız adınız olmadan gider. Açmadan önce onayınız ayrıca istenir. Öğün fotoğrafından karbonhidrat tahmini isterseniz fotoğraf da oraya gider."),
    tr("Bildirimler") to tr("Kilit ekranını uzaktan güncellemeyi veya telefona uyarıyı açarsanız şeker değeri ve günlükteki ad, bildirim olarak ABD'deki Apple üzerinden geçer."),
    tr("Sensör üreticisi") to tr("\"Uzaktan güncelle\" açıksa sunucu, ölçümü almak için sensörünüzün üreticisine veya Nightscout adresinize sizin girişinizle bağlanır. Kayıtlarınızı oraya göndermez."),
    tr("Ne kadar") to tr("Kayıtlar siz silene kadar durur. Silinen kayıt, yedekler eskiyip silinene kadar en çok 35 gün yedekte kalır."),
    tr("Haklarınız") to tr("Bilgi, düzeltme, kopya ve bütün günlüğün silinmesini başvuru adresinden isteyebilir, sonuç alamazsanız Kişisel Verileri Koruma Kuruluna şikâyet edebilirsiniz. Onayınızı Paylaşım bölümünden geri alabilirsiniz."),
    null to tr("Bu uygulama tıbbi cihaz değildir. Doz kararını siz ve sağlık ekibiniz verirsiniz."),
)
