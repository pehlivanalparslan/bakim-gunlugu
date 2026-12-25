package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.web.util.HtmlUtils;

/** Bir haber veya paylaşım kaynağı. Yeni kaynak bu arayüzle NewsSetup'a eklenir. */
interface NewsSource {
    /** world: haber siteleri, research: bilimsel yayınlar, post: listedeki kişilerin blog yazısı veya videosu. */
    enum Kind { world, research, post }

    /**
     * Yalnız başlık ve bağlantı; metnin kendisi alınmaz.
     *
     * @param lang başlığın dili (ISO 639-1); bilinmiyorsa null
     * @param at yayın zamanı; GDELT için haberin ilk görüldüğü, research için PubMed'e eklendiği zaman
     * @param video yalnız YouTube videosunda true
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Item(Kind kind, String title, String url, String source, String lang, Instant at, boolean video) {}

    Kind kind();

    /** Başarılı okumadan sonra bu süre dolmadan yeniden okunmaz. */
    default Duration fresh() {
        return Duration.ofHours(1);
    }

    /** En yenisi başta olmayabilir. Yanıt beklenen biçimde değilse de IOException verir. */
    List<Item> read() throws IOException, InterruptedException;

    int MAX_TITLE = 300;

    /** Dışarıdan gelen başlık düz metne çevrilir; boş kalırsa veya adres web adresi değilse öğe atlanır. */
    static Optional<Item> item(Kind kind, String title, String url, String source, String lang, Instant at, boolean video) {
        var text = plain(title);
        if (text.isEmpty() || !web(url) || at == null) return Optional.empty();
        return Optional.of(new Item(kind, text, url.strip(), source, lang, at, video));
    }

    static String plain(String title) {
        if (title == null) return "";
        // Görünmeyen denetim ve yön karakterleri başlığı olduğundan farklı gösterebilir.
        var text = HtmlUtils.htmlUnescape(title).replaceAll("</?[a-zA-Z][^<>]*>", "").replaceAll("[\\p{Cc}\\p{Cf}\\s]+", " ").strip();
        return text.length() <= MAX_TITLE ? text : text.substring(0, text.offsetByCodePoints(0, Math.min(MAX_TITLE - 1, text.codePointCount(0, text.length())))) + "…";
    }

    private static boolean web(String url) {
        if (url == null) return false;
        try {
            var address = new URI(url.strip());
            return ("https".equalsIgnoreCase(address.getScheme()) || "http".equalsIgnoreCase(address.getScheme()))
                    && address.getHost() != null && address.getRawUserInfo() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
