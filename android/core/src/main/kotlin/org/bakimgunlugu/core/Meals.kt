package org.bakimgunlugu.core

import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable data class MealGroup(val meals: Int, val medianRiseMgDl: Int, val lows: Int)
@Serializable data class BolusTiming(val text: String, val note: String, val early: MealGroup? = null, val late: MealGroup? = null)
/** [minutesBefore] eksiyse bolus öğünden sonradır. */
@Serializable data class MealBolus(val units: Double, val minutesBefore: Int)
@Serializable data class MealPoint(val minute: Int, val mgDl: Int)
@Serializable data class SameMeals(val meals: Int, val medianRiseMgDl: Int)

/** Hesaplanamayan alan null kalır; nedeni [notes] içindedir. */
@Serializable
data class MealOutcome(
    val id: String, val at: String, val name: String? = null, val carbsG: Double? = null, val state: String, val startMgDl: Int? = null,
    val bolus: MealBolus? = null, val peakMgDl: Int? = null, val peakMinute: Int? = null, val riseMgDl: Int? = null,
    val lowestMgDl: Int? = null, val lowestMinute: Int? = null, val notes: List<String>, val points: List<MealPoint>, val same: SameMeals? = null,
)

/** Aynı adı taşıyan öğünler. Yükselişler, en az iki öğün ölçüldüyse vardır. [withEvents]: egzersiz veya hastalıkla çakışan. */
@Serializable
data class SimilarMeals(
    val name: String, val meals: Int, val measured: Int, val lowestRiseMgDl: Int? = null, val medianRiseMgDl: Int? = null, val highestRiseMgDl: Int? = null,
    val lows: Int, val withEvents: Int, val mealIds: List<String> = emptyList(),
) {
    val text get() = listOfNotNull(
        "$meals öğün, $measured ölçülen", "$lows öğünden sonra düşük".takeIf { lows > 0 }, "$withEvents öğün egzersiz veya hastalıkla aynı zamanda".takeIf { withEvents > 0 },
    ).joinToString(". ")
    val rise get() = medianRiseMgDl?.let { "ortanca +$it mg/dL" } ?: "veri yetersiz"
    val range get() = if (lowestRiseMgDl != null && highestRiseMgDl != null) "+$lowestRiseMgDl ile +$highestRiseMgDl arası" else null
}

/** Son 30 günde en az iki kez yenen; karbonhidrat en son yazılan miktardır. */
@Serializable data class FrequentMeal(val name: String, val carbsG: Double? = null, val times: Int)

/** contract/openapi.yaml, MealOutcomes. Hesap ve metinler sunucudadır. */
@Serializable
data class MealOutcomes(
    val days: Int, val from: String, val to: String, val now: String, val target: Target, val timing: BolusTiming, val meals: List<MealOutcome>,
    val similar: List<SimilarMeals> = emptyList(),
) {
    /** Yükselişi hesaplanamayan öğün sıralamaya girmez, sıfır sayılmaz. */
    val highestFirst get() = meals.filter { it.riseMgDl != null }.sortedByDescending { it.riseMgDl }
}

fun bolusText(bolus: MealBolus) = "Bolus ${formatUnits(bolus.units)}, " + when {
    bolus.minutesBefore == 0 -> "yemekle birlikte"
    else -> "yemekten ${abs(bolus.minutesBefore)} dakika ${if (bolus.minutesBefore > 0) "önce" else "sonra"}"
}

/** Yarım saatten uzun boşlukta çizgi kesilsin diye ayrılmış parçalar. */
fun mealRuns(points: List<MealPoint>): List<List<MealPoint>> {
    val runs = mutableListOf<MutableList<MealPoint>>()
    points.forEach { if (runs.lastOrNull()?.last()?.let { last -> it.minute - last.minute <= 30 } == true) runs.last() += it else runs += mutableListOf(it) }
    return runs
}
