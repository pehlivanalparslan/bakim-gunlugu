package org.bakimgunlugu.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Portion(val label: String, val grams: Double)

/** İçecek etiketleri mililitreye göre yazılır; değerler o zaman 100 ml içindir. */
@Serializable
enum class FoodUnit(val wireName: String) {
    @SerialName("g") G("g"), @SerialName("ml") ML("ml")
}

/** @property own kişinin etiketten kaydettiği besin; listeden silinebilir */
@Serializable
data class Food(
    val id: String, val name: String, val carbsPer100g: Double, val margin: Double, val portions: List<Portion>,
    val measure: FoodUnit = FoodUnit.G, val own: Boolean = false,
)

/** Etiketten kaydedilen besin. [carbsPer100g], ölçü mililitreyse 100 ml içindir. */
@Serializable
data class OwnFood(val name: String, val carbsPer100g: Double, val portion: Double?, val measure: FoodUnit)

/** Fotoğrafı inceleyen servis; [TEST] fotoğrafa bakmaz, uydurma sonuç verir. */
@Serializable
enum class PhotoService {
    @SerialName("none") NONE, @SerialName("test") TEST, @SerialName("claude") CLAUDE
}

/** Karbonhidrat tahmininin yiyecek tablosu ve belirsizlik payları; sunucudan gelir. */
@Serializable
data class FoodTable(
    val photo: PhotoService, val weighedMargin: Double, val photoMargin: Double, val foods: List<Food>, val labelMargin: Double = 0.2,
) {
    val own get() = foods.filter { it.own }
    fun without(id: String) = copy(foods = foods.filter { it.id != id })

    /** Aynı adla kaydedilmiş eski besinin yerine geçer; sunucu da öyle yapar. */
    fun with(food: Food): FoodTable {
        fun key(f: Food) = f.name.lowercase(Locale.forLanguageTag("tr"))
        return copy(foods = listOf(food) + foods.filter { !it.own || key(it) != key(food) })
    }
}

@Serializable
data class PhotoItem(val food: String? = null, val name: String, val grams: Double, val carbsPer100g: Double, val margin: Double)

@Serializable
data class PhotoResult(val test: Boolean, val items: List<PhotoItem>)

/** Miktarın nasıl belirlendiği; belirsizlik payı buna bağlıdır. */
sealed interface AmountUnit {
    data object Photo : AmountUnit
    data object Weighed : AmountUnit
    data class Of(val portion: Portion) : AmountUnit
}

/** Karbonhidrat ve olabileceği aralık, gram. */
data class CarbEstimate(val carbs: Double, val low: Double, val high: Double)

/**
 * Tahmine katılan yiyecek.
 * @property seen fotoğraftan geldi
 * @property test uydurma sonuçtan geldi; miktarı düzeltilse de öyle kalır
 */
data class FoodPick(
    val name: String, val carbsPer100g: Double, val margin: Double, val portions: List<Portion>,
    val amount: String, val unit: AmountUnit, val seen: Boolean = false, val test: Boolean = false, val measure: FoodUnit = FoodUnit.G,
) {
    /** Miktar okunamazsa null. */
    fun estimate(table: FoodTable): CarbEstimate? {
        val number = parseNumber(amount) ?: return null
        val (grams, spread) = when (unit) {
            is AmountUnit.Of -> number * unit.portion.grams to margin
            AmountUnit.Weighed -> number to table.weighedMargin
            AmountUnit.Photo -> number to max(margin, table.photoMargin)
        }
        val carbs = grams * carbsPer100g / 100
        return CarbEstimate(carbs, carbs * (1 - spread), carbs * (1 + spread))
    }

    /** Gramdan grama geçince yazılan sayı kalır, porsiyona geçince 1 olur. */
    fun with(next: AmountUnit) = copy(unit = next, amount = if (next is AmountUnit.Of) "1" else if (unit is AmountUnit.Of) "" else amount)

    companion object {
        /** Porsiyonu bilinmeyen besinin miktarı boş kalır; kişi tartıp yazar. */
        fun of(food: Food): FoodPick {
            val portion = food.portions.firstOrNull()
            return FoodPick(food.name, food.carbsPer100g, food.margin, food.portions, if (portion == null) "" else "1",
                portion?.let(AmountUnit::Of) ?: AmountUnit.Weighed, measure = food.measure)
        }
        fun of(item: PhotoItem, table: FoodTable, test: Boolean) = FoodPick(item.name, item.carbsPer100g, item.margin,
            table.foods.firstOrNull { it.id == item.food }?.portions.orEmpty(), formatNumber(item.grams), AmountUnit.Photo, seen = true, test = test)
    }
}

/** Payların hepsi aynı yöne sapabilir; bu yüzden aralıklar toplanır. Bir miktar bile okunamazsa toplam yoktur. */
fun List<FoodPick>.total(table: FoodTable): CarbEstimate? {
    val parts = map { it.estimate(table) ?: return null }
    if (parts.isEmpty()) return null
    return CarbEstimate(parts.sumOf { it.carbs }, parts.sumOf { it.low }, parts.sumOf { it.high })
}

/** "36–76" */
val CarbEstimate.range get() = "${low.roundToInt()}–${high.roundToInt()}"

private val marks = Regex("\\p{M}")
private fun plain(text: String) =
    marks.replace(Normalizer.normalize(text.lowercase(Locale.forLanguageTag("tr")), Normalizer.Form.NFD), "").replace('ı', 'i')

/** Türkçe harf yazılmasa da bulur; adı aramayla başlayan önce gelir. */
fun FoodTable.search(text: String): List<Food> {
    val wanted = plain(text.trim())
    if (wanted.isEmpty()) return emptyList()
    return foods.filter { wanted in plain(it.name) }.sortedByDescending { plain(it.name).startsWith(wanted) }.take(8)
}
