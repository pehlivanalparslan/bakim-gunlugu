package org.bakimgunlugu.core

import java.time.OffsetDateTime
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** [lang] bilinmiyorsa null. [kind]: world, research veya post. */
@Serializable
data class NewsItem(val kind: String, val title: String, val url: String, val source: String, val lang: String? = null, val at: String, val video: Boolean = false) {
    /** Kaynak, tarih ve dil. Yayının yalnız listeye eklendiği gün bilinir. */
    val about get() = listOfNotNull(
        source,
        if (kind == "world") formatDateTime(at) else formatDayMonth(turkeyDay(OffsetDateTime.parse(at).toInstant())),
        lang?.takeIf { kind != "research" }?.let(::languageName),
        tr("video").takeIf { video },
    ).joinToString(" · ")
}

@Serializable data class CreatorLink(val kind: String, val url: String) {
    val label get() = linkNames[kind] ?: tr("Bağlantı")
}

@Serializable data class Creator(val id: String, val name: String, val lang: String, val topics: List<String>, val links: List<CreatorLink>) {
    val about get() = (listOf(languageName(lang)) + topics.mapNotNull(::topicName)).joinToString(" · ")
}

/** contract/openapi.yaml, NewsView. [failed]: kaynağı yanıt vermeyen türler. */
@Serializable
data class NewsView(val service: String, val youtube: Boolean, val items: List<NewsItem>, val failed: List<String>, val creators: List<Creator>) {
    /** Başlıkların dilleri; uygulamanın dili başta. */
    fun languages(kind: String) = items.filter { it.kind == kind }.mapNotNull { it.lang }.distinct().sortedWith(compareBy({ it != Language.code }, ::languageName))
    fun items(kind: String, lang: String?) = items.filter { it.kind == kind && (lang == null || it.lang == lang) }
}

private fun topicName(topic: String) = when (topic) {
    "daily" -> tr("günlük yaşam")
    "technology" -> tr("teknoloji")
    "sport" -> tr("spor")
    "food" -> tr("beslenme")
    "advocacy" -> tr("hak savunuculuğu")
    "podcast" -> tr("podcast")
    else -> null
}
private val linkNames = mapOf("blog" to "Blog", "youtube" to "YouTube", "instagram" to "Instagram", "tiktok" to "TikTok", "facebook" to "Facebook")

fun languageName(code: String): String = Locale.forLanguageTag(code).getDisplayLanguage(Locale.forLanguageTag(Language.code))

private val newsJson = Json { ignoreUnknownKeys = true }
fun parseNews(text: String): NewsView = newsJson.decodeFromString(NewsView.serializer(), text)
