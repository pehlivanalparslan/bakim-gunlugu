package org.bakimgunlugu.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.Duration
import java.time.Instant
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

// Ekran yalnız bu dosyadaki tipleri bilir. Yeni sağlayıcı için: Vendor ve SourceLogin'e birer seçenek,
// GlucoseSource'u uygulayan bir istemci ve giriş formunda alanları eklenir. Kaynak insülin de veriyorsa istemci
// InsulinSource'u da uygular (Insulin.kt). iOS'taki karşılığı: GlucoseSource.swift.

enum class Vendor(
    val title: String,
    /** Seçim listesinde adın altındaki açıklama. */
    private val viaKey: String,
    private val introKey: String,
    private val loginNoteKey: String,
    private val emptyNoteKey: String,
    /** Kaynağın verdiği ve ekranda gösterilen geçmiş. */
    val historyHours: Int,
) {
    DEXCOM(
        "Dexcom",
        trKey("G7 dahil, Dexcom hesabıyla"),
        trKey("Sensörü takan kişinin Dexcom hesabını girin; Follow hesabı olmaz."),
        trKey("Telefon numarasıyla açılan hesapta numarayı ülke koduyla yazın (+90…). Bu, Dexcom'un resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir."),
        trKey("Dexcom uygulamasında Paylaşım'ın açık ve en az bir takipçi ekli olduğunu kontrol edin."),
        24,
    ),
    LIBRE(
        "FreeStyle Libre",
        trKey("LibreLinkUp hesabıyla"),
        trKey("Takip uygulaması LibreLinkUp'ın hesabını girin."),
        trKey("Sensörü takan kişi, Libre uygulamasından bu hesaba davet göndermiş ve davet kabul edilmiş olmalı. Şifreniz saklanmaz. Bu, Abbott'un resmi bağlantısı değildir; haber verilmeden çalışmaz hale gelebilir."),
        trKey("Sensörü takan kişinin telefonunun internete bağlı olduğunu ve LibreLinkUp uygulamasında değerin göründüğünü kontrol edin."),
        12,
    ),
    NIGHTSCOUT(
        "Nightscout",
        trKey("Kendi sitenizden"),
        trKey("Kendi Nightscout sitenizin adresini girin."),
        trKey("Site herkese açık değilse okuma yetkili (readable) bir erişim anahtarı gerekir."),
        trKey("Nightscout sitenize veri gelip gelmediğini kontrol edin."),
        24,
    );

    val via get() = trOf(viaKey)
    /** Bağlantı ekranında başlığın altında yazan, hangi hesabın girileceği. */
    val intro get() = trOf(introKey)
    val loginNote get() = trOf(loginNoteKey)
    val emptyNote get() = trOf(emptyNoteKey)
}

/** Kullanıcının seçtiği kaynak ve giriş bilgisi. Yalnız telefonda, şifrelenmiş olarak saklanır. */
@Serializable
sealed interface SourceLogin {
    val vendor: Vendor
    /** Ekranda görünen hesap adı; şifre veya anahtar içermez. */
    val account: String
    /** Bir hesap birden çok kişiyi takip edebiliyorsa değerin kime ait olduğu; ekranda değerin yanında yazılır. */
    val person: String? get() = null

    fun makeSource(): GlucoseSource
}

/** Saklanan giriş. Kaynak reddettiyse uygulama yeniden açılınca da kendiliğinden denemez; hesap kilitlenmesin. */
@Serializable
data class SavedSource(
    val login: SourceLogin, val rejected: SourceError? = null,
    /** Bildirim ve ana ekran bileşeni için son bilinen ölçüm. */
    val last: GlucoseReading? = null,
    /** Kişi bu hesabın verilerinin kişisel günlüğe kaydedilmesini istedi. */
    val toDiary: Boolean = false,
    /** Kaynağın eski ölçümleri günlüğe bir kez aktarıldı. */
    val historySent: Boolean = false,
    /** İnsülin kayıtları günlüğe bu ana kadar aktarıldı (epoch saniye). Uygulama uzun süre açılmazsa ara buradan tamamlanır. */
    val insulinSentTo: Long? = null,
    /** [last] ölçümünün telefona ulaştığı an (epoch milisaniye). */
    val arrivedAt: Long? = null,
    /** Kişinin yazdığı ad; yoksa kaynağın verdiği ad gösterilir. */
    val name: String? = null,
) {
    val person get() = name ?: login.person

    /** Aynı eski ölçüm yeniden indirilince ulaşma anı değişmez. */
    fun received(reading: GlucoseReading?, now: Instant) = when {
        reading == null -> this
        reading.time.toEpochMilli() == last?.time?.toEpochMilli() -> copy(last = reading)
        // Saat hatasıyla gelecekte görünen ölçüm, sonraki doğru ölçümleri engellemez.
        last != null && reading.time < last.time && !last.isAhead(now) -> this
        else -> copy(last = reading, arrivedAt = now.toEpochMilli())
    }
}

