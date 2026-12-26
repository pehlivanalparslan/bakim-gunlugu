package org.bakimgunlugu.core

import java.security.MessageDigest
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

// LibreLinkUp: Abbott'un takip uygulamasının kullandığı, belgelenmemiş hizmet. Abbott haber vermeden değiştirebilir.
// Uç noktalar ve başlıklar açık kaynaklı pylibrelinkup ile aynıdır.

/**
 * Bir LibreLinkUp hesabının takip ettiği tek kişi. Şifre saklanmaz; girişte alınan oturum anahtarı saklanır.
 * [accountId], Abbott'un her istekte istediği, hesap kimliğinin SHA-256 özetidir.
 */
@Serializable
@SerialName("libre")
data class LibreLogin(
    val email: String, override val person: String, val patientId: String,
    internal val server: String, internal val token: String, internal val accountId: String,
) : SourceLogin {
    override val vendor get() = Vendor.LIBRE
    override val account get() = email
    override val personId get() = patientId
    override fun makeSource(): GlucoseSource = LibreLinkUpClient(this)
    override fun toString() = "LibreLogin"

    companion object {
        /** Hesabın takip ettiği herkes için birer giriş döndürür; liste boş olmaz. Engelleyen çağrıdır. */
        fun signIn(email: String, password: String): List<LibreLogin> = signIn(email, password, ::sendHttp)

        internal fun signIn(email: String, password: String, send: Transport): List<LibreLogin> {
            var server = "https://api-eu.libreview.io"
            // Hesap başka bölgedeyse sunucu oraya yönlendirir.
            repeat(3) {
                val body = JsonObject(mapOf("email" to JsonPrimitive(email), "password" to JsonPrimitive(password))).toString()
                val reply = send.perform(HttpRequest("$server/llu/auth/login", libreHeaders(), body))
                val session = libreData(LibreSession.serializer(), reply, signingIn = true)
                if (session.redirect == true) {
                    server = regionServer(session.region)
                    return@repeat
                }
                val userId = session.user?.id
                val token = session.authTicket?.token
                if (userId.isNullOrEmpty() || token.isNullOrEmpty()) serviceChanged()
                val accountId = MessageDigest.getInstance("SHA-256").digest(userId.toByteArray())
                    .joinToString("") { "%02x".format(Locale.ROOT, it) }
                val list = send.perform(HttpRequest("$server/llu/connections", libreHeaders(token, accountId)))
                val people = libreData(ListSerializer(LibrePerson.serializer()), list)
                if (people.isEmpty()) throw SourceException(SourceError.NO_PERSON)
                return people.map {
                    if (!isUuid(it.patientId)) serviceChanged()
                    val name = listOfNotNull(it.firstName, it.lastName).joinToString(" ").trim()
                    LibreLogin(email, name.ifEmpty { tr("Adsız") }, it.patientId.lowercase(Locale.ROOT), server, token, accountId)
                }
            }
            serviceChanged()
        }
    }
}

@Serializable
private class LibreSession(
    val redirect: Boolean? = null, val region: String? = null, val user: User? = null, val authTicket: Ticket? = null,
) {
    @Serializable class User(val id: String)
    @Serializable class Ticket(val token: String)
}

@Serializable
private class LibrePerson(val patientId: String, val firstName: String? = null, val lastName: String? = null)

private val regionName = Regex("[a-z0-9]{2,4}")

/** Şifre bu adrese gönderileceği için bölge adı yalnız Abbott'un alan adında kalacak biçimde kabul edilir. */
private fun regionServer(region: String?): String {
    val name = region?.lowercase(Locale.ROOT)
    if (name == null || !regionName.matches(name)) serviceChanged()
    return if (name == "ru") "https://api.libreview.ru" else "https://api-$name.libreview.io"
}

private fun libreHeaders(token: String? = null, accountId: String? = null) = buildMap {
    put("Content-Type", "application/json")
    put("Accept", "application/json")
    put("Cache-Control", "no-cache")
    put("product", "llu.android")
    // Abbott eski sürümleri 403 ve durum 920 ile reddeder; yanıttaki minimumVersion buraya yazılır.
    put("version", "4.16.0")
    token?.let { put("Authorization", "Bearer $it") }
    accountId?.let { put("Account-Id", it) }
}

