package org.bakimgunlugu.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.X509TrustManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Günlük sunucusu. Çağrılar engelleyicidir; arka plan iş parçacığında çalıştırın. Hatalar [DiaryException] olur. */
interface Diary : HealthDiary, PeopleDiary, AppointmentDiary {
    fun signIn(password: String)
    fun signOut()
    fun day(day: String): DayView
    fun saveEntry(id: String, entry: Entry)
    fun deleteEntry(id: String)
    fun setSeparate(id: String, otherId: String, separate: Boolean)
    fun foods(): FoodTable
    /** Aynı adla kaydedilen besin eskisinin yerine geçer. */
    fun saveFood(id: String, food: OwnFood)
    fun deleteFood(id: String)
    /** Günlükteki kayıtlardan bağımsızdır; sunucu dışarıya kullanıcıyla ilgili bilgi göndermez. */
    fun news(): NewsView
    /** Yakındaki hastane veya eczaneler. Sunucu konumu saklamaz; arama servisine kişiyle ilgili bilgi göndermez. */
    fun places(kind: PlaceKind, position: Position): PlacesView
    /** Bütün günlüklerde aynıdır. */
    fun recipes(): List<Recipe>
    /** Fotoğraf sunucuda saklanmaz; gerçek servis bağlıysa oradan servise gider. */
    fun readPhoto(jpeg: ByteArray): PhotoResult
    fun report(days: Int): Report
    fun meals(days: Int): MealOutcomes
    fun frequentMeals(): List<FrequentMeal>
    fun saveTarget(target: Target)
    /** Aynı ölçüm yeniden gönderilebilir; ikinci kayıt oluşmaz. */
    fun saveGlucose(upload: GlucoseUpload)
    /** Yinelenebilir; aynı liste ikinci kez gönderilince bir şey değişmez. */
    fun savePumpEvents(events: PumpEvents)
    /** Henüz girilmediyse null. */
    fun doseSettings(): DoseSettings?

    /** K/İ ve İDF'nin kayıtlardan tahmini; ayarı değiştirmez. */
    fun doseEstimate(): DoseEstimate

    /** İsteğe bağlı yapay zeka yorumu; eski sunucuda yoktur. */
    fun ai(): AiView
    fun saveAi(on: Boolean): AiView
    /** Yanıtı uzun sürebilir; diğer istekleri bekletmez. */
    /** again: aynı kayıtlar için saklanan yorum yerine yenisi istenir. */
    fun askAiNow(again: Boolean = false): AiAnswer
    fun askAiEstimate(again: Boolean = false): AiAnswer

    /** Yalnız seçilenleri uygular; değer artık geçerli değilse hiçbiri uygulanmaz. */
    fun applyEstimate(changes: DoseChanges): DoseSettings

    /** Oranları son değişiklikten öncekine döndürür. */
    fun restoreRatios(): DoseSettings
    fun saveDoseSettings(settings: DoseSettings)
    /** Sunucuda kayıt oluşturmaz. */
    fun now(question: NowQuestion): NowAdvice
    fun care(): CareView
    fun saveCare(id: String, record: CareRecord)
    /** Seyahat formundaki ülkeler; Türkiye yoktur. */
    fun countries(): List<Country>
    fun deleteCare(id: String)
    fun saveCard(card: CareCard)
    fun checkExercise(check: ExerciseCheck): CareAdvice
    /** Aynı [SupplyMove.newId] ile yinelenen istek ikinci kez taşımaz. */
    fun moveSupply(id: String, move: SupplyMove)
    fun sleep(days: Int): SleepReport
    fun saveSleepHours(hours: SleepHours)
    fun visit(days: Int): VisitSummary
    /** Davet edilen kişi şifresini kendisi belirler. Kişinin girişte kullanacağı adını döndürür. */
    fun join(invite: String, password: String): String
    /** Giriş yapan kişi ve izinleri. Örnek kipte ve eski sunucuda null: kısıtlama yoktur. */
    fun me(): Me?
    fun attention(): AttentionView
    /** Diğer kişilere haber verir; öncekinin yerine geçer. */
    fun tell(kind: AttentionKind)
    /** Kişinin kendi haberini geri alır. */
    fun withdrawAttention()
    fun tasks(): TasksView
    fun createTask(id: String, task: TaskInput)
    fun readTask(id: String)
    /** [request] aynı işlemin yeniden denenmesinde değişmez. */
    fun actOnTask(id: String, request: String, action: TaskAction)
    fun members(): MembersView
    /** Sunucuda kayıt oluşturmaz. */
    fun previewMember(input: MemberInput): SharePreview
    fun saveMember(id: String, input: MemberInput)
    fun inviteMember(id: String): Invite
    fun withdrawMember(id: String)
    fun nameOwner(name: String)
    fun accessHistory(): AccessHistory
}

