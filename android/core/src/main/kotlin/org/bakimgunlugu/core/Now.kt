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

/** K/İ ve İDF'nin kayıtlardan tahmini. Kişi uygulamadıkça ayar değişmez. [blocked] doluysa hiçbir değer hesaplanmamıştır. */
@Serializable
data class DoseEstimate(
    val days: Int, val blocked: String? = null, val rows: List<Row>, val skipped: List<Skipped>, val notes: List<String>,
    val draft: List<Draft>? = null, val previous: Previous? = null,
) {
    /** [offer]: bir seferde uygulanabilecek değer; yoksa nedeni [text] içindedir. */
    @Serializable
    data class Row(
        val id: String, val title: String, val unit: String, val current: Double? = null, val value: Double? = null, val offer: Double? = null,
        val text: String, val records: List<Used>,
    ) {
        val empty get() = value == null && records.isEmpty()
    }

    @Serializable
    data class Used(
        val id: String, val at: String, val name: String? = null, val carbsG: Double? = null, val units: Double,
        val startMgDl: Int, val endMgDl: Int, val value: Double? = null,
    )

    @Serializable
    data class Skipped(val text: String, val count: Int)

    /** Ayar hiç girilmemişken formu dolduracak değerler; hesaplanamayan boştur. */
    @Serializable
    data class Draft(val from: String, val gramsPerUnit: Double? = null, val mgDlPerUnit: Double? = null)

    @Serializable
    data class Previous(val at: String, val periods: List<DoseSettings.Period>)
}

/** Kişinin ekranda görüp seçtiği değişiklikler. */
@Serializable
data class DoseChanges(val changes: List<Change>) {
    @Serializable
    data class Change(
        val id: String, val from: Double, val to: Double,
        /** Uygulamanın değil yapay zekanın önerdiği değer; sunucu sınırları yeniden denetler. */
        val ai: Boolean? = null,
    )
}

/** [ketones]: none, present veya unknown. */
@Serializable
data class NowQuestion(val carbsG: Double? = null, val dosesComplete: Boolean? = null, val ketones: String? = null)

/** Şu anki duruma göre öneri. [dose] yoksa nedeni [noDose] içindedir; [activeUnits] yoksa etkisi süren insülin bilinmiyordur, sıfır değildir. */
@Serializable
data class NowAdvice(
    val now: String, val glucose: Current? = null, val level: String, val title: String, val action: String,
    val activeUnits: Double? = null, val dose: Dose? = null, val noDose: List<String>, val notes: List<String>,
    val activeDoses: List<ActiveDose> = emptyList(),
    /** Hesabın dayandığı ölçüm, doz, öğün ve ayarların özeti. */
    val basis: String? = null,
    /** Yalnız sabit güvenlik adımları geçerlidir, yapay zekaya sorulmaz. */
    val rulesOnly: Boolean = false,
) {
    /** Kayıtlar ve ölçüm aynıysa doğrudur; etkisi süren insülinin zamanla azalması değişiklik sayılmaz. */
    fun sameBasis(other: NowAdvice) =
        basis == other.basis && activeDoses == other.activeDoses && glucose?.at == other.glucose?.at && glucose?.mgDl == other.glucose?.mgDl

    @Serializable
    data class ActiveDose(val at: String, val units: Double)

    @Serializable
    data class Current(val mgDl: Int, val at: String, val source: String, val changePerMinute: Double? = null)

    @Serializable
    data class Dose(val units: Double, val steps: List<String>, val validUntil: String)

    val low get() = level == "LOW" || level == "VERY_LOW"
}

fun trendText(perMinute: Double?) = when {
    perMinute == null -> tr("yönü bilinmiyor")
    perMinute <= -2 -> tr("hızlı düşüyor")
    perMinute <= -1 -> tr("düşüyor")
    perMinute < 1 -> tr("dengeli")
    perMinute < 2 -> tr("yükseliyor")
    else -> tr("hızlı yükseliyor")
}

/** Virgül de nokta da ondalık ayırıcıdır. "1,500" gibi binlik sanılabilecek yazım null döner; [decimals] 3 yalnız binlere ulaşmayan tahlillerdedir. */
fun parseNumber(text: String, decimals: Int = 2): Double? =
    text.trim().takeIf { Regex("[0-9]+([.,][0-9]{1,$decimals})?|0[.,][0-9]{1,9}").matches(it) }?.replace(',', '.')?.toDouble()
