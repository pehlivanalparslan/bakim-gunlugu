package org.bakimgunlugu.core

import java.time.Instant
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** contract/openapi.yaml, CareView. Süre, stok ve eşik kuralları ile metinler sunucudadır. */
@Serializable
data class CareView(
    val now: String, val todos: List<Todo>, val devices: List<Device>, val sites: List<BodySite>, val nextSite: String? = null,
    val supplies: List<Supply>, val checkups: List<Checkup>, val ketone: Ketone? = null, val lowWatchUntil: String? = null,
    val card: CardView, val records: List<CareRecord>, val reminders: List<Reminder> = emptyList(),
    /** Kişiyle paylaşılmayan bölüm: card veya care. */
    val hidden: List<String> = emptyList(),
)

@Serializable data class Todo(val level: String, val text: String)
@Serializable data class Device(val item: String, val recordId: String? = null, val changedAt: String? = null, val dueAt: String? = null, val site: String? = null, val status: String)
@Serializable data class BodySite(val site: String, val lastUsedAt: String? = null)
@Serializable data class Supply(val recordId: String, val name: String, val item: String? = null, val remaining: Int, val daysLeft: Int? = null, val expires: String? = null, val status: String)
@Serializable data class Checkup(val test: String, val everyMonths: Int, val recordId: String? = null, val last: String? = null, val next: String? = null, val valuePercent: Double? = null, val status: String)
@Serializable data class CareAdvice(val level: String, val title: String, val steps: List<String>)
@Serializable data class Ketone(val recordId: String, val at: String, val ketoneMmolL: Double, val remeasureDue: Boolean, val advice: CareAdvice)
@Serializable data class Contact(val name: String, val phone: String)
@Serializable data class CareCard(val name: String? = null, val weightKg: Double? = null, val devices: String? = null, val glucagon: String? = null, val notes: String? = null, val contacts: List<Contact> = emptyList())
@Serializable data class CardSection(val title: String, val steps: List<String>)
@Serializable data class CardView(val card: CareCard? = null, val sections: List<CardSection>)

/** Saklanan kayıt; gönderilirken [id] ve [editable] boştur ve yazılmaz. */
@Serializable
data class CareRecord(
    val kind: String, val at: String, val id: String? = null, val editable: Boolean? = null,
    val item: String? = null, val lastsDays: Int? = null, val site: String? = null, val ketoneMmolL: Double? = null, val vomiting: Boolean? = null,
    val name: String? = null, val minutes: Int? = null, val test: String? = null, val everyMonths: Int? = null, val valuePercent: Double? = null,
    val count: Int? = null, val expires: String? = null,
)

@Serializable data class ExerciseCheck(val glucoseMgDl: Int, val ketoneMmolL: Double? = null, val falling: Boolean, val severeLow: Boolean, val loop: Boolean)

private val json = Json { ignoreUnknownKeys = true }
fun parseCare(text: String): CareView = json.decodeFromString(CareView.serializer(), text)

val careItems = linkedMapOf("sensor" to "Sensör", "set" to "İnfüzyon seti", "reservoir" to "Rezervuar", "battery" to "Pompa pili")
val careSites = linkedMapOf(
    "abdomenLeft" to "Karın sol", "abdomenRight" to "Karın sağ", "thighLeft" to "Uyluk sol", "thighRight" to "Uyluk sağ",
    "armLeft" to "Kol sol", "armRight" to "Kol sağ", "buttockLeft" to "Kalça sol", "buttockRight" to "Kalça sağ",
)
val careTests = linkedMapOf(
    "hba1c" to "HbA1c", "kidney" to "İdrarda albümin (böbrek)", "nerve" to "Ayak ve sinir muayenesi", "thyroid" to "Tiroit",
    "celiac" to "Çölyak", "eye" to "Göz dibi", "lipid" to "Kan yağları",
)
val deviceStatus = mapOf("ok" to "Süresi var", "soon" to "24 saat içinde değişmeli", "due" to "Zamanı geçti", "unrecorded" to "Kayıt yok")
val supplyStatus = mapOf("low" to "Azaldı", "out" to "Bitti", "expiring" to "Tarihi yaklaşıyor", "expired" to "Tarihi geçti")
val checkupStatus = mapOf("soon" to "30 gün içinde", "due" to "Zamanı geldi", "unrecorded" to "Kayıt yok")
/** İlk kayıtta önerilen süre; sonrakilerde kullanıcının son yazdığı kullanılır. */
private val defaultDays = mapOf("sensor" to 10, "set" to 3, "reservoir" to 3, "battery" to 14)

enum class CareKind(val wireName: String, val title: String) {
    CHANGE("change", "Değişim kaydet"), KETONE("ketone", "Keton ölçümü"), EXERCISE("exercise", "Egzersiz kaydet"),
    CHECKUP("checkup", "Kontrol kaydet"), SUPPLY("supply", "Malzeme"),
}

private fun number(text: String, message: String): Double {
    if (!Regex("[0-9]+([.,][0-9]+)?").matches(text.trim())) throw InvalidEntry(message)
    return text.trim().replace(',', '.').toDouble()
}
private fun whole(text: String, message: String): Int = text.trim().toIntOrNull()?.takeIf { it >= 0 } ?: throw InvalidEntry(message)

