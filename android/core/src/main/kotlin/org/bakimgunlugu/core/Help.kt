package org.bakimgunlugu.core

import java.net.URLEncoder
import java.text.Collator
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Acil numaralar uygulamanın içindedir: internet, giriş veya konum izni olmadan görünür. */
object EmergencyNumbers {
    const val FALLBACK = "112"

    private val known: Map<String, String> by lazy {
        Json.decodeFromString(EmergencyNumbers::class.java.getResourceAsStream("/emergency-numbers.json")!!.use { it.readBytes().decodeToString() })
    }

    /** Listede olmayan ülkenin numarası uydurulmaz. */
    fun of(country: String): String? = known[country]

    /** Türkiye başta, gerisi seçilen dilin alfabesiyle. */
    fun countries(): List<String> {
        val order = Collator.getInstance(Locale.forLanguageTag(Language.code))
        return known.keys.sortedWith(compareBy<String> { it != "TR" }.thenBy(order) { countryName(it) })
    }
}

fun countryName(code: String): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.forLanguageTag(Language.code))

enum class PlaceKind(val code: String) {
    HOSPITAL("hospital"), PHARMACY("pharmacy");

    val title get() = when (this) {
        HOSPITAL -> tr("En yakın hastane")
        PHARMACY -> tr("En yakın eczane")
    }
    val unnamed get() = when (this) {
        HOSPITAL -> tr("Adı yazılmamış hastane")
        PHARMACY -> tr("Adı yazılmamış eczane")
    }

    /** Türkiye dışında haritada İngilizce sözcük daha çok yerde sonuç verir. */
    fun mapSearch(country: String): String {
        val words = if (country != "TR") code else when (this) { HOSPITAL -> "acil servis hastane"; PHARMACY -> "nöbetçi eczane" }
        return "https://www.google.com/maps/search/?api=1&query=" + URLEncoder.encode(words, "UTF-8")
    }
}

/** Yaklaşık 100 metreye yuvarlanır; daha kesin konum telefondan çıkmaz. */
class Position private constructor(val latitude: Double, val longitude: Double) {
    companion object {
        fun rounded(latitude: Double, longitude: Double) = Position(Math.round(latitude * 1000) / 1000.0, Math.round(longitude * 1000) / 1000.0)
    }
}

@Serializable
internal data class PlacesQuestion(val kind: String, val latitude: Double, val longitude: Double)

/** Kaynakta yazmayan alan null'dır; [emergency] null ise acil servisi olup olmadığı bilinmez. */
@Serializable
data class Place(
    val name: String? = null, val phone: String? = null, val address: String? = null, val emergency: Boolean? = null, val hours: String? = null,
    val dutyUntil: String? = null, val latitude: Double, val longitude: Double, val distanceM: Int,
) {
    val about get() = listOfNotNull(formatDistance(distanceM), address).joinToString(" · ")
    val emergencyNote get() = when (emergency) {
        true -> tr("Kaynakta acil servisi var yazıyor")
        false -> tr("Kaynakta acil servisi yok yazıyor")
        null -> tr("Acil servisi olup olmadığı yazmıyor")
    }
    val directions get() = "https://www.google.com/maps/dir/?api=1&destination=$latitude,$longitude"
}

/** contract/openapi.yaml, PlacesView. [duty]: off, failed veya listed. */
@Serializable
data class PlacesView(val test: Boolean, val country: String? = null, val duty: String, val places: List<Place>) {
    val onDuty get() = duty == "listed"
}

fun formatDistance(metres: Int): String =
    if (metres < 950) tr("yaklaşık {0} m", maxOf(100, (metres / 100.0).roundToInt() * 100))
    else tr("yaklaşık {0} km", String.format(Locale.ROOT, "%.1f", metres / 1000.0).replace(".", Language.decimal))

private val placesJson = Json { ignoreUnknownKeys = true }
fun parsePlaces(text: String): PlacesView = placesJson.decodeFromString(PlacesView.serializer(), text)
