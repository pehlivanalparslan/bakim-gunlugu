package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** contract/openapi.yaml, CareView. Süre, stok ve eşik kuralları ile metinler sunucudadır. */
@Serializable
data class CareView(
    val now: String, val todos: List<Todo>, val devices: List<Device>, val sites: List<BodySite>, val nextSite: String? = null,
    val supplies: List<Supply>, val checkups: List<Checkup>, val ketone: Ketone? = null, val lowWatchUntil: String? = null,
    val card: CardView, val records: List<CareRecord>, val reminders: List<Reminder> = emptyList(),
    val stocks: List<Stock> = emptyList(), val trips: List<Trip> = emptyList(),
    /** Kişiyle paylaşılmayan bölüm: card veya care. */
    val hidden: List<String> = emptyList(),
)

@Serializable data class Todo(val level: String, val text: String)
@Serializable data class Device(val item: String, val recordId: String? = null, val changedAt: String? = null, val dueAt: String? = null, val site: String? = null, val status: String)
@Serializable data class BodySite(val site: String, val lastUsedAt: String? = null)
@Serializable data class Supply(val recordId: String, val name: String, val item: String? = null, val remaining: Int, val daysLeft: Int? = null, val expires: String? = null, val status: String, val place: String? = null)
/** Parçanın bütün yerlerdeki toplamı. Bitiş tahmini yoksa nedeni [note] içindedir. */
@Serializable data class Stock(val item: String, val name: String, val remaining: Int, val finishFrom: String? = null, val finishTo: String? = null, val note: String? = null)
@Serializable data class TripItem(val code: String, val text: String, val need: Int? = null, val inBag: Int? = null, val done: Boolean)
@Serializable data class Trip(val recordId: String, val name: String, val startsOn: String, val endsOn: String, val days: Int, val items: List<TripItem>,
    /** Eski sunucu göndermez. */
    val steps: List<TripStep> = emptyList(), val guides: List<TripGuide> = emptyList(), val country: String? = null, val countryName: String? = null, val note: String? = null) {
    val doneCount get() = items.count { it.done } + steps.count { it.done }
    val size get() = items.size + steps.size
}
/** [on]: yapılacağı gün. [due]: günü geldi ve yapılmadı. */
@Serializable data class TripStep(val code: String, val on: String, val text: String, val done: Boolean, val due: Boolean)
@Serializable data class TripSource(val name: String, val url: String)
@Serializable data class TripGuide(val title: String, val lines: List<String>, val sources: List<TripSource>)
/** [country] yoksa seyahat Türkiye içindedir. */
@Serializable data class TripPlan(val country: String? = null, val zone: String? = null, val flight: Boolean? = null, val insulinPerDay: Int? = null)
@Serializable data class CountryZone(val id: String, val name: String)
@Serializable data class Country(val code: String, val name: String, val zones: List<CountryZone>)

/** Yazılanla başlayan ülkeler önce gelir. */
fun List<Country>.search(text: String): List<Country> {
    val wanted = plain(text)
    if (wanted.isEmpty()) return emptyList()
    return filter { wanted in plain(it.name) }.sortedBy { !plain(it.name).startsWith(wanted) }.take(6)
}
@Serializable data class SupplyMove(val newId: String, val to: String, val count: Int)
@Serializable data class Checkup(val test: String, val everyMonths: Int, val recordId: String? = null, val last: String? = null, val next: String? = null, val valuePercent: Double? = null, val status: String)
@Serializable data class CareAdvice(val level: String, val title: String, val steps: List<String>)
@Serializable data class Ketone(val recordId: String, val at: String, val ketoneMmolL: Double, val remeasureDue: Boolean, val advice: CareAdvice)
@Serializable data class Contact(val name: String, val phone: String, val role: String? = null)
@Serializable data class CareCard(val name: String? = null, val weightKg: Double? = null, val devices: String? = null, val glucagon: String? = null, val notes: String? = null, val contacts: List<Contact> = emptyList(),
    val supplies: String? = null, val approvedOn: String? = null, val approvedBy: String? = null, val validUntil: String? = null, val updatedAt: String? = null)