/** Bakım formunda yazılanlar. [id] form açılınca bir kez üretilir: yinelenen kaydetme ikinci kayıt oluşturmaz. */
data class CareDraft(
    val id: String, val editing: Boolean, val kind: CareKind, val date: String, val time: String,
    val item: String? = null, val days: String = "", val site: String? = null, val ketone: String = "", val vomiting: Boolean = false,
    val name: String = "", val minutes: String = "", val test: String = "hba1c", val months: String = "", val value: String = "",
    val count: String = "", val expires: String? = null,
) {
    val onBody get() = item == "sensor" || item == "set"

    fun withItem(next: String?, view: CareView) = copy(item = next, days = if (kind == CareKind.CHANGE && next != null) lastDays(view, next) else days)
    fun withTest(next: String, view: CareView) = copy(test = next, months = months(view, next))

    fun toRecord(now: Instant): CareRecord {
        // Stok sayımı kaydetme anına aittir; sonraki değişimler bundan düşer.
        val at = if (kind == CareKind.SUPPLY) formatIso(now) else "${date}T$time:00+03:00"
        val record = when (kind) {
            CareKind.CHANGE -> CareRecord(kind.wireName, at, item = item ?: throw InvalidEntry("Değişen parçayı seçin."),
                lastsDays = whole(days, "Kaç gün kullanılacağını sayı olarak yazın, örneğin 3."), site = site.takeIf { onBody })
            CareKind.KETONE -> CareRecord(kind.wireName, at, ketoneMmolL = number(ketone, "Ketonu sayı olarak yazın, örneğin 0,8."), vomiting = true.takeIf { vomiting })
            CareKind.EXERCISE -> CareRecord(kind.wireName, at, name = named("Ne yapıldığını yazın."), minutes = whole(minutes, "Süreyi dakika olarak yazın, örneğin 45."))
            CareKind.CHECKUP -> CareRecord(kind.wireName, at, test = test, everyMonths = whole(months, "Kaç ayda bir olduğunu sayı olarak yazın."),
                valuePercent = if (test == "hba1c" && value.isNotBlank()) number(value, "Sonucu sayı olarak yazın, örneğin 7,2.") else null)
            CareKind.SUPPLY -> CareRecord(kind.wireName, at, name = named("Malzemenin adını yazın."), item = item, count = whole(count, "Kaç adet olduğunu sayı olarak yazın."), expires = expires)
        }
        if (instantOf(at) > now) throw InvalidEntry("Kayıt zamanı ${formatTime(now.toString())} saatinden sonra olamaz.")
        return record
    }

    private fun named(message: String) = name.trim().ifEmpty { throw InvalidEntry(message) }

    companion object {
        private fun lastDays(view: CareView, item: String) =
            (view.records.firstOrNull { it.kind == "change" && it.item == item }?.lastsDays ?: defaultDays.getValue(item)).toString()
        private fun months(view: CareView, test: String) = view.checkups.first { it.test == test }.everyMonths.toString()

        fun new(kind: CareKind, view: CareView, now: Instant, item: String? = null, test: String = "hba1c") =
            CareDraft(UUID.randomUUID().toString(), false, kind, turkeyDay(now), formatTime(now.toString()), test = test, months = months(view, test))
                .withItem(item ?: "set".takeIf { kind == CareKind.CHANGE }, view)

        fun of(record: CareRecord, view: CareView) = CareDraft(
            checkNotNull(record.id), true, CareKind.entries.first { it.wireName == record.kind }, turkeyDay(instantOf(record.at)), formatTime(record.at),
            record.item, record.lastsDays?.toString().orEmpty(), record.site, record.ketoneMmolL?.let(::formatNumber).orEmpty(), record.vomiting == true,
            record.name.orEmpty(), record.minutes?.toString().orEmpty(), record.test ?: "hba1c", record.everyMonths?.toString().orEmpty(),
            record.valuePercent?.let(::formatNumber).orEmpty(),
            // Sayım bugünden yeniden başlar; bu yüzden eski sayı değil kalan adet gösterilir.
            view.supplies.firstOrNull { it.recordId == record.id }?.remaining?.toString().orEmpty(), record.expires,
        )
    }
}

/** Acil durum kartı formu. Üç kişi gösterilir; web'den eklenen fazlası korunur. */
data class CardDraft(val name: String, val weight: String, val devices: String, val glucagon: String, val notes: String, val contacts: List<Contact>, private val others: List<Contact>) {
    fun toCard(): CareCard {
        val filled = contacts.map { Contact(it.name.trim(), it.phone.trim()) }.filter { it.name.isNotEmpty() || it.phone.isNotEmpty() }
        if (filled.any { it.name.isEmpty() || it.phone.isEmpty() }) throw InvalidEntry("Aranacak her kişi için hem ad hem telefon yazın.")
        fun text(value: String) = value.trim().ifEmpty { null }
        return CareCard(text(name), if (weight.isBlank()) null else number(weight, "Kiloyu sayı olarak yazın, örneğin 27,5."),
            text(devices), text(glucagon), text(notes), filled + others)
    }

    companion object {
        private const val SHOWN = 3
        fun of(card: CareCard?) = CardDraft(card?.name.orEmpty(), card?.weightKg?.let(::formatNumber).orEmpty(), card?.devices.orEmpty(), card?.glucagon.orEmpty(),
            card?.notes.orEmpty(), List(SHOWN) { card?.contacts?.getOrNull(it) ?: Contact("", "") }, card?.contacts?.drop(SHOWN).orEmpty())
    }
}

/** Egzersiz öncesi kontrol formu; saklanmaz. */
data class CheckDraft(val glucose: String = "", val ketone: String = "", val falling: Boolean = false, val loop: Boolean = false, val severeLow: Boolean = false) {
    fun toCheck() = ExerciseCheck(whole(glucose, "Şekeri sayı olarak yazın, örneğin 120."),
        if (ketone.isBlank()) null else number(ketone, "Ketonu sayı olarak yazın, örneğin 0,2."), falling, severeLow, loop)
}
