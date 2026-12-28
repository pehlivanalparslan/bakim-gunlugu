package org.bakimgunlugu.core

import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** [token], Nightscout yönetim ekranında açılan erişim anahtarıdır; herkese açık sitede gerekmez. */
@Serializable
@SerialName("nightscout")
@ConsistentCopyVisibility
data class NightscoutLogin internal constructor(internal val site: String, internal val token: String?) : SourceLogin {
    override val vendor get() = Vendor.NIGHTSCOUT
    override val account: String get() = URI(site).host
    override fun makeSource(): GlucoseSource = NightscoutClient(this)
    override fun toString() = "NightscoutLogin"

    companion object {
        /** Adres geçersizse veya şifresizse (http) null döner. */
        fun parse(address: String, token: String): NightscoutLogin? {
            val trimmed = address.trim()
            val uri = try {
                URI(if ("://" in trimmed) trimmed else "https://$trimmed")
            } catch (e: URISyntaxException) { return null }
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty()) return null
            // Tarayıcıdan kopyalanan adresin sorgu kısmı atılır.
            val port = if (uri.port >= 0) ":${uri.port}" else ""
            return NightscoutLogin("https://${uri.host}$port${uri.rawPath.trimEnd('/')}", token.trim().ifEmpty { null })
        }
    }
}

/** Nightscout'un belgelenmiş REST API'si (v1), yalnız okuma. */
internal class NightscoutClient(private val login: NightscoutLogin, private val send: Transport = ::sendHttp) : InsulinSource, LoopStatusSource {
    override fun readings(minutes: Int): List<GlucoseReading> {
        val since = Instant.now().minusSeconds(minutes * 60L).toEpochMilli()
        // Bazı sensörler dakikada bir ölçer; count buna göredir.
        return parseNightscout(get("entries/sgv.json?find%5Bdate%5D%5B%24gte%5D=$since&count=$minutes"))
    }

    override fun insulin(from: Instant, to: Instant): InsulinLog {
        fun limit(name: String, time: Instant) =
            "find%5Bcreated_at%5D%5B%24$name%5D=${URLEncoder.encode(time.truncatedTo(ChronoUnit.SECONDS).toString(), "UTF-8")}"
        // Aralıktan önce başlayıp süren bazal ve onu bitiren sonraki kayıt da gelsin diye iki yandan 12 saat fazla istenir.
        val body = get("treatments.json?${limit("gte", from.minusSeconds(MARGIN))}&${limit("lte", to.plusSeconds(MARGIN))}&count=$TREATMENT_LIMIT")
        val now = Instant.now()
        val log = parseTreatments(body, from, now, TREATMENT_LIMIT)
        // Eski günler tamamlanmıştır; son dakikaların bilindiği ayrıca sınanır.
        if (Duration.between(to, now) > LIVE) return log.copy(to = to)
        val newest = listOfNotNull(lastUpload(now), log.boluses.firstOrNull()?.time, log.basals.firstOrNull()?.start).maxOrNull() ?: from
        return log.copy(to = if (Duration.between(newest, now) <= LIVE) to else newest)
    }

    /**
     * Kayıtları siteye yazan uygulama durmuşsa "doz yok" ile "doz bilinmiyor" ayrılamaz. Loop ve OpenAPS türevleri her
     * çalışmada durum yazar; onlar yoksa (xDrip+ ile CareLink gibi) aynı köprüden gelen son şeker ölçümüne bakılır.
     */
    private fun lastUpload(now: Instant): Instant? {
        fun newest(path: String, time: (JsonObject) -> Instant?) =
            (decodeOrNull(ListSerializer(JsonObject.serializer()), get("$path&count=1")) ?: serviceChanged()).mapNotNull(time).maxOrNull()
        val since = now.minus(Duration.ofDays(3))
        val created = URLEncoder.encode(since.truncatedTo(ChronoUnit.SECONDS).toString(), "UTF-8")
        val statuses = listOf("loop", "openaps").mapNotNull { kind ->
            newest("devicestatus.json?find%5Bcreated_at%5D%5B%24gte%5D=$created&find%5B$kind%5D%5B%24exists%5D=true") { it.textOf("created_at")?.let { at -> runCatching { OffsetDateTime.parse(at).toInstant() }.getOrNull() } }
        }
        return statuses.maxOrNull()
            ?: newest("entries/sgv.json?find%5Bdate%5D%5B%24gte%5D=${since.toEpochMilli()}") { it.numberOf("date")?.let { at -> Instant.ofEpochMilli(at.toLong()) } }
    }

    override fun loopStatus(now: Instant): LoopStatus {
        fun since(time: Instant) = "find%5Bcreated_at%5D%5B%24gte%5D=" + URLEncoder.encode(time.truncatedTo(ChronoUnit.SECONDS).toString(), "UTF-8")
        // Yanıt yeniden eskiye gelir. Aynı yere telefonun pil kaydı gibi başka durumlar da yazılır; yalnız Loop ve OpenAPS kayıtları istenir.
        fun statuses(kind: String) = get("devicestatus.json?${since(now.minus(LoopStatus.LOOKBACK))}&find%5B$kind%5D%5B%24exists%5D=true&count=$STATUS_LIMIT")
        val both = listOf("loop", "openaps").map { decodeOrNull(JsonArray.serializer(), statuses(it)) ?: serviceChanged() }.flatten()
        // Sorgudaki / işaretleri Nightscout'ta düzenli ifadedir.
        val changes = get("treatments.json?${since(now.minus(Duration.ofDays(LoopStatus.CHANGE_DAYS)))}&find%5BeventType%5D=%2F%5E%28Sensor%7CSite%29%20%2F&count=50")
        return parseLoopStatus(JsonArray(both).toString(), changes, now)
    }