enum class DiaryProblem { SIGNED_OUT, WRONG_PASSWORD, OTHER }

/** [message] kullanıcıya gösterilir. */
class DiaryException(val problem: DiaryProblem, override val message: String) : Exception(message)

/**
 * Kişisel günlüğün bağlantısı. Yalnız telefonda, şifrelenmiş olarak saklanır; [password] yalnız kullanıcı isterse.
 * [code] evdeki sunucuyu tanıtır; buluttaki sunucuda boştur. [name] boşsa günlük sahibidir. [many]: sunucuda birden çok günlük
 * vardır; [name] kullanıcı adıdır, açık olan günlük [diary], o günlüğün kime ait olduğu [person].
 */
@Serializable
data class DiaryLogin(
    val address: String, val code: String, val password: String? = null, val name: String = "",
    val many: Boolean = false, val diary: String? = null, val person: String = "",
) {
    fun makeDiary(): Diary = DiaryClient("https://$address", code.ifEmpty { null }, name, diary)

    /** Birinin ekranı, formu veya hatırlatması diğerine taşınmasın diye karşılaştırılır. */
    val who get() = "$address $name" + if (many) "\n${diary.orEmpty()}" else ""

    companion object {
        private const val HOME_PORT = 8443
        private const val CLOUD_PORT = 443
        private val codePattern = Regex("[A-Z2-7]{16}")

        /** Adres veya kod geçerli değilse [DiaryException] fırlatır. Bağlantı her zaman HTTPS'tir. */
        fun parse(address: String, code: String, password: String?): DiaryLogin {
            val uri = try { URI("https://" + address.trim().removePrefix("https://").removeSuffix("/")) } catch (e: URISyntaxException) { null }
            if (uri?.host == null || uri.rawUserInfo != null || uri.rawPath.isNotEmpty() || uri.rawQuery != null || uri.rawFragment != null) {
                throw DiaryException(DiaryProblem.OTHER, tr("Adresi sunucunun yazdığı gibi yazın, örneğin 192.168.1.20:8443."))
            }
            val letters = code.uppercase(Locale.ROOT).filterNot { it == '-' || it.isWhitespace() }
            if (letters.isNotEmpty() && !codePattern.matches(letters)) {
                throw DiaryException(DiaryProblem.OTHER, tr("Güvenlik kodu 16 harf ve rakamdan oluşur, örneğin ABCD-EFGH-JKLM-NP23."))
            }
            val port = if (uri.port != -1) uri.port else if (letters.isEmpty()) CLOUD_PORT else HOME_PORT
            return DiaryLogin("${uri.host}:$port", letters, password)
        }
    }
}

/**
 * [code] varsa bağlantı yalnız sertifikası bu koda uyan sunucuyla kurulur; şifre ve kayıtlar başkasına gitmez.
 * Kod yoksa sertifikayı telefonun güvendiği bir kuruluş vermiş ve adres için yazılmış olmalıdır; örnek kipte HTTP kullanılır.
 */
