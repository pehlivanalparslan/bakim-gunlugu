package org.bakimgunlugu;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** Haberler ve herkese açık hesaplar. Günlükteki hiçbir kaydı okumaz; tıbbi öneri değildir. */
@RestController
class NewsController {
    enum Service { none, test, live }

    /** @param youtube false ise hesapların videoları listelenmez, yalnız kanal bağlantısı vardır */
    record NewsView(Service service, boolean youtube, List<NewsSource.Item> items,
                    Set<NewsSource.Kind> failed, List<Creators.Creator> creators) {}

    private final News news;
    private final Creators creators;
    private final Service service;
    private final boolean youtube;

    NewsController(News news, Creators creators, @Value("${news.service}") Service service, @Value("${news.youtube-key}") String youtubeKey) {
        this.news = news;
        this.creators = creators;
        this.service = service;
        this.youtube = !youtubeKey.isBlank();
    }

    @GetMapping("/api/v1/news")
    NewsView news() {
        var headlines = news.headlines();
        return new NewsView(service, youtube, headlines.items(), headlines.failed(), creators.all());
    }

    @Configuration
    static class Setup {
        @Bean
        static News news(@Value("${news.service}") Service service, @Value("${news.youtube-key}") String youtubeKey, Mode mode, Clock clock,
                Creators creators, JsonMapper json) {
            return switch (service) {
                case none -> new News(List.of(), Clock.systemUTC());
                case test -> {
                    if (mode.personal()) throw new IllegalStateException("news.service=test yalnız örnek kipte kullanılır");
                    yield new News(Arrays.stream(NewsSource.Kind.values()).<NewsSource>map(k -> new TestNews(k, clock.instant())).toList(), Clock.systemUTC());
                }
                case live -> new News(live(new NewsHttp(Duration.ofSeconds(15)), json, creators, youtubeKey.strip()), Clock.systemUTC());
            };
        }

        private static List<NewsSource> live(NewsHttp http, JsonMapper json, Creators creators, String youtubeKey) {
            var sources = new ArrayList<NewsSource>(List.of(new WorldNews(new NewsHttp(WorldNews.LIMIT), json, WorldNews.URL, WorldNews.PAUSE), new Research(http, json, Research.URL)));
            for (var site : WorldFeed.SITES) sources.add(new WorldFeed(http, site, Clock.systemUTC()));
            for (var creator : creators.all()) {
                if (creator.feed() != null) sources.add(new BlogPosts(http, creator));
                if (creator.youtubeChannel() != null && !youtubeKey.isEmpty()) sources.add(new YouTubePosts(http, json, creator, youtubeKey, YouTubePosts.URL));
            }
            return sources;
        }
    }
}