interface GlucoseSource {
    /**
     * Son [minutes] dakikanın ölçümleri, eskiden yeniye. Hatalar [SourceException] olur.
     * Engelleyen çağrıdır; arka plan iş parçacığında çalıştırın.
     */
    fun readings(minutes: Int): List<GlucoseReading>
}

/** Eskiden yeniye; geç gelen araya girer, yinelenen bir kez sayılır. */
fun inOrder(readings: List<GlucoseReading>) = readings.associateBy { it.time.toEpochMilli() }.values.sortedBy { it.time }

class SourceException(val error: SourceError) : Exception(error.name)

/** [needsSignIn] doğruysa sorgulama durur; kişinin yeniden giriş yapması gerekir. */
enum class SourceError(val needsSignIn: Boolean) {
    /** Hesap kilitlenmesin diye kendiliğinden yeniden denenmez. */
    BAD_LOGIN(true),
    LOCKED(true),
    /** Saklanan oturum artık geçerli değil. */
    SESSION_ENDED(true),
    /** Kişinin sağlayıcının kendi uygulamasında onay vermesi gerekiyor. */
    ACTION_NEEDED(true),
    /** Hesap kimseyi takip etmiyor. */
    NO_PERSON(true),
    OFFLINE(false),
    /** Beklenmeyen yanıt: hizmet değişmiş veya geçici olarak bozuk olabilir. */
    SERVICE_CHANGED(false);

    fun text(vendor: Vendor) = when (this) {
        BAD_LOGIN -> tr("{0} girişi kabul etmedi. Bilgileri kontrol edin.", vendor.title)
        LOCKED -> tr("Çok fazla hatalı deneme yapıldı. {0} girişi bir süre kapattı; daha sonra yeniden deneyin.", vendor.title)
        SESSION_ENDED -> tr("{0} oturumu sona erdi. Yeniden giriş yapın.", vendor.title)
        ACTION_NEEDED -> tr("Hesabınızda bekleyen bir onay var. LibreLinkUp uygulamasını açıp onaylayın, sonra yeniden giriş yapın.")
        NO_PERSON -> tr("Bu hesap henüz kimseyi takip etmiyor. Sensörü takan kişi LibreLinkUp daveti göndermeli, siz de daveti kabul etmelisiniz.")
        OFFLINE -> tr("{0} sunucusuna ulaşılamıyor. İnternet bağlantısını kontrol edin.", vendor.title)
        SERVICE_CHANGED -> tr("{0} beklenmeyen bir yanıt verdi. Güncel değer için sensörün kendi uygulamasına bakın.", vendor.title)
    }
}

/** [wireName]: Dexcom ve Nightscout aynı yön adlarını kullanır. Hesaplanamayan yön null olur. */
enum class Trend(val wireName: String, private val spokenKey: String, val arrow: String) {
    DOUBLE_UP("DoubleUp", trKey("çok hızlı yükseliyor"), "↑↑"),
    UP("SingleUp", trKey("hızlı yükseliyor"), "↑"),
    SLIGHT_UP("FortyFiveUp", trKey("yükseliyor"), "↗"),
    FLAT("Flat", trKey("sabit"), "→"),
    SLIGHT_DOWN("FortyFiveDown", trKey("düşüyor"), "↘"),
    DOWN("SingleDown", trKey("hızlı düşüyor"), "↓"),
    DOUBLE_DOWN("DoubleDown", trKey("çok hızlı düşüyor"), "↓↓");

    val spoken get() = trOf(spokenKey)

    companion object {
        fun named(name: String?) = entries.firstOrNull { it.wireName == name }
    }
}

