package org.bakimgunlugu.core

import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Uzman randevuları. Randevunun kimliğini telefon üretir; yinelenen istek ikinci randevu oluşturmaz. */
interface AppointmentDiary {
    /** Sunucuda kapalıysa veya sunucu eskiyse [AppointmentsView.enabled] false olur. */
    fun appointments(): AppointmentsView
    fun professionals(visit: String): List<Professional>
    fun previewSharing(sharing: SharingInput): SharedRecords
    fun book(id: String, booking: Booking)
    fun cancelAppointment(id: String)
    fun share(id: String, sharing: SharingInput)
    fun stopSharing(id: String)
    /** Uzmanın şu anda gördükleri. */
    fun sharedRecords(id: String): SharedRecords
    fun joinCall(id: String): CallPage
}

/** Bilgilendirme, acil durum, bölüm ve süre metinleri sunucudan gelir; her istemcide aynıdır. [sample]: uzmanlar uydurmadır. */
@Serializable
data class AppointmentsView(
    val enabled: Boolean, val sample: Boolean = false, val now: String = "", val mayBook: Boolean = false, val needsPlan: Boolean = false, val emergency: String = "",
    val notice: BookingNotice = BookingNotice("", emptyList()), val kinds: List<NamedCode> = emptyList(), val parts: List<SharePart> = emptyList(),
    val days: List<Int> = emptyList(), val keeps: List<NamedCode> = emptyList(), val appointments: List<Appointment> = emptyList(),
) {
    val ahead get() = appointments.filter { it.ahead }
    val past get() = appointments.filter { !it.ahead }.take(3)
    /** Yüz yüze randevunun bilgilendirmesini vermeyen eski sunucuda yalnız görüntülü görüşme vardır. */
    val visits get() = if (notice.inPerson.isEmpty()) listOf(ONLINE) else listOf(ONLINE, IN_PERSON)
    /** Paket yalnız görüntülü görüşmeyi kapatır. */
    fun locked(visit: String) = needsPlan && visit == ONLINE
    val bookable get() = mayBook && visits.any { !locked(it) }
    /** Hiçbir kayıt kendiliğinden seçili gelmez; en kısa dönem ve süre önerilir. */
    val nothingShared get() = SharingInput(emptyList(), days.first(), keeps.first().code, consent = false)
}

@Serializable
data class NamedCode(val code: String, val name: String)

@Serializable
data class BookingNotice(val version: String, val lines: List<String>, val inPerson: List<String> = emptyList()) {
    fun of(visit: String) = if (visit == ONLINE) lines else inPerson
}

@Serializable
data class SharePart(val code: String, val name: String, val description: String, val allowed: Boolean)

@Serializable
data class Institution(val name: String, val address: String, val phone: String)

@Serializable
data class Professional(
    val id: String, val kind: String, val kindName: String, val name: String, val specialty: String, val about: String? = null,
    val languages: List<String> = emptyList(), val minutes: Int, val institution: Institution? = null, val slots: List<String> = emptyList(),
) {
    /** Boş saatler, Türkiye gününe göre. */
    val slotDays get() = slots.groupBy { turkeyDay(instantOf(it)) }
    val languageNames get() = languages.joinToString { when (it) { "tr" -> tr("Türkçe"); "en" -> tr("İngilizce"); else -> it } }
}

@Serializable
data class Appointment(
    val id: String, val professional: Professional, val visit: String, val startsAt: String, val endsAt: String, val state: String,
    val joinFrom: String? = null, val reason: String? = null, val bookedBy: String, val sharing: Sharing? = null,
) {
    val joinable get() = state == "joinable"
    val ahead get() = joinable || state == "upcoming"
    val visitName get() = visitName(visit)
    val status get() = when (state) { "joinable" -> tr("Katılabilirsiniz"); "cancelled" -> tr("İptal edildi"); "past" -> tr("Geçti"); else -> null }
    /** Başlamış görüşme iptal edilemez. */
    fun cancellable(now: String) = ahead && instantOf(now) < instantOf(startsAt)
}

const val ONLINE = "online"
const val IN_PERSON = "inPerson"
fun visitName(visit: String) = if (visit == ONLINE) tr("Görüntülü görüşme") else tr("Yüz yüze")