    private fun get(path: String): String {
        val token = login.token?.let { "&token=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val reply = send.perform(HttpRequest("${login.site}/api/v1/$path$token", mapOf("Accept" to "application/json")))
        return when (reply.status) {
            200 -> reply.body
            401, 403 -> throw SourceException(SourceError.BAD_LOGIN)
            else -> serviceChanged()
        }
    }

    private companion object {
        const val MARGIN = 12 * 3600L
        /** Döngü ve sensör 5 dakikada bir yazar; bundan eski son kayıt aktarımın durduğunu gösterir. */
        val LIVE: Duration = Duration.ofMinutes(15)
        /** Tek yanıtta istenen en çok tedavi kaydı. 5 dakikada bir mikrobolus ve bazal günde yaklaşık 600 kayıttır. */
        const val TREATMENT_LIMIT = 2000
        /** Kayıtlar tahmin eğrisi de taşır; son durum için birkaç saatlik kayıt yeter. */
        const val STATUS_LIMIT = 36
    }
}

@Serializable
private class NightscoutEntry(val sgv: Double, val date: Double, val direction: String? = null)

internal fun parseNightscout(text: String): List<GlucoseReading> {
    val entries = decodeOrNull(ListSerializer(NightscoutEntry.serializer()), text) ?: serviceChanged()
    return entries
        // 13'ten küçük değerler ölçüm değil, sensör hata kodudur. İki yükleyici aynı ölçümü gönderebilir.
        .filter { it.sgv >= 13 }
        .distinctBy { it.date }
        .map { GlucoseReading(Instant.ofEpochMilli(it.date.toLong()), it.sgv.roundToInt(), Trend.named(it.direction)) }
        .sortedBy { it.time }
}

/** Tedavi kaydı. Alanların çoğunu kaydı yazan uygulama seçer (Loop, AndroidAPS, elle giriş…), bu yüzden hepsi isteğe bağlıdır. */
private class Treatment(private val fields: JsonObject) {
    private fun text(key: String) = (fields[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun flag(key: String) = (fields[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    // Bazı uygulamalar sayıyı metin olarak yazar.
    private fun number(key: String) = (fields[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }

    val eventType = text("eventType").orEmpty()
    val time = (text("created_at") ?: text("timestamp"))?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
    // Aynı kayıt iki kez yüklenirse uygulamanın verdiği kimlik aynı kalır, Nightscout'unki değişir.
    val id = text("syncIdentifier") ?: text("identifier") ?: text("_id") ?: "$eventType-${text("created_at").orEmpty()}"
    // Nightscout v1 sıfırı saklamaz; eksik veya sıfır gelen miktar bu yüzden "bilinmiyor" sayılır.
    val insulin = number("insulin")?.takeIf { it > 0 }
    val programmed = number("programmed")
    val rate = number("absolute") ?: number("rate")
    val percent = number("percent")
    val seconds = ((number("duration") ?: 0.0) * 60).toLong()
    private val type = text("type")?.lowercase(Locale.ROOT)
    val automatic = flag("automatic") == true || flag("isSMB") == true || type == "smb" || eventType == "SMB"
    val extended = eventType == "Combo Bolus" || type == "square" || type == "dual"
    val deleted = flag("isValid") == false
    val enteredBy = text("enteredBy")?.ifEmpty { null }

    val isSuspend = "Suspend" in eventType
    val isResume = "Resume" in eventType
    private val isTempBasal = "Temp Basal" in eventType
    // Yalnız karbonhidrat içeren "Meal Bolus" bir öğün kaydıdır.
    val isBolus = !isTempBasal && (insulin != null || programmed != null ||
        (tr("Bolus") in eventType || eventType == "SMB") && (number("carbs") ?: 0.0) == 0.0)
    val isInsulin = isBolus || isTempBasal || isSuspend || isResume
}

internal fun parseTreatments(text: String, since: Instant, now: Instant, limit: Int): InsulinLog {
    val all = decodeOrNull(ListSerializer(JsonObject.serializer()), text) ?: serviceChanged()
    val insulin = all.map(::Treatment).filter { !it.deleted && it.isInsulin }
    val records = insulin.mapNotNull { record -> record.time?.let { it to record } }
        // Henüz başlamamış kayıt gösterilmez; küçük saat farkına izin verilir.
        .filter { (time) -> time <= now.plusSeconds(5 * 60) }
        .sortedByDescending { it.first }
        .distinctBy { it.second.id }

    val boluses = records.filter { (time, record) -> record.isBolus && time >= since }.map { (time, it) ->
        Bolus(it.id, time, it.insulin, it.programmed, it.automatic, it.extended, it.enteredBy)
    }

    val basals = mutableListOf<Basal>()
    // Bir sonraki bazal olayının başlangıcı; yeni kayıt eskisinin yerine geçer.
    var next: Instant? = null
    for ((time, record) in records) {
        if (record.isBolus) continue
        val end = listOfNotNull(if (record.isSuspend) null else time.plusSeconds(record.seconds), next).minOrNull()
        next = time
        // Süresi sıfır olan kayıt, önceki geçici bazalı bitirir.
        if (record.isResume || end != null && end <= maxOf(time, since)) continue
        val rate = when {
            record.isSuspend -> BasalRate.Suspended
            record.rate != null -> BasalRate.UnitsPerHour(record.rate)
            record.percent != null -> BasalRate.Percent(record.percent)
            else -> BasalRate.Unknown
        }
        basals += Basal(record.id, time, end, rate)
    }
    return InsulinLog(boluses, basals, incomplete = all.size >= limit || insulin.any { it.time == null }, from = since, to = now)
}