@Serializable
data class GlucoseReading(@Serializable(InstantMillis::class) val time: Instant, val mgdl: Int, val trend: Trend?) {
    /** Sensör 40–400 dışında sayı vermez; kaynaklar bu durumda 39 ve 401 gönderir. */
    val valueText get() = if (inRange) "$mgdl mg/dL" else "$shortText ($rangeText)"
    /** Büyük yazılan kısım; sensörün ölçebildiği aralığın dışında sayı yerine sözcüktür. */
    val shortText get() = if (mgdl < 40) tr("DÜŞÜK") else if (mgdl > 400) tr("YÜKSEK") else "$mgdl"
    /** Büyük değerin yanındaki birim veya ölçüm sınırı. */
    val rangeText get() = if (mgdl < 40) tr("40 altı") else if (mgdl > 400) tr("400 üstü") else "mg/dL"
    /** Dar alan (durum çubuğu, bildirim simgesi) için kısa değer. */
    val compactText get() = if (mgdl < 40) "<40" else if (mgdl > 400) ">400" else "$mgdl"
    private val inRange get() = mgdl in 40..400

    fun ageMinutes(now: Instant) = max(0, Duration.between(time, now).toMinutes())

    /** 15 dakikadan eski ölçüm güncel sayılmaz. Gelecekteki saat, saat ayarının yanlış olduğunu gösterir. */
    fun isStale(now: Instant): Boolean {
        val age = Duration.between(time, now)
        return age > Duration.ofMinutes(15) || isAhead(now)
    }

    fun isAhead(now: Instant) = Duration.between(time, now) < Duration.ofMinutes(-5)
}

private object InstantMillis : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("InstantMillis", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeLong(value.toEpochMilli())
    override fun deserialize(decoder: Decoder): Instant = Instant.ofEpochMilli(decoder.decodeLong())
}

/**
 * Bir sonraki sorguya kadar beklenecek süre. Sensör 5 dakikada bir ölçer; yeni ölçüm bekleniyorsa
 * dakikada bir bakılır. Art arda hatalarda aralık 5 dakikaya kadar açılır.
 */
fun nextPoll(lastReading: Instant?, now: Instant, failures: Int): Duration {
    if (failures > 0) return Duration.ofSeconds(min(300L, 30L shl (min(failures, 5) - 1)))
    val untilNext = lastReading?.let { Duration.between(now, it.plusSeconds(5 * 60 + 15)) }
    if (untilNext == null || untilNext <= Duration.ZERO) return Duration.ofMinutes(1)
    return minOf(untilNext, Duration.ofSeconds(315))
}

internal class HttpRequest(val url: String, val headers: Map<String, String>, val body: String? = null)
internal class HttpReply(val body: String, val status: Int)

/** İstek gönderir; gövde varsa POST, yoksa GET. Bağlantı kurulamazsa IOException fırlatır. Testlerde değiştirilir. */
internal typealias Transport = (HttpRequest) -> HttpReply

internal fun sendHttp(request: HttpRequest): HttpReply {
    val connection = URI(request.url).toURL().openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 20_000
        connection.readTimeout = 20_000
        // Şifre ve sağlık verisi önbelleğe yazılmaz.
        connection.useCaches = false
        request.headers.forEach(connection::setRequestProperty)
        request.body?.let { body ->
            // Şifre taşıyan istek başka bir adrese kendiliğinden yönlenmez.
            connection.instanceFollowRedirects = false
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        return HttpReply(stream?.use { it.readBytes().decodeToString() }.orEmpty(), status)
    } finally {
        connection.disconnect()
    }
}

internal fun Transport.perform(request: HttpRequest): HttpReply =
    try { this(request) } catch (e: IOException) { throw SourceException(SourceError.OFFLINE) }

internal val sourceJson = Json { ignoreUnknownKeys = true }

/** Beklenen biçimde değilse null döner. */
internal fun <T> decodeOrNull(type: DeserializationStrategy<T>, text: String): T? =
    try { sourceJson.decodeFromString(type, text) } catch (e: IllegalArgumentException) { null }

private val uuid = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
internal fun isUuid(text: String) = uuid.matches(text)

internal fun serviceChanged(): Nothing = throw SourceException(SourceError.SERVICE_CHANGED)
