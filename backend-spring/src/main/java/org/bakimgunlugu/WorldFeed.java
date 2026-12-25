package org.bakimgunlugu;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Başlıklarının başka yerde gösterilmesine koşullarında izin veren haber sitesi.
 * Koşulların ortak noktası: başlık değiştirilmez, kaynağın adı yazılır, bağlantı özgün sayfaya gider.
 */
class WorldFeed implements NewsSource {
    /** Bu sitelerde konu haftada birden az çıkar; daha eskisi haber sayılmaz. */
    static final Duration OLDEST = Duration.ofDays(365);

    /** @param topic akışın tamamı tip 1 diyabet konusundaysa true; değilse başlığa bakılır */
    record Site(String name, String url, String lang, boolean topic) {}

    static final List<Site> SITES = List.of(
            // theconversation.com/global/republishing-guidelines
            new Site("The Conversation", "https://theconversation.com/topics/type-1-diabetes-6236/articles.atom", "en", true),
            // medicalxpress.com/feeds
            new Site("Medical Xpress", "https://medicalxpress.com/rss-feed/tags/diabetes/", "en", false),
            // sciencedaily.com/terms.htm; adın böyle yazılmasını ister
            new Site("Science Daily", "https://www.sciencedaily.com/rss/health_medicine/diabetes.xml", "en", false));

    private final NewsHttp http;
    private final Site site;
    private final Clock clock;

    WorldFeed(NewsHttp http, Site site, Clock clock) {
        this.http = http;
        this.site = site;
        this.clock = clock;
    }

    @Override
    public Kind kind() {
        return Kind.world;
    }

    @Override
    public List<Item> read() throws IOException, InterruptedException {
        var oldest = clock.instant().minus(OLDEST);
        return Feed.read(http.get(site.url())).stream()
                .map(e -> NewsSource.item(Kind.world, e.title(), e.url(), site.name(), site.lang(), e.at(), false)).flatMap(Optional::stream)
                .filter(i -> i.at().isAfter(oldest) && (site.topic() || WorldNews.about(i.title()))).toList();
    }
}
