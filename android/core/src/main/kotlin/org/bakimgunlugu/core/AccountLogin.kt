package org.bakimgunlugu.core

import java.net.URLEncoder
import java.time.Instant
import kotlin.math.abs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// Eversense, Medtrum, twiist, Tandem ve Glooko: e-posta ve şifreyle girilen, belgelenmemiş hizmetler. Hiçbiri gerçek bir
// hesapla denenmedi. Uç noktalar her istemcinin başında yazan açık kaynaklı projelerle aynıdır; kod onlardan alınmadı.
// Yalnız okurlar. Birimi veya saati kesin olmayan yanıt gösterilmez, reddedilir. iOS'taki karşılığı: AccountLogin.swift.

/** Oturumları kısa sürdüğü için şifre de saklanır. [personId] takip edilen kişidir; kendi hesabıysa boştur. */
@Serializable
@SerialName("account")
data class AccountLogin(
    override val vendor: Vendor, val email: String, val password: String, val us: Boolean = false,
    override val person: String? = null, override val personId: String? = null,
) : SourceLogin {
    override val account get() = email
    override fun makeSource(): GlucoseSource = client(this, ::sendHttp)
    override fun toString() = "AccountLogin"
}

private fun client(login: AccountLogin, send: Transport): GlucoseSource = when (login.vendor) {
    Vendor.EVERSENSE -> EversenseClient(login, send)
    Vendor.MEDTRUM -> MedtrumClient(login, send)
    Vendor.TWIIST -> TwiistClient(login, send)
    Vendor.TANDEM -> TandemClient(login, send)
    Vendor.GLOOKO -> GlookoClient(login, send)
    Vendor.DEXCOM, Vendor.LIBRE, Vendor.NIGHTSCOUT, Vendor.HEALTH -> error("${login.vendor} bu girişi kullanmaz")
}

/** Hesabın takip ettiği herkes için birer giriş döndürür; liste boş olmaz. Engelleyen çağrıdır. */
fun findPeople(request: SourceDraft.Request.People): List<SourceLogin> = findPeople(request, ::sendHttp)

internal fun findPeople(request: SourceDraft.Request.People, send: Transport): List<SourceLogin> {
    if (request.vendor == Vendor.HEALTH) return HealthLogin.choices(HealthRecords.phone)
    if (request.vendor == Vendor.LIBRE) return LibreLogin.signIn(request.email, request.password, send)
    val login = AccountLogin(request.vendor, request.email, request.password, request.us)
    val people = (client(login, send) as FollowerSource).people()
    if (people.isEmpty()) throw SourceException(SourceError.NO_PERSON)
    return people.map { login.copy(person = it.name.ifBlank { tr("Adsız") }.trim(), personId = it.id) }
}

internal class Person(val id: String, val name: String)

internal interface FollowerSource : GlucoseSource {
    fun people(): List<Person>
}

/** Oturumu saklar; süresi dolarsa bir kez yeniden giriş yapar. */
internal abstract class SessionSource<S : Any> : GlucoseSource {
    /** İstek, oturum geçersiz olduğu için reddedildi. */
    protected class Expired : Exception()

    private var session: S? = null

    protected abstract fun signIn(): S

    @Synchronized
    protected fun <T> signedIn(block: (S) -> T): T {
        repeat(2) {
            val current = session ?: signIn().also { session = it }
            try { return block(current) } catch (e: Expired) { session = null }
        }
        serviceChanged()
    }
}

internal fun form(vararg fields: Pair<String, String>) =
    fields.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }

internal val formHeaders = mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")

internal fun json(text: String): JsonElement = decodeOrNull(JsonElement.serializer(), text) ?: serviceChanged()

internal val JsonElement.fields get() = this as? JsonObject ?: serviceChanged()
internal val JsonElement.items get() = this as? JsonArray ?: serviceChanged()

/** Projeler aynı alanı farklı büyük-küçük harfle yazar. */
internal fun JsonObject.any(name: String): JsonElement? = get(name) ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
internal fun JsonObject.textOf(name: String) = (any(name) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.numberOf(name: String) = textOf(name)?.toDoubleOrNull()?.takeIf { it.isFinite() }

/**
 * Son ölçüm geçmişten ayrı gelir ve yön yalnız ondadır. Geçmişte de varsa iki kez sayılmaz; ikisinin saati birkaç
 * saniye ayrı yazılabilir.
 */
internal fun withLatest(history: List<GlucoseReading>, latest: GlucoseReading?) =
    inOrder(history.filter { latest == null || abs(it.time.epochSecond - latest.time.epochSecond) >= 60 } + listOfNotNull(latest))

/** Geçmiş okunamazsa son ölçüm yine gösterilir. */
internal fun historyOrNone(block: () -> List<GlucoseReading>) = try { block() } catch (e: SourceException) {
    if (e.error == SourceError.SERVICE_CHANGED) emptyList() else throw e
}

/** Milisaniye yerine saniye gönderen veya bozuk saatler güncel ölçüm sanılmasın. */
internal fun epoch(seconds: Double?): Instant {
    if (seconds == null || seconds !in 1.4e9..4e9) serviceChanged()
    return Instant.ofEpochSecond(seconds.toLong())
}
