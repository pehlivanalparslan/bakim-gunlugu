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

/**
 * @property group listedeki başlığı; kişinin kendi besininde yoktur
 * @property own kişinin etiketten kaydettiği besin; listeden silinebilir
 */
@Serializable
data class Food(
    val id: String, val name: String, val carbsPer100g: Double, val margin: Double, val portions: List<Portion>,
    val measure: FoodUnit = FoodUnit.G, val own: Boolean = false, val group: String? = null, val staple: Boolean = false,
) {
    /** Porsiyonunda sayılacak karbonhidrat yoksa toplamı değiştirmez. */
    internal val hasCarbs get() = (portions.firstOrNull()?.grams ?: 100.0) * carbsPer100g / 100 >= 0.5

    /** Listede adın altında yazar: "1 dilim (25 g): 13 g karbonhidrat"; porsiyonu yoksa 100 gramdaki. */
    val hint get() = portions.firstOrNull()?.let { tr("1 {0}: {1} g karbonhidrat", AmountUnit.Of(it).label(measure), (it.grams * carbsPer100g / 100).roundToInt()) }
        ?: tr("100 {0}: {1} g", measure.wireName, formatNumber(carbsPer100g))
}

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

    fun label(measure: FoodUnit) = when (this) {
        Photo -> tr("gram, tahmin")
        Weighed -> if (measure == FoodUnit.ML) tr("ml, ölçüldü") else tr("gram, tartıldı")
        is Of -> "${portion.label} (${formatNumber(portion.grams)} ${measure.wireName})"
    }
}

/** Karbonhidrat ve olabileceği aralık, gram. */
data class CarbEstimate(val carbs: Double, val low: Double, val high: Double)

/**
 * Tahmine katılan yiyecek.
 * @property seen fotoğraftan geldi
 * @property test uydurma sonuçtan geldi; miktarı düzeltilse de öyle kalır
 * @property recipe tariften geldi; gramı bilinmez, yalnız porsiyonla sayılır
 */
data class FoodPick(
    val name: String, val carbsPer100g: Double, val margin: Double, val portions: List<Portion>,
    val amount: String, val unit: AmountUnit, val seen: Boolean = false, val test: Boolean = false, val measure: FoodUnit = FoodUnit.G,
    val recipe: Boolean = false,
) {
    /** Kullanıcının seçebileceği birimler. */
    val units get() = portions.map(AmountUnit::Of) + listOfNotNull(AmountUnit.Weighed.takeIf { !recipe })

    fun label(unit: AmountUnit) = if (recipe && unit is AmountUnit.Of) unit.portion.label else unit.label(measure)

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

    /** "2 dilim (50 g)" veya "150 g" */
    val summary: String get() {
        val number = parseNumber(amount) ?: return tr("Miktar yazılmadı")
        if (unit !is AmountUnit.Of) return "${formatNumber(number)} ${measure.wireName}"
        if (recipe) return "${formatNumber(number)} ${unit.portion.label}"
        return "${formatNumber(number)} ${unit.portion.label} (${formatNumber(number * unit.portion.grams)} ${measure.wireName})"
    }

    /** Porsiyonu yarım, gramı onar değiştirir; sıfıra inecekse null. */
    fun stepped(up: Boolean): FoodPick? {
        val step = if (unit is AmountUnit.Of) 0.5 else 10.0
        val next = (parseNumber(amount) ?: 0.0) + if (up) step else -step
        return if (next > 0) copy(amount = formatNumber(next)) else null
    }

    companion object {
        /** Porsiyonu bilinmeyen besinin miktarı boş kalır; kişi tartıp yazar. */
        fun of(food: Food): FoodPick {
            val portion = food.portions.firstOrNull()
            return FoodPick(food.name, food.carbsPer100g, food.margin, food.portions, if (portion == null) "" else "1",
                portion?.let(AmountUnit::Of) ?: AmountUnit.Weighed, measure = food.measure)
        }
        /** Pişen yemeğin ağırlığı bilinmez. Porsiyon 100 g sayılır ki 100 gramdaki karbonhidrat porsiyondakine eşit olsun; bu gram ekranda gösterilmez. */
        fun of(recipe: Recipe) = Portion(tr("porsiyon"), 100.0).let {
            FoodPick(recipe.name, recipe.perServing.carbs, recipe.margin, listOf(it), "1", AmountUnit.Of(it), recipe = true)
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
internal fun plain(text: String) =
    marks.replace(Normalizer.normalize(text.lowercase(Locale.forLanguageTag("tr")), Normalizer.Form.NFD), "").replace('ı', 'i')

/**
 * Yazılan sözcüklerin hepsi adda geçmelidir; Türkçe harf yazılmasa da bulur, "ekmek" yazınca "ekmeği" de çıkar.
 * Sıra: adı aranan sözcükle başlayan, adı aramayla başlayan, bir sözcüğü aramayla başlayan, ötekiler.
 */
fun FoodTable.search(text: String): List<Food> {
    val words = plain(text).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    val wanted = words.joinToString(" ")
    fun rank(name: String) = when {
        name.startsWith(wanted) -> if (name.getOrNull(wanted.length)?.isLetter() == true) 1 else 0
        " $wanted" in name -> 2
        else -> 3
    }
    return foods.map { it to plain(it.name) }
        .filter { (_, name) -> words.all { it in name || it.length > 2 && it.endsWith("k") && it.dropLast(1) + "g" in name } }
        .sortedBy { (_, name) -> rank(name) }.map { it.first }
}

/** Besin tablosunun başlıkları, tablodaki sırayla. */
val FoodTable.groups get() = foods.mapNotNull { it.group }.distinct()

/** Öne çıkarılan temel yiyecekler; sık yenenlerde olan yinelenmez. */
fun FoodTable.staples(eaten: List<Food>) = foods.filter { it.staple && it !in eaten }

/** Sık yenen öğünlerin adında geçen, karbonhidratlı yiyecekler; tahmin formu öğün adına yiyecekleri virgülle yazar. */
fun FoodTable.eatenIn(meals: List<FrequentMeal>): List<Food> =
    meals.flatMap { meal -> foods.filter { it.hasCarbs && ", ${plain(it.name)}, " in ", ${plain(meal.name)}, " } }.distinct()

/**
 * Aynı yiyecek aynı porsiyonla yeniden eklenirse satır çoğalmaz, miktar artar. Uydurma sonuç gerçeğe karışmaz.
 */
fun List<FoodPick>.put(added: FoodPick): List<FoodPick> {
    val index = indexOfFirst {
        it.unit is AmountUnit.Of && it.unit == added.unit && it.name == added.name && it.carbsPer100g == added.carbsPer100g && it.test == added.test &&
            parseNumber(it.amount) != null && parseNumber(added.amount) != null
    }
    return if (index < 0) this + added
    else mapIndexed { i, pick -> if (i == index) pick.copy(amount = formatNumber(parseNumber(pick.amount)!! + parseNumber(added.amount)!!)) else pick }
}

/** Tahminin forma yazdığı öğün adı. */
val List<FoodPick>.mealName get() = map { it.name }.distinct().joinToString(", ").take(100).trim()
