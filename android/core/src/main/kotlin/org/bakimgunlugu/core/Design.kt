package org.bakimgunlugu.core

/** Uygulamanın üç görünümü. Yalnız rengi, yazı tipini ve yerleşimi değiştirir; hesap, uyarı ve adımlar her görünümde aynıdır. iOS'taki karşılığı: Design.swift. */
enum class Design(
    /** Ürün adı; çevrilmez. */
    val title: String, private val aboutKey: String,
    /** Köşe yarıçapları, dp. */
    val card: Int, val button: Int, val control: Int, val icon: Int,
) {
    /** Gün bir manzara: eğri arazi, altında zemin. */
    UFUK("Ufuk", trKey("Günün bir manzara gibi görünür: eğri arazidir, üstünde güneş veya ay durur."), 26, 28, 20, 18),
    /** Gün bir saat kadranı. */
    KADRAN("Kadran", trKey("Günün 24 saatlik bir kadranda döner; sık kullanılan kayıtlar tek dokunuştadır."), 14, 12, 11, 10),
    /** Renkli bloklar ve damla karakteri. */
    DAMLA("Damla", trKey("Renkli bloklar ve kısa cümleler; Damla karakteri durumu anlatır."), 32, 26, 20, 14);

    /** Kayıtta ve design/designs.json içindeki adı. */
    val key get() = name.lowercase(java.util.Locale.ROOT)
    val about get() = trOf(aboutKey)

    companion object {
        /** Bilinmeyen (daha yeni sürümden kalan) seçimde varsayılana döner. */
        fun named(key: String?) = entries.find { it.key == key } ?: UFUK
    }
}
