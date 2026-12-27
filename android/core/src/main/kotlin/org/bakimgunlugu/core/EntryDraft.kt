package org.bakimgunlugu.core

import java.time.Instant
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

enum class EntryType(val wireName: String, private val labelKey: String) {
    MEAL("meal", trKey("Öğün")), FINGERSTICK("fingerstick", trKey("Şeker")), INSULIN("insulin", trKey("İnsülin"));

    val label get() = trOf(labelKey)
}

/** Uzun etkili doz etkisi süren insüline ve oran tahminine girmez; hızlı etkiliyle karışmamalıdır. */
const val LONG_ACTING = "longActing"

/** Sunucuya gönderilen kayıt. Boş alan gönderilmez; bilinmeyen miktar sıfır olmaz. */
@Serializable
data class Entry(
    val type: String, val effectiveAt: String, val glucoseMgDl: Double? = null,
    val mealName: String? = null, val carbsG: Double? = null, val units: Double? = null,
    /** Boşsa hızlı etkili (bolus). */
    val delivery: String? = null,
)

/** [message] kullanıcıya gösterilir. */
class InvalidEntry(override val message: String) : Exception(message)

/** Formda yazılanlar. [id] form açılınca bir kez üretilir: yanıt kaybolup yeniden kaydedilirse ikinci kayıt oluşmaz. */
data class EntryDraft(
    val id: String, val editing: Boolean, val type: EntryType, val date: String,
    /** SS:DD; geçmiş gün için tahmin edilmez, kullanıcı seçer. */
    val time: String?,
    val mealName: String = "", val carbs: String = "", val glucose: String = "", val units: String = "",
    val longActing: Boolean = false,
    /** Karbonhidrat tahminle doldurulduysa aralığı; [testEstimate] ise yiyecekler uydurmadır. */
    val estimate: CarbEstimate? = null, val testEstimate: Boolean = false,
    /** Tahminde seçilen yiyecekler; tahmin yeniden açılınca düzeltilebilsin. */
    val picks: List<FoodPick> = emptyList(),
) {
    /** Eksik veya hatalıysa [InvalidEntry] fırlatır. Değer sınırlarını sunucu denetler. */
    fun toEntry(now: Instant): Entry {
        val effectiveAt = "${date}T${time ?: throw InvalidEntry(tr("Saati seçin."))}:00+03:00"
        val entry = when (type) {
            EntryType.MEAL -> {
                if (mealName.isBlank()) throw InvalidEntry(tr("Ne yendiğini yazın."))
                Entry(type.wireName, effectiveAt, mealName = mealName.trim(), carbsG = if (carbs.isBlank()) null else
                    number(carbs, tr("Karbonhidratı sayı olarak yazın, örneğin 45 veya 12,5. Bilmiyorsanız boş bırakın.")))
            }
            EntryType.FINGERSTICK -> Entry(type.wireName, effectiveAt, glucoseMgDl = number(glucose, tr("Şekeri sayı olarak yazın, örneğin 112.")))
            EntryType.INSULIN -> Entry(type.wireName, effectiveAt, units = number(units, tr("Dozu sayı olarak yazın, örneğin 2,5.")), delivery = LONG_ACTING.takeIf { longActing })
        }
        if (instantOf(effectiveAt) > now) throw InvalidEntry(tr("Kayıt zamanı {0} saatinden sonra olamaz.", formatTime(now.toString())))
        return entry
    }

    /** Karbonhidratı ve boşsa öğün adını doldurur; kaydetmez. */
    fun with(picks: List<FoodPick>, estimate: CarbEstimate) = copy(
        carbs = estimate.carbs.roundToInt().toString(), estimate = estimate, testEstimate = picks.any { it.test }, picks = picks,
        mealName = if (mealName.isBlank() || mealName.trim() == this.picks.mealName) picks.mealName else mealName,
    )

    /** Sık yenen öğünün adını ve en son yazılan karbonhidratını doldurur; kaydetmez. */
    fun with(meal: FrequentMeal) = copy(mealName = meal.name, carbs = meal.carbsG?.let(::formatNumber).orEmpty(), estimate = null, testEstimate = false, picks = emptyList())

    private fun number(text: String, message: String) = parseNumber(text) ?: throw InvalidEntry(message)

    companion object {
        fun new(day: String, now: Instant) = EntryDraft(UUID.randomUUID().toString(), false, EntryType.MEAL, day,
            formatTime(now.toString()).takeIf { day == turkeyDay(now) })

        fun of(event: CareEvent) = EntryDraft(event.id, true, EntryType.entries.first { it.wireName == event.type },
            turkeyDay(instantOf(event.effectiveAt)), formatTime(event.effectiveAt), event.name.orEmpty(),
            event.consumedCarbsG?.let(::formatNumber).orEmpty(), event.value?.toString().orEmpty(),
            event.deliveredUnits?.let(::formatNumber).orEmpty(), event.delivery == LONG_ACTING)
    }
}