/** Hata, HTTP 200 yanıtının içindeki `status` alanında da gelebilir. */
private fun <T> libreData(type: DeserializationStrategy<T>, reply: HttpReply, signingIn: Boolean = false): T {
    val root = decodeOrNull(JsonElement.serializer(), reply.body) as? JsonObject
    val status = (root?.get("status") as? JsonPrimitive)?.intOrNull
    val data = root?.get("data")
    if (reply.status == 401) throw SourceException(if (signingIn) SourceError.BAD_LOGIN else SourceError.SESSION_ENDED)
    // Veri okurken gelen 429 geçicidir; sorgu aralığı açılarak yeniden denenir.
    if (signingIn && (reply.status == 429 || status == 429)) throw SourceException(SourceError.LOCKED)
    if (reply.status != 200) serviceChanged()
    // Kullanım koşulu, gizlilik metni veya e-posta onayı bekliyor; onayı kişi Abbott'un uygulamasında verir.
    val step = (data as? JsonObject)?.get("step") as? JsonObject
    if (step?.get("type") is JsonPrimitive) throw SourceException(SourceError.ACTION_NEEDED)
    if (signingIn && status == 2) throw SourceException(SourceError.BAD_LOGIN)
    if (status != 0 || data == null) serviceChanged()
    return try { sourceJson.decodeFromJsonElement(type, data) } catch (e: IllegalArgumentException) { serviceChanged() }
}

internal class LibreLinkUpClient(private val login: LibreLogin, private val send: Transport = ::sendHttp) : GlucoseSource {
    /** LibreLinkUp en çok yaklaşık son 12 saati verir. */
    override fun readings(minutes: Int): List<GlucoseReading> {
        val url = "${login.server}/llu/connections/${login.patientId}/graph"
        val reply = send.perform(HttpRequest(url, libreHeaders(login.token, login.accountId)))
        val since = Instant.now().minusSeconds(minutes * 60L)
        return libreReadings(libreData(LibreGraph.serializer(), reply)).filter { it.time >= since }
    }
}

@Serializable
internal class LibreGraph(val connection: Connection, val graphData: List<Item>? = null) {
    @Serializable class Connection(val glucoseMeasurement: Item? = null)
    @Serializable class Item(
        @SerialName("FactoryTimestamp") val factoryTimestamp: String,
        @SerialName("ValueInMgPerDl") val valueInMgPerDl: Double,
        @SerialName("TrendArrow") val trendArrow: Int? = null,
        val isHigh: Boolean? = null,
        val isLow: Boolean? = null,
    )
}

/** AM ve PM elle verilir; telefonun dil verisine bağlı kalmaz. */
private val libreClock = DateTimeFormatterBuilder().appendPattern("M/d/yyyy h:mm:ss ")
    .appendText(ChronoField.AMPM_OF_DAY, mapOf(0L to "AM", 1L to "PM")).toFormatter(Locale.US)
private val libreTrends = mapOf(1 to Trend.DOWN, 2 to Trend.SLIGHT_DOWN, 3 to Trend.FLAT, 4 to Trend.SLIGHT_UP, 5 to Trend.UP)

/** Son ölçüm grafikten ayrı gelir ve yön yalnız ondadır. Bozuk tek bir kayıt sessizce atlanmaz, bütün yanıt reddedilir. */
internal fun libreReadings(graph: LibreGraph): List<GlucoseReading> {
    val items = graph.graphData.orEmpty() + listOfNotNull(graph.connection.glucoseMeasurement)
    // Aynı ölçüm iki kez gelirse sonraki, yani yönü olan kalır.
    return items.associate { item ->
        // FactoryTimestamp UTC'dir; Timestamp ise telefonun saatiyle yazılır ve saat dilimi içermez.
        val time = try {
            LocalDateTime.parse(item.factoryTimestamp, libreClock).toInstant(ZoneOffset.UTC)
        } catch (e: DateTimeException) { serviceChanged() }
        if (item.valueInMgPerDl !in 0.0..1000.0) serviceChanged()
        var value = item.valueInMgPerDl.roundToInt()
        // Sensör sınırının dışında değer sınırda kalır ve işaretlenir; diğer kaynaklar gibi 39 ve 401 yazılır.
        if (item.isLow == true && value <= 40) value = 39
        if (item.isHigh == true && value >= 400) value = 401
        if (value <= 0) serviceChanged()
        time to GlucoseReading(time, value, libreTrends[item.trendArrow])
    }.values.sortedBy { it.time }
}