@Serializable
data class Sharing(
    val parts: List<String>, val names: List<String>, val days: Int, val keep: String, val opensAt: String, val until: String, val open: Boolean, val ended: Boolean, val givenBy: String,
) {
    val text get() = tr("{0} (son {1} gün).", names.joinToString(), days) + " " +
        if (open) tr("Uzman şu anda görebilir, {0} zamanında kapanır.", formatDateTime(until)) else tr("{0} ile {1} arasında görünür.", formatDateTime(opensAt), formatDateTime(until))
}

/** Seçim değişince eski rıza geçmez. */
@Serializable
data class SharingInput(val parts: List<String>, val days: Int, val keep: String, val consent: Boolean) {
    fun toggled(part: String) = copy(parts = if (part in parts) parts - part else parts + part, consent = false)
    fun within(days: Int) = copy(days = days, consent = false)
    fun until(keep: String) = copy(keep = keep, consent = false)
    /** Onaylanmamış seçim gönderilmez. */
    fun checked(): SharingInput = if (parts.isNotEmpty() && !consent) throw InvalidEntry(tr("Seçtiğiniz kayıtların gösterilmesini onaylayın veya hiçbirini seçmeyin.")) else this
}

@Serializable
data class SharedRecords(val sections: List<SharedSection> = emptyList())

@Serializable
data class SharedSection(val title: String, val lines: List<String>)

@Serializable
data class Booking(
    val professional: String, val visit: String, val startsAt: String, val reason: String? = null, val informed: Boolean, val notEmergency: Boolean, val version: String,
    val sharing: SharingInput? = null,
)

/** Alınmakta olan randevu. Yanıtı kaybolan istek aynı [id] ile yinelenir. */
data class BookingDraft(
    val id: String, val person: Professional, val slot: String, val reason: String = "", val sharing: SharingInput, val informed: Boolean = false, val notEmergency: Boolean = false, val visit: String = ONLINE,
) {
    fun toBooking(view: AppointmentsView): Booking {
        sharing.checked()
        if (!notEmergency) throw InvalidEntry(tr("Randevu acil durum için değildir. Durum acil değilse işaretleyin, acilse 112'yi arayın."))
        if (!informed) throw InvalidEntry(tr("Randevu almak için bilgilendirmeyi okuyup kabul edin."))
        return Booking(person.id, visit, slot, reason.trim().ifEmpty { null }, informed, notEmergency, view.notice.version, sharing.takeIf { it.parts.isNotEmpty() })
    }

    companion object { const val MAX_REASON = 500 }
}

@Serializable
data class VideoCall(val sample: Boolean, val url: String? = null, val ticket: String? = null, val endsAt: String)

/**
 * Sunucunun uygulama içinde açılan görüşme sayfası. Giriş bileti adrese yazılmaz; sayfa açılınca [start] ile verilir.
 * [knows]: güvenlik koduyla tanınan evdeki sunucunun sertifikası mı.
 */
class CallPage(val address: String, val call: VideoCall, val knows: (certificate: ByteArray) -> Boolean) {
    /** Kamera, mikrofon ve sertifika izni yalnız bu sunucunun sayfasına verilir. */
    fun owns(url: String?): Boolean = url != null && origin(url)?.let { it == origin(address) } == true

    /** Sayfanın kodu sayfadan biraz sonra hazır olur; 10 saniye beklenir. */
    fun start(who: String): String {
        val start = json.encodeToString(Start.serializer(), Start(call, who, Language.code))
        return "(function go(n){if(window.bakimGorusme)window.bakimGorusme($start);else if(n)setTimeout(function(){go(n-1)},100)})(100)"
    }

    @Serializable
    private class Start(val call: VideoCall, val who: String, val language: String)

    private companion object {
        val json = Json
        fun origin(url: String) = runCatching { URI(url) }.getOrNull()?.takeIf { it.host != null }?.let { Triple(it.scheme, it.host, if (it.port != -1) it.port else if (it.scheme == "https") 443 else 80) }
    }
}

private val json = Json { ignoreUnknownKeys = true }
fun parseAppointments(text: String): AppointmentsView = json.decodeFromString(AppointmentsView.serializer(), text)
