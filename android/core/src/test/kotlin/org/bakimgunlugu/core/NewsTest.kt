package org.bakimgunlugu.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NewsTest {
    private val sample = parseNews(File("../../contract/expected/news.json").readText())

    @Test fun `başlığın altında kaynak, tarih ve dil yazar`() {
        assertEquals("Örnek Gazete · 23 Aralık 11:00 · Türkçe", sample.items.first().about)
        assertEquals("Sample Journal · 22 Aralık", sample.items("research", null).first().about)
        assertEquals("Örnek hesap · 22 Aralık · Türkçe · video", sample.items("post", null).first().about)
    }

    @Test fun `diller Türkçe başta sıralanır ve listeyi süzer`() {
        assertEquals(listOf("tr", "de", "en"), sample.languages("world"))
        assertEquals(1, sample.items("world", "de").size)
        assertEquals(4, sample.items("world", null).size)
    }

    @Test fun `sunucunun gönderdiği her konu ve bağlantının adı vardır`() = sample.creators.forEach {
        assertEquals(it.topics.size + 1, it.about.split(" · ").size, it.id)
        assertTrue(it.links.none { link -> link.label == "Bağlantı" }, it.id)
    }
}