class DiaryClient(
    private val baseUrl: String, private val code: String? = null, private var name: String = "", private val diary: String? = null,
    /** Oturum çerezi yalnız bellektedir. */
    private val cookies: ConcurrentHashMap<String, String> = ConcurrentHashMap(),
) : Diary {
    private class Reply(val status: Int, val bytes: ByteArray) {
        val body get() = bytes.decodeToString()
    }

    @Serializable
    private class Session(val personal: Boolean, val accountExists: Boolean, val signedIn: Boolean = false, val me: Me? = null,
        val manyDiaries: Boolean = false, val consent: ConsentInfo? = null)

    @Serializable
    private class Problem(val detail: String? = null)

    @Serializable
    private class Login(val password: String, val name: String? = null)

    @Serializable
    private class Join(val code: String, val password: String)

    @Serializable
    private class Name(val name: String)

    @Serializable
    private class Code(val code: String)

    @Serializable
    private class RecoveryCode(val recoveryCode: String)

    @Serializable
    private class Consent(val version: String, val health: Boolean, val abroad: Boolean, val entitled: Boolean)

    @Volatile private var last: Session? = null
    private val trust = code?.let(::OnlyThisServer)
    private val sockets = trust?.let { SSLContext.getInstance("TLS").apply { init(null, arrayOf(it), null) }.socketFactory }

    private fun session(): Session = get<Session>("session").also { last = it }

    /** İstek belirteci de bu ilk yanıtla gelir. */
    private fun checkServer(): Session {
        val session = session()
        if (!session.personal) throw DiaryException(DiaryProblem.OTHER, tr("Bu sunucu kişisel günlük değil, örnek veri gösteriyor."))
        if (session.manyDiaries && !session.accountExists) {
            throw DiaryException(DiaryProblem.OTHER, tr("Bu sunucuda henüz hesap yok. İlk hesabı sunucunun web sayfasından kurulum koduyla açın."))
        }
        if (!session.accountExists) {
            throw DiaryException(DiaryProblem.OTHER, tr("Günlüğün şifresi henüz belirlenmemiş. Önce bilgisayardaki web ekranından şifre belirleyin."))
        }
        return session
    }

    override fun server() = checkServer().let { ServerInfo(it.manyDiaries, it.consent) }
    override fun open(diary: String?): Diary = DiaryClient(baseUrl, code, name, diary, cookies)
    override fun account(): Account = get("account")
    override fun lookAtInvite(code: String): InviteInfo = decode(ask("POST", "people/invite", json.encodeToString(Code.serializer(), Code(code)), OFFLINE))
    override fun signUp(person: NewPerson) = decode<RecoveryCode>(ask("POST", "people", json.encodeToString(NewPerson.serializer(), person),
        tr("Yanıt alınamadı. Hesap açılmış olabilir; kullanıcı adınız ve şifrenizle giriş yapmayı deneyin."))).recoveryCode.also { name = person.login }
    override fun joinDiary(code: String): DiaryChoice = decode(ask("POST", "account/join", json.encodeToString(Code.serializer(), Code(code)), OFFLINE))
    override fun createDiary(person: String): DiaryChoice = decode(ask("POST", "account/diaries", json.encodeToString(Name.serializer(), Name(person)),
        tr("Kurulduğu doğrulanamadı. Yeniden denemeden önce günlük listesine bakın.")))
    override val consent get() = last?.consent
    override fun giveConsent(version: String) = act("PUT", "consent", json.encodeToString(Consent.serializer(), Consent(version, health = true, abroad = true, entitled = true)), OFFLINE)

    override fun signIn(password: String) {
        checkServer()
        val reply = send("POST", "session", json.encodeToString(Login.serializer(), Login(password, name.ifBlank { null })), OFFLINE)
        // Yalnız şifre denetimi neden yazar; nedeni olmayan 403 yüzünden saklanan şifre silinmez.
        if (reply.status == 403 && detail(reply) != null) throw DiaryException(DiaryProblem.WRONG_PASSWORD, if (name.isBlank()) tr("Şifre yanlış.") else tr("Ad veya şifre yanlış ya da erişiminiz sona erdi."))
        if (reply.status != 204) fail(reply, UNEXPECTED)
    }

    override fun join(invite: String, password: String): String {
        checkServer()
        val reply = send("POST", "join", json.encodeToString(Join.serializer(), Join(invite, password)), tr("Yanıt alınamadı. Katılmış olabilirsiniz; adınız ve yeni şifrenizle giriş yapmayı deneyin."))
        if (reply.status == 404) throw DiaryException(DiaryProblem.OTHER, OLD_SERVER)
        if (reply.status != 204) fail(reply, UNEXPECTED)
        return me()?.name.orEmpty().also { name = it }
    }

    override fun me(): Me? {
        val session = session()
        if (session.personal && !session.signedIn) throw DiaryException(DiaryProblem.SIGNED_OUT, tr("Oturum kapandı. Yeniden giriş yapın."))
        return session.me
    }

    override fun attention(): AttentionView = get("attention")
    override fun tell(kind: AttentionKind) = act("PUT", "attention", json.encodeToString(AttentionInput.serializer(), AttentionInput(kind)), tr("Haber verildiği doğrulanamadı. Yeniden deneyin."))
    override fun withdrawAttention() = act("DELETE", "attention", null, tr("Geri alındığı doğrulanamadı. Yeniden deneyin."))

    override fun tasks(): TasksView = get("tasks")
    override fun createTask(id: String, task: TaskInput) = put("tasks/${pathPart(id)}", json.encodeToString(TaskInput.serializer(), task))
    override fun readTask(id: String) = act("PUT", "tasks/${pathPart(id)}/read", null, OFFLINE)
    override fun actOnTask(id: String, request: String, action: TaskAction) = act("PUT", "tasks/${pathPart(id)}/actions/${pathPart(request)}",
        json.encodeToString(TaskAction.serializer(), action), tr("Yanıt alınamadı; işlem kaydedilmiş olabilir. Yeniden basın, ikinci işlem oluşmaz."))

    override fun members(): MembersView = get("members")
    override fun previewMember(input: MemberInput): SharePreview = decode(ask("POST", "members/preview", json.encodeToString(MemberInput.serializer(), input), OFFLINE))
    override fun saveMember(id: String, input: MemberInput) = put("members/${pathPart(id)}", json.encodeToString(MemberInput.serializer(), input))
    override fun inviteMember(id: String): Invite = decode(ask("POST", "members/${pathPart(id)}/invite", null, tr("Kod alınamadı. Yeniden deneyin.")))
    override fun withdrawMember(id: String) = act("DELETE", "members/${pathPart(id)}", null, tr("Bitirildiği doğrulanamadı, erişim sürüyor olabilir. Yeniden deneyin."))
    override fun nameOwner(name: String) {
        put("members/owner", json.encodeToString(Name.serializer(), Name(name)))
        // Bu telefon eski adla kayıtlıysa bir sonraki giriş onunla yapılmasın.
        // Birden çok günlüklü sunucuda giriş adı değişmez.
        if (last?.manyDiaries != true) this.name = ""
    }
    override fun accessHistory(): AccessHistory = get("members/log")

    private inline fun <reified T> get(path: String): T = decode(ask("GET", path, null, OFFLINE))

    private fun act(method: String, path: String, body: String?, failure: String) { ask(method, path, body, failure) }

    /** Hesap ve görev istekleri; yanıtın gövdesini döndürür. */
    private fun ask(method: String, path: String, body: String?, failure: String): String {
        val reply = send(method, path, body, failure)
        // Yeni sürüm telefonun eski sunucuya bağlanması.
        if (reply.status == 404 && method == "GET") throw DiaryException(DiaryProblem.OTHER, OLD_SERVER)
        if (reply.status !in 200..299) fail(reply, failure.takeIf { it != OFFLINE } ?: UNEXPECTED)
        return reply.body
    }

    override fun signOut() {
        try {
            send("DELETE", "session", null, OFFLINE)
        } finally {
            cookies.clear()
        }
    }

    override fun day(day: String): DayView {
        val reply = send("GET", "days/$day", null, OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun saveEntry(id: String, entry: Entry) = put("entries/${pathPart(id)}", json.encodeToString(Entry.serializer(), entry))
    override fun deleteEntry(id: String) = delete("entries/${pathPart(id)}")

    override fun care(): CareView {
        val reply = send("GET", "care", null, OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun countries(): List<Country> {
        val reply = send("GET", "care/countries", null, OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }
    override fun saveCare(id: String, record: CareRecord) = put("care/records/${pathPart(id)}", json.encodeToString(CareRecord.serializer(), record))
    override fun deleteCare(id: String) = delete("care/records/${pathPart(id)}")
    override fun saveCard(card: CareCard) = put("care/card", json.encodeToString(CareCard.serializer(), card))

    override fun checkExercise(check: ExerciseCheck): CareAdvice {
        val reply = send("POST", "care/exercise-check", json.encodeToString(ExerciseCheck.serializer(), check), OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun moveSupply(id: String, move: SupplyMove) {
        val unsure = tr("Taşındığı doğrulanamadı. Yeniden Taşı'ya basın; adet iki kez taşınmaz.")
        val reply = send("POST", "care/supplies/${pathPart(id)}/move", json.encodeToString(SupplyMove.serializer(), move), unsure)
        if (reply.status != 204) fail(reply, unsure) { tr("Taşınmadı: {0}.", it) }
    }

    override fun news(): NewsView = newer("news")
    override fun recipes(): List<Recipe> = newer("recipes")
    override fun sleep(days: Int): SleepReport = newer("sleep-report/$days")
    override fun visit(days: Int): VisitSummary = newer("visit-summary/$days")
    override fun saveSleepHours(hours: SleepHours) = put("sleep-hours", json.encodeToString(SleepHours.serializer(), hours))

    /** Harita servisi yavaş olabilir; diğer istekleri bekletmez. */
    override fun places(kind: PlaceKind, position: Position): PlacesView {
        val question = json.encodeToString(PlacesQuestion.serializer(), PlacesQuestion(kind.code, position.latitude, position.longitude))
        val reply = exchange("POST", "places", question.toByteArray(), "application/json", OFFLINE, 40_000)
        if (reply.status == 404) throw DiaryException(DiaryProblem.OTHER, tr("Bilgisayardaki sunucu eski sürüm; bu bölüm için güncelleyin."))
        if (reply.status != 200) fail(reply, tr("Arama servisi yanıt vermedi."))
        return decode(reply.body)
    }

    private inline fun <reified T> newer(path: String): T {
        val reply = send("GET", path, null, OFFLINE)
        if (reply.status == 404) throw DiaryException(DiaryProblem.OTHER, tr("Bilgisayardaki sunucu eski sürüm; bu bölüm için güncelleyin."))
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun health(): HealthView {
        val reply = send("GET", "health", null, OFFLINE)
        if (reply.status == 404) throw DiaryException(DiaryProblem.OTHER, tr("Bilgisayardaki sunucu eski sürüm; belgeler ve sağlık verileri için güncelleyin."))
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun appointments(): AppointmentsView {
        val reply = send("GET", "appointments", null, OFFLINE)
        // Bu bölümü bilmeyen eski sunucuda bölüm kapalıdır.
        if (reply.status == 404) return AppointmentsView(enabled = false)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun professionals(visit: String): List<Professional> = get("appointments/professionals?type=${pathPart(visit)}")
    override fun previewSharing(sharing: SharingInput): SharedRecords =
        decode(ask("POST", "appointments/preview", json.encodeToString(SharingInput.serializer(), sharing), OFFLINE))
    override fun book(id: String, booking: Booking) = change("PUT", appointment(id), json.encodeToString(Booking.serializer(), booking),
        tr("Randevunun alındığı doğrulanamadı. Yeniden basın; ikinci randevu oluşmaz.")) { tr("Randevu alınmadı: {0}.", it) }
    override fun cancelAppointment(id: String) = change("DELETE", appointment(id), null, tr("İptal edildiği doğrulanamadı. Yeniden deneyin.")) { tr("İptal edilmedi: {0}.", it) }
    override fun share(id: String, sharing: SharingInput) = change("PUT", appointment(id) + "/sharing", json.encodeToString(SharingInput.serializer(), sharing),
        tr("Paylaşımın değiştiği doğrulanamadı. Yeniden deneyin.")) { tr("Paylaşım değişmedi: {0}.", it) }
    override fun stopSharing(id: String) = change("DELETE", appointment(id) + "/sharing", null,
        tr("Paylaşımın durduğu doğrulanamadı, uzman kayıtları görüyor olabilir. Yeniden deneyin."))
    override fun sharedRecords(id: String): SharedRecords = get(appointment(id) + "/shared")
    override fun joinCall(id: String): CallPage {
        val call: VideoCall = decode(ask("POST", appointment(id) + "/join", null, tr("Görüşmeye katılınamadı. Yeniden deneyin.")))
        return CallPage("$baseUrl/gorusme.html", call) { trust != null && serverCode(it) == code }
    }

    private fun appointment(id: String) = "appointments/${pathPart(id)}"
    private fun change(method: String, path: String, body: String?, unsure: String, detailed: (String) -> String = { "$it." }) {
        val reply = send(method, path, body, unsure)
        if (reply.status !in 200..299) fail(reply, unsure, detailed)
    }

    private fun filePath(document: String, file: String) = "health/documents/${pathPart(document)}/files/${pathPart(file)}"
    override fun saveDocument(id: String, document: DocumentInput) = put("health/documents/${pathPart(id)}", json.encodeToString(DocumentInput.serializer(), document))
    override fun deleteDocument(id: String) = delete("health/documents/${pathPart(id)}")

    override fun saveFile(document: String, id: String, type: String, bytes: ByteArray) {
        val unsure = tr("Belge kaydedildi ama dosyanın yüklendiği doğrulanamadı. Yeniden Kaydet'e basın.")
        val reply = send("PUT", filePath(document, id), bytes, type, unsure, FILE_TIMEOUT)
        if (reply.status != 204) fail(reply, unsure) { tr("Belge kaydedildi, dosya yüklenemedi: {0}.", it) }
    }

    override fun file(document: String, id: String): ByteArray {
        val reply = send("GET", filePath(document, id), null, "application/json", tr("Dosya açılamadı. Yeniden deneyin."), FILE_TIMEOUT)
        if (reply.status != 200) fail(reply, tr("Dosya açılamadı. Yeniden deneyin."))
        return reply.bytes
    }

    override fun deleteFile(document: String, id: String) = delete(filePath(document, id))
    override fun saveMeasure(id: String, measure: MeasureInput) = put("health/measures/${pathPart(id)}", json.encodeToString(MeasureInput.serializer(), measure))
    override fun deleteMeasure(id: String) = delete("health/measures/${pathPart(id)}")

    override fun importHealth(data: HealthImport) {
        val unsure = tr("Aktarıldığı doğrulanamadı. Yeniden deneyin; değerler iki kez eklenmez.")
        val reply = send("PUT", "health/imports", json.encodeToString(HealthImport.serializer(), data), unsure)
        if (reply.status != 204) fail(reply, unsure) { tr("Aktarılmadı: {0}.", it) }
    }

    override fun deleteImported(source: String) = delete("health/imports?source=${pathPart(source)}")

    private fun put(path: String, body: String) {
        val unsure = tr("Kaydedildiği doğrulanamadı. Yeniden Kaydet'e basın; kayıt iki kez eklenmez.")
        val reply = send("PUT", path, body, unsure)
        if (reply.status != 204) fail(reply, unsure) { tr("Kaydedilmedi: {0}.", it) }
    }

    private fun delete(path: String) {
        val unsure = tr("Silindiği doğrulanamadı. Yeniden deneyin.")
        val reply = send("DELETE", path, null, unsure)
        if (reply.status != 204) fail(reply, unsure) { tr("Silinmedi: {0}.", it) }
    }

    override fun setSeparate(id: String, otherId: String, separate: Boolean) {
        val path = "insulin/${pathPart(id)}/separate-from/${pathPart(otherId)}"
        val reply = send(if (separate) "PUT" else "DELETE", path, null, OFFLINE)
        if (reply.status != 204) fail(reply, UNEXPECTED)
    }

    override fun foods(): FoodTable {
        val reply = send("GET", "foods", null, OFFLINE)
        // Yeni sürüm telefonun eski sunucuya bağlanması.
        if (reply.status == 404) throw DiaryException(DiaryProblem.OTHER, tr("Bilgisayardaki sunucu eski sürüm; karbonhidrat tahmini için güncelleyin."))
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun saveFood(id: String, food: OwnFood) = put("foods/${pathPart(id)}", json.encodeToString(OwnFood.serializer(), food))
    override fun deleteFood(id: String) = delete("foods/${pathPart(id)}")

    override fun readPhoto(jpeg: ByteArray): PhotoResult {
        val failed = tr("Fotoğraf incelenemedi. Yeniden deneyin veya yiyecekleri listeden seçin.")
        val reply = send("POST", "meal-photo", jpeg, "image/jpeg", failed, PHOTO_TIMEOUT)
        if (reply.status != 200) fail(reply, failed)
        return decode(reply.body)
    }

    override fun savePumpEvents(events: PumpEvents) {
        val reply = send("PUT", "pump-events", json.encodeToString(PumpEvents.serializer(), events), OFFLINE)
        if (reply.status != 204) fail(reply, UNEXPECTED) { tr("İnsülin kayıtları günlüğe aktarılamadı: {0}.", it) }
    }

    override fun report(days: Int): Report {
        val reply = send("GET", "reports/$days", null, OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun meals(days: Int): MealOutcomes {
        val reply = send("GET", "meals/$days", null, OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun frequentMeals(): List<FrequentMeal> {
        val reply = send("GET", "frequent-meals", null, OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun saveTarget(target: Target) {
        val reply = send("PUT", "target", json.encodeToString(Target.serializer(), target), OFFLINE)
        if (reply.status != 204) fail(reply, UNEXPECTED) { tr("Kaydedilmedi: {0}.", it) }
    }

    override fun saveGlucose(upload: GlucoseUpload) {
        val reply = send("PUT", "glucose", json.encodeToString(GlucoseUpload.serializer(), upload), OFFLINE)
        if (reply.status != 204) fail(reply, UNEXPECTED) { tr("Ölçümler kaydedilmedi: {0}.", it) }
    }

    override fun doseSettings(): DoseSettings? {
        val reply = send("GET", "dose-settings", null, OFFLINE)
        if (reply.status == 204) return null
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun saveDoseSettings(settings: DoseSettings) {
        val reply = send("PUT", "dose-settings", json.encodeToString(DoseSettings.serializer(), settings), OFFLINE)
        if (reply.status != 204) fail(reply, UNEXPECTED) { tr("Kaydedilmedi: {0}.", it) }
    }

    override fun doseEstimate(): DoseEstimate {
        val reply = send("GET", "dose-estimate", null, OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun applyEstimate(changes: DoseChanges): DoseSettings {
        val reply = send("PUT", "dose-estimate/applied", json.encodeToString(DoseChanges.serializer(), changes), OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED) { tr("Uygulanmadı: {0}.", it) }
        return decode(reply.body)
    }

    override fun restoreRatios(): DoseSettings {
        val reply = send("DELETE", "dose-estimate/applied", null, OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED) { tr("Geri alınmadı: {0}.", it) }
        return decode(reply.body)
    }

    override fun ai(): AiView = get("ai")
    override fun saveAi(on: Boolean): AiView = decode(ask("PUT", "ai", json.encodeToString(AiChoice.serializer(), AiChoice(on)), tr("Yapay zeka ayarı değiştirilemedi. Yeniden deneyin.")))
    override fun askAiNow(again: Boolean) = comment("now/ai", again)
    override fun askAiEstimate(again: Boolean) = comment("dose-estimate/ai", again)

    /** Sıraya girmez: yanıt beklenirken doz rakamının denetimi gecikmesin. */
    private fun comment(path: String, again: Boolean): AiAnswer {
        val reply = exchange("POST", if (again) "$path?again=true" else path, null, "application/json", UNEXPECTED, 60_000)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    override fun now(question: NowQuestion): NowAdvice {
        val reply = send("POST", "now", json.encodeToString(NowQuestion.serializer(), question), OFFLINE)
        if (reply.status != 200) fail(reply, UNEXPECTED)
        return decode(reply.body)
    }

    private fun fail(reply: Reply, message: String, detailed: (String) -> String = { "$it." }): Nothing {
        if (reply.status == 401) throw DiaryException(DiaryProblem.SIGNED_OUT, tr("Oturum kapandı. Yeniden giriş yapın."))
        throw DiaryException(DiaryProblem.OTHER, detail(reply)?.let(detailed) ?: message)
    }

    private fun detail(reply: Reply) = if (reply.status < 500) decodeOrNull(Problem.serializer(), reply.body)?.detail else null

    private inline fun <reified T> decode(body: String): T =
        try { json.decodeFromString<T>(body) } catch (e: IllegalArgumentException) { throw DiaryException(DiaryProblem.OTHER, UNEXPECTED) }

    private fun send(method: String, path: String, body: String?, failure: String) =
        send(method, path, body?.toByteArray(), "application/json", failure, 10_000)

    /** İstekler sırayla gider; aynı oturum çerezini paylaşırlar. */
    @Synchronized
    private fun send(method: String, path: String, body: ByteArray?, type: String, failure: String, timeout: Int) = exchange(method, path, body, type, failure, timeout)

    private fun exchange(method: String, path: String, body: ByteArray?, type: String, failure: String, timeout: Int): Reply {
        // Evdeki adres yerel ağdadır; telefonun vekil sunucusu kullanılmaz.
        val connection = URI("$baseUrl/api/v1/$path").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            if (connection is HttpsURLConnection && trust != null) {
                connection.sslSocketFactory = sockets
                // Bilgisayarın adresi değişebilir; sunucuyu tanıtan ad değil koddur.
                connection.setHostnameVerifier { _, session -> trust.accepts(session.peerCertificates.first()) }
            }
            connection.connectTimeout = 5_000
            connection.readTimeout = timeout
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            Language.header?.let { connection.setRequestProperty("App-Language", it) }
            // Günlüğü oturum değil istek söyler; kayıt öteki çocuğun günlüğüne gitmesin.
            diary?.let { connection.setRequestProperty("Diary-Id", it) }
            if (cookies.isNotEmpty()) connection.setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            cookies["XSRF-TOKEN"]?.let { connection.setRequestProperty("X-XSRF-TOKEN", URLDecoder.decode(it, "UTF-8")) }
            if (body != null) {
                connection.setRequestProperty("Content-Type", type)
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            remember(connection)
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            return Reply(status, stream?.use { it.readBytes() } ?: ByteArray(0))
        } catch (e: IOException) {
            val stranger = generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException || it is SSLPeerUnverifiedException }
            throw DiaryException(DiaryProblem.OTHER, when {
                stranger -> if (trust != null) WRONG_SERVER else UNKNOWN_SERVER
                failure == OFFLINE && trust == null -> CLOUD_OFFLINE
                else -> failure
            })
        } finally {
            connection.disconnect()
        }
    }

    private fun remember(connection: HttpURLConnection) {
        connection.headerFields.filterKeys { it?.equals("Set-Cookie", ignoreCase = true) == true }.values.flatten().forEach { header ->
            val (name, value) = header.substringBefore(';').split('=', limit = 2).takeIf { it.size == 2 } ?: return@forEach
            if (value.isEmpty()) cookies.remove(name.trim()) else cookies[name.trim()] = value.trim()
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        /** Sunucu servisi en çok iki kez 60 saniye bekler. */
        const val PHOTO_TIMEOUT = 130_000
        const val FILE_TIMEOUT = 60_000
        val OFFLINE get() = tr("Sunucuya ulaşılamadı. Bilgisayarda sunucunun çalıştığını ve telefonun aynı ağa bağlı olduğunu kontrol edin.")
        val CLOUD_OFFLINE get() = tr("Sunucuya ulaşılamadı. Adresi ve internet bağlantınızı kontrol edin.")
        val OLD_SERVER get() = tr("Bilgisayardaki sunucu eski sürüm; bu bölüm için güncelleyin.")
        val UNEXPECTED get() = tr("Sunucu beklenmeyen bir yanıt verdi.")
        val WRONG_SERVER get() = tr("Güvenlik kodu bu adresteki sunucuyla uyuşmuyor. Şifreniz gönderilmedi. Adresi ve kodu bilgisayarda yazan ile karşılaştırın.")
        val UNKNOWN_SERVER get() = tr("Bu adresteki sunucunun kimliği doğrulanamadı. Şifreniz gönderilmedi. Evdeki bilgisayara bağlanıyorsanız güvenlik kodunu da yazın.")
        fun pathPart(id: String): String = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
    }
}

/**
 * Sunucunun sertifikasını bir sertifika kuruluşu değil, kullanıcının bilgisayardan okuyup yazdığı kod tanıtır. Kod,
 * sertifikanın SHA-256 özetinin ilk 80 bitidir; arka uçtaki PhoneConnection aynı hesabı yapar.
 */
internal class OnlyThisServer(private val code: String) : X509TrustManager {
    fun accepts(certificate: Certificate) = serverCode(certificate.encoded) == code

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (chain.isEmpty() || !accepts(chain[0])) throw CertificateException(tr("Güvenlik kodu uyuşmuyor"))
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("Kullanılmaz")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

internal fun serverCode(certificate: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(certificate).take(10)
        .joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }
        .chunked(5) { "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[it.toString().toInt(2)] }.joinToString("")
