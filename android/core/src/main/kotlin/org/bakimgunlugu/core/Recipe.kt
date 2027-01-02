package org.bakimgunlugu.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class RecipeMeal {
    @SerialName("breakfast") BREAKFAST, @SerialName("lunch") LUNCH, @SerialName("dinner") DINNER, @SerialName("snack") SNACK;

    val title get() = when (this) {
        BREAKFAST -> tr("Kahvaltı")
        LUNCH -> tr("Öğle yemeği")
        DINNER -> tr("Akşam yemeği")
        SNACK -> tr("Ara öğün")
    }
}

/** Bir porsiyondaki değerler; karbonhidrat lif hariçtir. */
@Serializable
data class Nutrition(val carbs: Double, val kcal: Double, val protein: Double, val fat: Double, val fiber: Double)

/**
 * @property amount ev ölçüsüyle yaklaşık miktar
 * @property carbs tarifin tamamındaki bu malzemenin karbonhidratı
 */
@Serializable
data class Ingredient(val name: String, val grams: Double, val amount: Double? = null, val unit: String? = null, val carbs: Double)

/**
 * contract/openapi.yaml, Recipe. Karbonhidratı sunucu malzemelerin gramından hesaplar.
 * @property servings [ingredients] içindeki miktarların porsiyon sayısı
 * @property serving porsiyonun ne olduğu, örneğin "2 kurabiye"; null ise eşit pay
 */
@Serializable
data class Recipe(
    val id: String, val meal: RecipeMeal, val name: String, val about: String, val servings: Int, val serving: String? = null,
    val prepMinutes: Int, val cookMinutes: Int, val level: Int, val margin: Double, val perServing: Nutrition,
    val contains: List<String>, val ingredients: List<Ingredient>, val steps: List<String>,
) {
    /** Bir porsiyonun karbonhidratı ve olabileceği aralık. */
    val carbs get() = perServing.carbs.let { CarbEstimate(it, it * (1 - margin), it * (1 + margin)) }
    val minutes get() = prepMinutes + cookMinutes
    val picture get() = "tarif-$id.webp"
    val difficulty get() = when (level) { 1 -> tr("Kolay"); 2 -> tr("Orta"); else -> tr("Zor") }

    /** "Gluten, Süt"; yoksa null. */
    val allergens get() = contains.takeIf { it.isNotEmpty() }?.joinToString(", ", transform = ::allergen)

    /** "1½ su bardağı · 300 g" */
    fun amount(ingredient: Ingredient, servings: Int): String {
        val scale = servings.toDouble() / this.servings
        val grams = "${max(1, (ingredient.grams * scale).roundToInt())} g"
        return if (ingredient.amount == null || ingredient.unit == null) grams else "${quarters(ingredient.amount * scale)} ${ingredient.unit} · $grams"
    }

    /** Malzemenin istenen porsiyon sayısındaki karbonhidratı. */
    fun carbs(ingredient: Ingredient, servings: Int) = tr("{0} g karbonhidrat", (ingredient.carbs * servings / this.servings).roundToInt())
}

/** Ev ölçüsü mutfakta ölçülebilecek en yakın çeyreğe yuvarlanır; gram her zaman yanında yazar. */
internal fun quarters(value: Double): String {
    val parts = if (value >= 10) value.roundToInt() * 4 else max(1, (value * 4).roundToInt())
    return "${(parts / 4).takeIf { it > 0 } ?: ""}${listOf("", "¼", "½", "¾")[parts % 4]}"
}

private fun allergen(code: String) = when (code) {
    "egg" -> tr("Yumurta")
    "fish" -> tr("Balık")
    "gluten" -> tr("Gluten")
    "milk" -> tr("Süt")
    "nuts" -> tr("Kuruyemiş")
    "peanut" -> tr("Yer fıstığı")
    "sesame" -> tr("Susam")
    else -> code
}

enum class RecipeFilter {
    LOW_CARB, QUICK, NO_GLUTEN;

    val title get() = when (this) {
        LOW_CARB -> tr("20 g karbonhidrata kadar")
        QUICK -> tr("30 dakikaya kadar")
        NO_GLUTEN -> tr("Gluten içeren malzemesi yok")
    }

    internal fun keeps(recipe: Recipe) = when (this) {
        // Ekranda yazan, yuvarlanmış sayıya bakılır.
        LOW_CARB -> recipe.perServing.carbs.roundToInt() <= 20
        QUICK -> recipe.minutes <= 30
        NO_GLUTEN -> "gluten" !in recipe.contains
    }
}

fun List<Recipe>.of(meal: RecipeMeal, filter: RecipeFilter?) = filter { it.meal == meal && filter?.keeps(it) != false }

/** Türkiye saatine göre sıradaki öğün için her gün değişen bir tarif. */
fun List<Recipe>.suggestion(now: Instant): Recipe? {
    val local = now.atZone(ZoneId.of("Europe/Istanbul"))
    val list = of(when (local.hour) { in 4..10 -> RecipeMeal.BREAKFAST; in 11..14 -> RecipeMeal.LUNCH; in 17..21 -> RecipeMeal.DINNER; else -> RecipeMeal.SNACK }, null)
    return if (list.isEmpty()) null else list[(local.toLocalDate().toEpochDay() % list.size).toInt()]
}