@Serializable data class CardSection(val title: String, val steps: List<String>)
@Serializable data class CardView(val card: CareCard? = null, val sections: List<CardSection>, val status: String = "undated", val offlineUntil: String? = null)

/** Saklanan kayıt; gönderilirken [id] ve [editable] boştur ve yazılmaz. */
@Serializable
data class CareRecord(
    val kind: String, val at: String, val id: String? = null, val editable: Boolean? = null,
    val item: String? = null, val lastsDays: Int? = null, val site: String? = null, val ketoneMmolL: Double? = null, val vomiting: Boolean? = null,
    val name: String? = null, val minutes: Int? = null, val test: String? = null, val everyMonths: Int? = null, val valuePercent: Double? = null,
    val count: Int? = null, val expires: String? = null, val place: String? = null, val text: String? = null, val share: Boolean? = null,
    val startsOn: String? = null, val endsOn: String? = null, val done: List<String>? = null,
    val severe: Boolean? = null, val plan: TripPlan? = null,
)

@Serializable data class ExerciseCheck(val glucoseMgDl: Int, val ketoneMmolL: Double? = null, val falling: Boolean, val severeLow: Boolean, val loop: Boolean)

private val json = Json { ignoreUnknownKeys = true }
fun parseCare(text: String): CareView = json.decodeFromString(CareView.serializer(), text)

val careItems get() = linkedMapOf("sensor" to tr("Sensör"), "set" to tr("İnfüzyon seti"), "reservoir" to tr("Rezervuar"), "battery" to tr("Pompa pili"))
val careSites get() = linkedMapOf(
    "abdomenLeft" to tr("Karın sol"), "abdomenRight" to tr("Karın sağ"), "thighLeft" to tr("Uyluk sol"), "thighRight" to tr("Uyluk sağ"),
    "armLeft" to tr("Kol sol"), "armRight" to tr("Kol sağ"), "buttockLeft" to tr("Kalça sol"), "buttockRight" to tr("Kalça sağ"),
)
val careTests get() = linkedMapOf(
    "hba1c" to "HbA1c", "kidney" to tr("İdrarda albümin (böbrek)"), "nerve" to tr("Ayak ve sinir muayenesi"), "thyroid" to tr("Tiroit"),
    "celiac" to tr("Çölyak"), "eye" to tr("Göz dibi"), "lipid" to tr("Kan yağları"),
)
val carePlaces get() = linkedMapOf("home" to tr("Ev"), "school" to tr("Okul"), "bag" to tr("Çanta"), "other" to tr("Başka yer"))
val contactRoles get() = linkedMapOf("responsible" to tr("Sorumlu"), "backup" to tr("Yedek"), "trained" to tr("Eğitimli destek kişisi"))
val planStatus get() = mapOf("ok" to tr("Geçerli"), "soon" to tr("Süresi yaklaşıyor"), "expired" to tr("Süresi geçti; yeni planı isteyin"), "undated" to tr("Geçerlilik tarihi yazılmadı"))
val deviceStatus get() = mapOf("ok" to tr("Süresi var"), "soon" to tr("24 saat içinde değişmeli"), "due" to tr("Zamanı geçti"), "unrecorded" to tr("Kayıt yok"))
val supplyStatus get() = mapOf("low" to tr("Azaldı"), "out" to tr("Bitti"), "expiring" to tr("Tarihi yaklaşıyor"), "expired" to tr("Tarihi geçti"))
val checkupStatus get() = mapOf("soon" to tr("30 gün içinde"), "due" to tr("Zamanı geldi"), "unrecorded" to tr("Kayıt yok"))
/** Daha önce yazılan ilaç adları, en yenisi önce. */
val CareView.medicineNames get() = records.filter { it.kind == "medicine" }.mapNotNull { it.name }.distinct().take(4)
/** İlk kayıtta önerilen süre; sonrakilerde kullanıcının son yazdığı kullanılır. */
private val defaultDays = mapOf("sensor" to 10, "set" to 3, "reservoir" to 3, "battery" to 14)

