package org.bakimgunlugu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** design/designs.json içindeki renkler. Saat ve bilgisayar göstergesi kendi renk listesini tutmaz, bu dosyayı okur. */
object SharedDesigns {
    @Serializable
    private class File(val designs: Map<String, Look>)

    @Serializable
    private class Look(val color: Map<String, Shade>)

    @Serializable
    private class Shade(val light: String, val dark: String)

    private val looks by lazy {
        Json { ignoreUnknownKeys = true }.decodeFromString(
            File.serializer(), SharedDesigns::class.java.getResourceAsStream("/designs.json")!!.use { it.readBytes().decodeToString() },
        ).designs
    }

    /** Dosyadaki sırayla; ilki varsayılandır. */
    val names get() = looks.keys.toList()

    fun title(name: String) = name.replaceFirstChar { it.uppercase() }

    /** 0xFFRRGGBB. Bilinmeyen tasarım varsayılana döner. */
    fun color(design: String, role: String, dark: Boolean): Int =
        (looks[design] ?: looks.values.first()).color.getValue(role).let { if (dark) it.dark else it.light }
            .removePrefix("#").toInt(16) or (0xFF shl 24)
}
