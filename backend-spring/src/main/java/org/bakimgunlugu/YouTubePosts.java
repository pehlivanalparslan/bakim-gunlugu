package org.bakimgunlugu;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Listedeki bir kişinin son videoları: YouTube Data API (günde 10.000 birim ücretsiz, her okuma 1 birim).
 * Sayfadan veya robots.txt'nin kapattığı akıştan okunmaz. Başlıklar yalnız bellekte ve bir saat kadar durur (şart: en çok 30 gün).
 */
class YouTubePosts implements NewsSource {
    static final String URL = "https://www.googleapis.com/youtube/v3";

    private final NewsHttp http;
    private final JsonMapper json;
    private final Creators.Creator creator;
    private final String key;
    private final String url;

    YouTubePosts(NewsHttp http, JsonMapper json, Creators.Creator creator, String key, String url) {
        this.http = http;
        this.json = json;
        this.creator = creator;
        this.key = key;
        this.url = url;
    }

    @Override
    public Kind kind() {
        return Kind.post;
    }

    @Override
    public List<Item> read() throws IOException, InterruptedException {
        // Kanalın bütün yüklemeleri, kimliği UC yerine UU ile başlayan oynatma listesindedir.
        var uploads = "UU" + creator.youtubeChannel().substring(2);
        var body = http.get(url + "/playlistItems?part=snippet,contentDetails&maxResults=5&playlistId=" + uploads, "X-Goog-Api-Key", key);
        try {
            var items = new ArrayList<Item>();
            for (var video : json.readTree(body).required("items")) {
                var details = video.path("contentDetails");
                NewsSource.item(Kind.post, video.path("snippet").path("title").asString(""),
                        "https://www.youtube.com/watch?v=" + NewsHttp.encode(details.path("videoId").asString("")), creator.name(), creator.lang(),
                        published(details.path("videoPublishedAt").asString("")), true).ifPresent(items::add);
            }
            return items;
        } catch (JacksonException e) {
            throw new IOException("YouTube yanıtı okunamadı");
        }
    }

    /** Silinmiş ve gizli videoda tarih yoktur; listeye alınmaz. */
    private static Instant published(String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeException e) {
            return null;
        }
    }
}