enum class CareKind(val wireName: String, private val titleKey: String) {
    CHANGE("change", trKey("Değişim kaydet")), KETONE("ketone", trKey("Keton ölçümü")), EXERCISE("exercise", trKey("Egzersiz kaydet")),
    CHECKUP("checkup", trKey("Kontrol kaydet")), SUPPLY("supply", trKey("Malzeme")),
    SLEEP("sleep", trKey("Uyku kaydet")), NOTE("note", trKey("Beni zorlayan")), QUESTION("question", trKey("Doktora sorum")), TRIP("trip", trKey("Seyahat")),
    MEDICINE("medicine", trKey("İlaç kaydet")), HYPO("hypo", trKey("Düşük şeker belirtisi"));

    val title get() = trOf(titleKey)
}

internal fun number(text: String, message: String, decimals: Int = 2): Double = parseNumber(text, decimals) ?: throw InvalidEntry(message)
private fun whole(text: String, message: String): Int = text.trim().toIntOrNull()?.takeIf { it >= 0 } ?: throw InvalidEntry(message)

/** Bakım formunda yazılanlar. [id] form açılınca bir kez üretilir: yinelenen kaydetme ikinci kayıt oluşturmaz. */
data class CareDraft(
    val id: String, val editing: Boolean, val kind: CareKind, val date: String, val time: String,
    val item: String? = null, val days: String = "", val site: String? = null, val ketone: String = "", val vomiting: Boolean = false,
    val name: String = "", val minutes: String = "", val test: String = "hba1c", val months: String = "", val value: String = "",
    val count: String = "", val expires: String? = null, val place: String? = null, val text: String = "", val share: Boolean = false,
    val startsOn: String? = null, val endsOn: String? = null, val done: List<String>? = null,
    /** Uykuda uyanma saati; uyku saatinden önceyse ertesi gündür. */
    val until: String? = null,
    /** Bilinç kaybı, nöbet veya başkasının yardımı. */
    val severe: Boolean = false,
    /** Yalnız seyahat: seçilen ülke ve arama alanında yazan. */
    val country: String? = null, val countryText: String = "", val zone: String? = null, val flight: Boolean = false, val insulin: String = "",
) {
    val onBody get() = item == "sensor" || item == "set"

    fun withItem(next: String?, view: CareView) = copy(item = next, days = if (kind == CareKind.CHANGE && next != null) lastDays(view, next) else days)
    fun withTest(next: String, view: CareView) = copy(test = next, months = months(view, next))

    /** Yazı değişince seçim düşer; yanlış ülke kaydedilmesin. */
    fun withCountryText(text: String) = copy(countryText = text, country = null, zone = null)
    fun withCountry(next: Country) = copy(countryText = next.name, country = next.code, zone = null)

    private fun plan(): TripPlan {
        if (country == null && countryText.isNotBlank()) throw InvalidEntry(tr("Ülkeyi çıkan listeden seçin. Türkiye içindeyse alanı boş bırakın."))
        return TripPlan(country, zone, flight, insulin.takeIf { it.isNotBlank() }?.let { whole(it, tr("Günlük insülini ünite olarak, tam sayı yazın.")) })
    }

    fun toRecord(now: Instant): CareRecord {
        // Stok sayımı kaydetme anına aittir; sonraki değişimler bundan düşer.
        val at = if (kind == CareKind.SUPPLY) formatIso(now) else "${date}T$time:00+03:00"
        val record = when (kind) {
            CareKind.CHANGE -> CareRecord(kind.wireName, at, item = item ?: throw InvalidEntry(tr("Değişen parçayı seçin.")),
                lastsDays = whole(days, tr("Kaç gün kullanılacağını sayı olarak yazın, örneğin 3.")), site = site.takeIf { onBody }, place = place)
            CareKind.KETONE -> CareRecord(kind.wireName, at, ketoneMmolL = number(ketone, tr("Ketonu sayı olarak yazın, örneğin 0,8.")), vomiting = true.takeIf { vomiting })
            CareKind.EXERCISE -> CareRecord(kind.wireName, at, name = named(tr("Ne yapıldığını yazın.")), minutes = whole(minutes, tr("Süreyi dakika olarak yazın, örneğin 45.")))
            CareKind.CHECKUP -> CareRecord(kind.wireName, at, test = test, everyMonths = whole(months, tr("Kaç ayda bir olduğunu sayı olarak yazın.")),
                valuePercent = if (test == "hba1c" && value.isNotBlank()) number(value, tr("Sonucu sayı olarak yazın, örneğin 7,2.")) else null)
            CareKind.SUPPLY -> CareRecord(kind.wireName, at, name = named(tr("Malzemenin adını yazın.")), item = item, count = whole(count, tr("Kaç adet olduğunu sayı olarak yazın.")), expires = expires, place = place)
            CareKind.SLEEP -> CareRecord(kind.wireName, at, minutes = sleepMinutes().also {
                if (instantOf(at).plusSeconds(it * 60L) > now) throw InvalidEntry(tr("Uyku uyanınca kaydedilir; uyanma saati gelecekte olamaz."))
            })
            CareKind.NOTE, CareKind.QUESTION -> CareRecord(kind.wireName, at, text = text.trim().ifEmpty { throw InvalidEntry(tr("Bir şey yazın.")) }, share = true.takeIf { share })
            CareKind.MEDICINE -> CareRecord(kind.wireName, at, name = named(tr("İlacın adını yazın.")), text = text.trim().ifEmpty { null })
            CareKind.HYPO -> CareRecord(kind.wireName, at, text = text.trim().ifEmpty { null }, severe = true.takeIf { severe })
            CareKind.TRIP -> {
                if (startsOn == null || endsOn == null) throw InvalidEntry(tr("Gidiş ve dönüş gününü seçin."))
                if (endsOn < startsOn) throw InvalidEntry(tr("Dönüş günü gidiş gününden önce olamaz."))
                CareRecord(kind.wireName, at, name = named(tr("Seyahatin adını yazın.")), startsOn = startsOn, endsOn = endsOn, done = done, plan = plan())
            }
        }
        if (instantOf(at) > now) throw InvalidEntry(tr("Kayıt zamanı {0} saatinden sonra olamaz.", formatTime(now.toString())))
        return record
    }

    private fun sleepMinutes(): Int {
        val end = LocalTime.parse(until ?: throw InvalidEntry(tr("Uyanma saatini seçin.")))
        val minutes = Duration.between(LocalTime.parse(time), end).toMinutes().toInt()
        if (minutes == 0) throw InvalidEntry(tr("Uyku ve uyanma saati aynı olamaz."))
        return if (minutes < 0) minutes + 1440 else minutes
    }

    private fun named(message: String) = name.trim().ifEmpty { throw InvalidEntry(message) }

    companion object {
        private fun lastDays(view: CareView, item: String) =
            (view.records.firstOrNull { it.kind == "change" && it.item == item }?.lastsDays ?: defaultDays.getValue(item)).toString()
        private fun months(view: CareView, test: String) = view.checkups.first { it.test == test }.everyMonths.toString()

        fun new(kind: CareKind, view: CareView, now: Instant, item: String? = null, test: String = "hba1c") =
            CareDraft(UUID.randomUUID().toString(), false, kind, turkeyDay(now), formatTime(now.toString()), test = test, months = months(view, test),
                place = "home".takeIf { kind == CareKind.SUPPLY })
                .withItem(item ?: "set".takeIf { kind == CareKind.CHANGE }, view)

        fun of(record: CareRecord, view: CareView) = CareDraft(
            checkNotNull(record.id), true, CareKind.entries.first { it.wireName == record.kind }, turkeyDay(instantOf(record.at)), formatTime(record.at),
            record.item, record.lastsDays?.toString().orEmpty(), record.site, record.ketoneMmolL?.let(::formatNumber).orEmpty(), record.vomiting == true,
            record.name.orEmpty(), record.minutes?.toString().orEmpty(), record.test ?: "hba1c", record.everyMonths?.toString().orEmpty(),
            record.valuePercent?.let(::formatNumber).orEmpty(),
            // Sayım bugünden yeniden başlar; bu yüzden eski sayı değil kalan adet gösterilir.
            view.supplies.firstOrNull { it.recordId == record.id }?.remaining?.toString().orEmpty(), record.expires,
            record.place ?: "home".takeIf { record.kind == "supply" }, record.text.orEmpty(), record.share == true, record.startsOn, record.endsOn, record.done,
            record.minutes?.takeIf { record.kind == "sleep" }?.let { formatTime(formatIso(instantOf(record.at).plusSeconds(it * 60L))) },
            record.severe == true,
            record.plan?.country, record.plan?.country?.let { code -> view.trips.firstOrNull { it.recordId == record.id }?.countryName ?: code }.orEmpty(),
            record.plan?.zone, record.plan?.flight == true, record.plan?.insulinPerDay?.toString().orEmpty(),
        )
    }
}

