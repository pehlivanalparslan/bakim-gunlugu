package org.bakimgunlugu.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LanguageTest {
    @AfterTest
    fun turkish() = Language.use("tr")

    @Test
    fun `seçilen dil metni, ondalık işaretini ve sunucuya bildirilen dili değiştirir`() {
        assertEquals(listOf("tr", ",", "Dil"), listOf(Language.code, Language.decimal, tr("Dil")))
        assertNull(Language.header)
        Language.use("en")
        assertEquals(listOf("en", ".", "Language", "en"), listOf(Language.code, Language.decimal, tr("Dil"), Language.header))
        Language.use("xx")
        assertEquals("tr", Language.code)
    }

    @Test
    fun `çevirisi olmayan metin bütünüyle Türkçe kalır`() {
        Language.use("en")
        assertEquals("Çevrilmemiş 3 metin, \$1", tr("Çevrilmemiş {0} metin, {1}", 3, "\$1"))
        assertEquals(listOf("1 reading", "2 readings"), listOf(1, 2).map { tr("{0} {0|reading|readings}", it) })
    }
}
