package org.bakimgunlugu.core

import kotlinx.serialization.Serializable

/** Kişinin kendi girdiği doz hesabı değerleri; varsayılan yoktur. */
@Serializable
data class DoseSettings(
    val periods: List<Period>, val targetMgDl: Int, val actionHours: Double, val stepUnits: Double, val maxUnits: Double, val automatic: Boolean,
) {
    @Serializable
    data class Period(val from: String, val gramsPerUnit: Double, val mgDlPerUnit: Double)
}

/** [ketones]: none, present veya unknown. */
@Serializable
data class NowQuestion(val carbsG: Double? = null, val dosesComplete: Boolean? = null, val ketones: String? = null)

/** Şu anki duruma göre öneri. [dose] yoksa nedeni [noDose] içindedir; [activeUnits] yoksa etkisi süren insülin bilinmiyordur, sıfır değildir. */
@Serializable
data class NowAdvice(
    val now: String, val glucose: Current? = null, val level: String, val title: String, val action: String,
    val activeUnits: Double? = null, val dose: Dose? = null, val noDose: List<String>, val notes: List<String>,
) {
    @Serializable
    data class Current(val mgDl: Int, val at: String, val source: String, val changePerMinute: Double? = null)

    @Serializable
    data class Dose(val units: Double, val steps: List<String>, val validUntil: String)

    val low get() = level == "LOW" || level == "VERY_LOW"
}

fun trendText(perMinute: Double?) = when {
    perMinute == null -> "yönü bilinmiyor"
    perMinute <= -2 -> "hızlı düşüyor"
    perMinute <= -1 -> "düşüyor"
    perMinute < 1 -> "dengeli"
    perMinute < 2 -> "yükseliyor"
    else -> "hızlı yükseliyor"
}

/** Ondalık ayırıcı virgül veya noktadır; belirsiz yazım null döner. */
fun parseNumber(text: String): Double? =
    text.trim().takeIf { Regex("[0-9]+([.,][0-9]+)?").matches(it) }?.replace(',', '.')?.toDouble()