/** Kutunun bir bölümünü [place] konumundan taşır. [newId] form açılınca bir kez üretilir: yinelenen istek ikinci kez taşımaz. */
data class MoveDraft(val from: String, val newId: String, val place: String, val left: Int, val to: String, val count: String = "1") {
    fun toMove(): SupplyMove {
        val amount = whole(count, tr("Kaç adet olduğunu sayı olarak yazın."))
        if (amount !in 1..left) throw InvalidEntry(tr("1 ile {0} arasında bir adet yazın.", left))
        return SupplyMove(newId, to, amount)
    }
}

/** Acil durum kartı formu. */
data class CardDraft(
    val name: String, val weight: String, val devices: String, val glucagon: String, val notes: String, val contacts: List<Contact>,
    val supplies: String, val approvedBy: String, val approvedOn: String?, val validUntil: String?,
) {
    fun toCard(): CareCard {
        val filled = contacts.map { it.copy(name = it.name.trim(), phone = it.phone.trim()) }.filter { it.name.isNotEmpty() || it.phone.isNotEmpty() }
        if (filled.any { it.name.isEmpty() || it.phone.isEmpty() }) throw InvalidEntry(tr("Aranacak her kişi için hem ad hem telefon yazın."))
        fun text(value: String) = value.trim().ifEmpty { null }
        return CareCard(text(name), if (weight.isBlank()) null else number(weight, tr("Kiloyu sayı olarak yazın, örneğin 27,5.")),
            text(devices), text(glucagon), text(notes), filled, text(supplies), approvedOn, text(approvedBy), validUntil)
    }

    companion object {
        private const val SHOWN = 5
        fun of(card: CareCard?) = CardDraft(card?.name.orEmpty(), card?.weightKg?.let(::formatNumber).orEmpty(), card?.devices.orEmpty(), card?.glucagon.orEmpty(),
            card?.notes.orEmpty(), List(SHOWN) { card?.contacts?.getOrNull(it) ?: Contact("", "") }, card?.supplies.orEmpty(), card?.approvedBy.orEmpty(), card?.approvedOn, card?.validUntil)
    }
}

/** Egzersiz öncesi kontrol formu; saklanmaz. */
data class CheckDraft(val glucose: String = "", val ketone: String = "", val falling: Boolean = false, val loop: Boolean = false, val severeLow: Boolean = false) {
    fun toCheck() = ExerciseCheck(whole(glucose, tr("Şekeri sayı olarak yazın, örneğin 120.")),
        if (ketone.isBlank()) null else number(ketone, tr("Ketonu sayı olarak yazın, örneğin 0,2.")), falling, severeLow, loop)
}
