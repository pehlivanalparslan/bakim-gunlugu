package org.bakimgunlugu.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Tıbbi belgeler ve sağlık verileri. Kimlikleri telefon üretir; yinelenen gönderim ikinci kayıt oluşturmaz. */
interface HealthDiary {
    fun health(): HealthView
    fun saveDocument(id: String, document: DocumentInput)
    /** Dosyalarıyla birlikte siler. */
    fun deleteDocument(id: String)
    /** Belge önce kaydedilmiş olmalıdır. */
    fun saveFile(document: String, id: String, type: String, bytes: ByteArray)
    fun file(document: String, id: String): ByteArray
    fun deleteFile(document: String, id: String)
    fun saveMeasure(id: String, measure: MeasureInput)
    fun deleteMeasure(id: String)
    fun importHealth(data: HealthImport)
    fun deleteImported(source: String)
}

/** contract/openapi.yaml, HealthView. Tür adları, birimler ve süre kuralları sunucudadır. */
@Serializable
data class HealthView(
    val today: String, val documentTypes: List<DocumentType>, val measureTypes: List<MeasureType>,
    val documents: List<HealthDocument>, val series: List<Series>, val sources: List<String>,
)

@Serializable data class DocumentType(val code: String, val name: String, val hint: String? = null, val noticeDays: Int? = null)
@Serializable data class MeasureType(val code: String, val name: String, val unit: String, val group: String, val decimals: Int, val min: Double, val max: Double)
@Serializable data class StoredFile(val id: String, val type: String)
@Serializable data class HealthDocument(
    val id: String, val type: String, val title: String, val issued: String? = null, val validUntil: String? = null, val institution: String? = null,
    val notes: String? = null, val files: List<StoredFile>, val status: String, val daysLeft: Int? = null, val editable: Boolean? = null,
    val noticeDays: Int? = null,
)
@Serializable data class Measure(
    val id: String, val type: String, val day: String, val value: Double, val value2: Double? = null, val name: String? = null, val unit: String? = null,
    val low: Double? = null, val high: Double? = null, val source: String? = null, val editable: Boolean? = null,
)
/** [values] en yeniden eskiye sıralıdır ve boş olamaz. */
@Serializable data class Series(
    val type: String, val name: String, val unit: String, val group: String, val average7: Double? = null, val range: String? = null, val values: List<Measure>,
)

@Serializable data class DocumentInput(
    val type: String, val title: String? = null, val issued: String? = null, val validUntil: String? = null, val institution: String? = null, val notes: String? = null,
    val noticeDays: Int? = null,
)
@Serializable data class MeasureInput(
    val type: String, val day: String, val value: Double, val value2: Double? = null, val name: String? = null, val unit: String? = null,
    val low: Double? = null, val high: Double? = null,
)
@Serializable data class DailyValue(val type: String, val day: String, val value: Double, val value2: Double? = null)
@Serializable data class HealthImport(val source: String, val measures: List<DailyValue>)

private val json = Json { ignoreUnknownKeys = true }
fun parseHealth(text: String): HealthView = json.decodeFromString(HealthView.serializer(), text)

const val PDF = "application/pdf"
const val JPEG = "image/jpeg"
const val MAX_FILES = 10
const val MAX_FILE_BYTES = 15_000_000
/** Gönderilmeyi bekleyen dosyalar bellekte durur. */
private const val MAX_WAITING_BYTES = 40_000_000

val measureGroups get() = linkedMapOf("growth" to tr("Büyüme"), "vital" to tr("Tansiyon ve nabız"), "lab" to tr("Tahliller"), "daily" to tr("Günlük yaşam"))
val rangeText get() = mapOf("below" to tr("Rapordaki aralığın altında"), "inside" to tr("Rapordaki aralıkta"), "above" to tr("Rapordaki aralığın üstünde"))

private val NOTICE_DAYS = listOf(7, 14, 30, 60, 90, 120, 180)

/** Hatırlatma seçenekleri; ilki türün önerisidir ve gün göndermez. */
fun noticeOptions(kind: DocumentType, chosen: Int?): List<Pair<Int?, String>> =
    listOf(null to (kind.noticeDays?.let { tr("{0} gün önce (önerilen)", it) } ?: tr("Hatırlatma yok"))) +
        (NOTICE_DAYS + listOfNotNull(chosen)).distinct().filter { it != kind.noticeDays }.sorted().map { it to tr("{0} gün önce", it) }

fun validityText(document: HealthDocument): String? = when (document.status) {
    "expired" -> tr("Süresi doldu")
    "soon" -> if (document.daysLeft == 0) tr("Bugün doluyor") else tr("{0} gün kaldı", document.daysLeft)
    "replaced" -> tr("Yenisi var")
    "ok" -> tr("Geçerli")
    else -> null
}

fun amountText(measure: Measure, unit: String): String {
    val value = formatNumber(measure.value) + measure.value2?.let { "/${formatNumber(it)}" }.orEmpty()
    return if (unit == "%") tr("%{0}", value) else "$value $unit"
}

fun seriesText(series: Series): String {
    val day = formatFieldDate(series.values[0].day)
    series.average7?.let { return tr("{0}\n7 günlük ortalama {1} {2}", day, formatNumber(it), series.unit) }
    return series.values.getOrNull(1)?.let { tr("{0}\nönceki {1} ({2})", day, amountText(it, series.unit), formatFieldDate(it.day)) } ?: day
}

