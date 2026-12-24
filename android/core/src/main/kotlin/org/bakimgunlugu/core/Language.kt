package org.bakimgunlugu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** [decimal] yalnız gösterimde kullanılır; girişte virgül de nokta da kabul edilir. */
@Serializable
data class LanguageChoice(val code: String, val name: String, val decimal: String)

/** Uygulamanın dili. Türkçe metin anahtardır; çeviriler contract/i18n içindedir ve sunucu, web, iPhone aynı dosyayı okur. */
object Language {
    val choices: List<LanguageChoice> by lazy { read("languages") }

    private class Current(val choice: LanguageChoice, val texts: Map<String, String>)

    @Volatile
    private var current: Current? = null

    val code: String get() = current?.choice?.code ?: choices.first().code
    val decimal: String get() = current?.choice?.decimal ?: choices.first().decimal

    /** Sunucunun yazdığı metinler de aynı dilde gelsin; Türkçede gönderilmez. */
    internal val header: String? get() = code.takeIf { it != choices.first().code }

    /** Bilinmeyen dilde Türkçeye döner. */
    fun use(code: String) {
        val choice = choices.find { it.code == code } ?: choices.first()
        current = Current(choice, if (choice == choices.first()) emptyMap() else read(choice.code))
    }

    internal fun text(key: String): String = current?.texts?.get(key) ?: key

    private inline fun <reified T> read(name: String): T =
        Json.decodeFromString(Language::class.java.getResourceAsStream("/i18n/$name.json")!!.use { it.readBytes().decodeToString() })
}

private val place = Regex("""\{(\d+)(?:\|([^|{}]*)\|([^|{}]*))?\}""")

/** Çevirisi olmayan metin, yarım kalmasın diye bütünüyle Türkçe gösterilir. */
fun tr(text: String, vararg values: Any?): String = place.replace(Language.text(text)) {
    val value = values[it.groupValues[1].toInt()].toString()
    if (it.groups[2] == null) value else if (value == "1") it.groupValues[2] else it.groupValues[3]
}

/** Sabitlerdeki metni çeviri anahtarı olarak işaretler, çevirmez; gösterilirken [trOf] ile çevrilir. */
fun trKey(text: String) = text

/** [trKey] ile işaretlenmiş metni seçili dile çevirir. */
fun trOf(key: String) = tr(key)
