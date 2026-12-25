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

    /** Virgül İngilizcede binlik ayırıcıdır; 1,500 yazan kişinin 1,5 yazmış sayılması doz hatası olur. */
    @Test
    fun `her dilde virgül ve nokta ondalıktır, binlik sanılabilecek yazım okunmaz`() {
        for (code in listOf("tr", "en")) {
            Language.use(code)
            assertEquals(listOf(2.5, 2.5, 45.0, 0.125), listOf("2,5", " 2.5 ", "45", "0,125").map { parseNumber(it) })
            assertEquals(1.253, parseNumber("1.253", decimals = 3))
            for (bad in listOf("", "2,", ",5", "-1", "1e2", "1.000,5", "1,500", "1.500", "12,000")) assertNull(parseNumber(bad), bad)
        }
    }

    @Test
    fun `çevirisi olmayan metin bütünüyle Türkçe kalır`() {
        Language.use("en")
        assertEquals("Çevrilmemiş 3 metin, \$1", tr("Çevrilmemiş {0} metin, {1}", 3, "\$1"))
        assertEquals(listOf("1 reading", "2 readings"), listOf(1, 2).map { tr("{0} {0|reading|readings}", it) })
    }
}