fun limitsText(measure: Measure): String? = when {
    measure.low != null && measure.high != null -> tr("Rapordaki aralık {0}–{1}", formatNumber(measure.low), formatNumber(measure.high))
    measure.low != null -> tr("Rapordaki aralık en az {0}", formatNumber(measure.low))
    measure.high != null -> tr("Rapordaki aralık en çok {0}", formatNumber(measure.high))
    else -> null
}

/** Eklenmeyi bekleyen dosya. */
class NewFile(val name: String, val type: String, val bytes: ByteArray, val id: String = UUID.randomUUID().toString())

data class DocumentDraft(
    val id: String, val editing: Boolean, val type: String, val title: String = "", val issued: String? = null, val validUntil: String? = null,
    val institution: String = "", val notes: String = "", val stored: List<StoredFile> = emptyList(), val added: List<NewFile> = emptyList(),
    /** Bitişten kaç gün önce hatırlatılacağı; boşsa türün önerisi geçerlidir. */
    val noticeDays: Int? = null,
) {
    fun toInput(): DocumentInput {
        if (issued != null && validUntil != null && validUntil < issued) throw InvalidEntry(tr("Bitiş tarihi belge tarihinden önce olamaz."))
        return DocumentInput(type, title.orNull(), issued, validUntil, institution.orNull(), notes.orNull(), noticeDays)
    }

    fun with(files: List<NewFile>): DocumentDraft {
        if (stored.size + added.size + files.size > MAX_FILES) throw InvalidEntry(tr("Bir belgeye en çok {0} dosya eklenebilir.", MAX_FILES))
        files.firstOrNull { it.bytes.size > MAX_FILE_BYTES }?.let { throw InvalidEntry(tr("{0} 15 MB'tan büyük.", it.name)) }
        if ((added + files).sumOf { it.bytes.size } > MAX_WAITING_BYTES) throw InvalidEntry(tr("Dosyalar bir seferde gönderilemeyecek kadar büyük. Önce ekledikleriniz ile kaydedin, sonra kalanını ekleyin."))
        return copy(added = added + files)
    }

    /** [file] sunucuya ulaştı. */
    fun uploaded(file: NewFile) = copy(added = added - file, stored = stored + StoredFile(file.id, file.type))

    companion object {
        fun new(view: HealthView) = DocumentDraft(UUID.randomUUID().toString(), false, view.documentTypes.first().code)
        fun of(d: HealthDocument, view: HealthView) = DocumentDraft(
            d.id, true, d.type, d.title.takeIf { title -> title != view.documentTypes.firstOrNull { it.code == d.type }?.name }.orEmpty(),
            d.issued, d.validUntil, d.institution.orEmpty(), d.notes.orEmpty(), d.files, noticeDays = d.noticeDays,
        )
    }
}

data class MeasureDraft(
    val id: String, val editing: Boolean, val type: String, val day: String, val value: String = "", val value2: String = "",
    val name: String = "", val unit: String = "", val low: String = "", val high: String = "",
) {
    val pressure get() = type == "bloodPressure"
    val other get() = type == "otherLab"

    fun toInput(kind: MeasureType): MeasureInput {
        fun read(text: String) = number(text, tr("Sayıları rakamla yazın, örneğin 27,5."), if (kind.max > 1000) 2 else maxOf(2, kind.decimals))
        val lab = kind.group == "lab"
        return MeasureInput(
            type, day, read(value), if (pressure) read(value2) else null,
            if (other) name.orNull() ?: throw InvalidEntry(tr("Tahlilin adını yazın.")) else null, if (other) unit.orNull() ?: throw InvalidEntry(tr("Tahlilin birimini yazın.")) else null,
            low.takeIf { lab }?.orNull()?.let(::read), high.takeIf { lab }?.orNull()?.let(::read),
        )
    }

    companion object {
        fun new(view: HealthView, type: String = "weight") = MeasureDraft(UUID.randomUUID().toString(), false, type, view.today)
        fun of(m: Measure): MeasureDraft {
            fun text(n: Double?) = n?.let(::formatNumber).orEmpty()
            return MeasureDraft(m.id, true, m.type, m.day, text(m.value), text(m.value2), m.name.orEmpty(), m.unit.orEmpty(), text(m.low), text(m.high))
        }
    }
}

private fun String.orNull() = trim().ifEmpty { null }

/** Telefondan okunan ham değerleri sunucunun kabul ettiği basamağa yuvarlar; sınır dışındaki değer aktarımın tamamını durdurmasın diye atlanır. */
fun importable(values: List<DailyValue>, view: HealthView): List<DailyValue> = values.mapNotNull { v ->
    val kind = view.measureTypes.firstOrNull { it.code == v.type } ?: return@mapNotNull null
    fun round(n: Double) = BigDecimal(n).setScale(kind.decimals, RoundingMode.HALF_UP).toDouble()
    if (!v.value.isFinite() || v.value2?.isFinite() == false) return@mapNotNull null
    val value = round(v.value)
    val value2 = v.value2?.let(::round)
    val pressure = v.type != "bloodPressure" || value2 != null && value2 >= 20 && value2 <= 200 && value2 < value
    v.copy(value = value, value2 = value2).takeIf { value in kind.min..kind.max && pressure && v.day <= view.today }
}
