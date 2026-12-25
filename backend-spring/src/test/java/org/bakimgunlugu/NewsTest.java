package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** Haber kaynakları sahte sunucuyla; gerçek servislere bağlanılmaz. */
class NewsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path folder;

    private final Map<String, String> replies = new ConcurrentHashMap<>();
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    private final List<Set<String>> headers = Collections.synchronizedList(new ArrayList<>());
    private HttpServer stub;
    private String url;

    @BeforeEach
    void open() throws IOException {
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/", exchange -> {
            asked.add(exchange.getRequestURI().toString());
            headers.add(exchange.getRequestHeaders().keySet());
            var reply = replies.get(exchange.getRequestURI().getPath());
            var body = (reply == null ? "" : reply).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply == null ? 500 : 200, body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stub.start();
        url = "http://127.0.0.1:" + stub.getAddress().getPort();
    }

    @AfterEach
    void close() {
        stub.stop(0);
    }

    @Test
    void worldNewsKeepsOnlyTitlesAboutType1() throws Exception {
        replies.put("/", """
                {"articles":[
                {"url":"https://haber.example/a","title":"Tip 1 diyabetli &ouml;ğrenciler","seendate":"20261224T101500Z","domain":"haber.example","language":"Turkish","sourcecountry":"Turkey"},
                {"url":"https://news.example/b","title":"Celebrity talks about new film","seendate":"20261224T101500Z","domain":"news.example","language":"English"},
                {"url":"javascript:alert(1)","title":"Type 1 diabetes news","seendate":"20261224T101500Z","domain":"x","language":"English"},
                {"url":"https://news.example/c","title":"Type 1 diabetes news","seendate":"dün","domain":"x","language":"English"}]}""");
        var items = new WorldNews(new NewsHttp(Duration.ofSeconds(10)), JSON, url + "/", Duration.ZERO).read();
        assertEquals(List.of(new NewsSource.Item(NewsSource.Kind.world, "Tip 1 diyabetli öğrenciler", "https://haber.example/a", "haber.example", "tr",
                Instant.parse("2026-12-24T10:15:00Z"), false)), items);
        assertTrue(URLDecoder.decode(asked.getFirst(), StandardCharsets.UTF_8).contains("\"type 1 diabetes\" OR"));
        assertTrue(Collections.disjoint(headers.getFirst(), Set.of("Cookie", "Authorization", "Referer")));

        replies.put("/", "{}");
        assertTrue(new WorldNews(new NewsHttp(Duration.ofSeconds(10)), JSON, url + "/", Duration.ZERO).read().isEmpty());
        asked.clear();
        replies.put("/", "Please limit requests to one every 5 seconds");
        assertThrows(NewsBusy.class, () -> new WorldNews(new NewsHttp(Duration.ofSeconds(10)), JSON, url + "/", Duration.ZERO).read());
        assertEquals(1, asked.size(), "Çok sık istek uyarısında hemen yeniden denenmez");
    }

    @Test
    void worldNewsTriesAgainAfterATemporaryFailure() throws Exception {
        var http = new NewsHttp(Duration.ofSeconds(10)) {
            int calls;

            @Override
            byte[] get(String address, String... extra) throws IOException, InterruptedException {
                if (++calls < 2) throw new IOException("bağlanamadı");
                return super.get(address, extra);
            }
        };
        replies.put("/", "{}");
        assertTrue(new WorldNews(http, JSON, url + "/", Duration.ZERO).read().isEmpty());
        assertEquals(2, http.calls);
    }

    @Test
    void newsSitesAreFilteredByTitleAndAge() throws Exception {
        var clock = Clock.fixed(Instant.parse("2026-12-25T00:00:00Z"), ZoneOffset.UTC);
        var http = new NewsHttp(Duration.ofSeconds(10));
        replies.put("/konu", """
                <?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Konu</title>
                <entry><title>Stem cells for diabetes</title><link rel="self" href="https://a.example/x"/><link rel="alternate" type="text/html" href="https://a.example/1"/><published>2026-05-19T10:00:00Z</published></entry>
                <entry><title>Eski yazı</title><link rel="alternate" href="https://a.example/2"/><published>2025-07-17T10:00:00Z</published></entry></feed>""");
        assertEquals(List.of(new NewsSource.Item(NewsSource.Kind.world, "Stem cells for diabetes", "https://a.example/1", "Site", "en", Instant.parse("2026-05-19T10:00:00Z"), false)),
                new WorldFeed(http, new WorldFeed.Site("Site", url + "/konu", "en", true), clock).read());
        replies.put("/genel", """
                <rss version="2.0"><channel>
                <item><title>Type 1 diabetes screening</title><link>https://b.example/1</link><pubDate>Wed, 21 Jan 2026 12:47:41 EST</pubDate></item>
                <item><title>Type 2 diabetes remission</title><link>https://b.example/2</link><pubDate>Wed, 21 Jan 2026 12:47:41 EST</pubDate></item></channel></rss>""");
        var items = new WorldFeed(http, new WorldFeed.Site("Site", url + "/genel", "en", false), clock).read();
        assertEquals(List.of("https://b.example/1"), items.stream().map(NewsSource.Item::url).toList());
        assertEquals(Instant.parse("2026-01-21T17:47:41Z"), items.getFirst().at());
        replies.put("/genel", "<html><body>Bakım</body></html>");
        assertThrows(IOException.class, () -> new WorldFeed(http, new WorldFeed.Site("Site", url + "/genel", "en", false), clock).read());
    }

    /** 429'dan sonra ara bir saatten başlar, her hatada iki katına çıkar, altı saati geçmez; başarı sayacı sıfırlar. */
    @Test
    void busySourceIsLeftAloneLongerEachTime() {
        var now = new AtomicReference<>(Instant.parse("2026-12-24T10:00:00Z"));
        var clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        var reads = new AtomicInteger();
        var busy = new AtomicBoolean(true);
        var news = new News(List.of(source(NewsSource.Kind.world, () -> {
            reads.incrementAndGet();
            if (busy.get()) throw new NewsBusy("Durum 429");
            return List.of();
        })), clock);
        news.headlines();
        for (var hours : List.of(1, 2, 4, 6, 6)) {
            var before = reads.get();
            now.updateAndGet(t -> t.plus(Duration.ofHours(hours)).minusSeconds(1));
            news.headlines();
            assertEquals(before, reads.get(), hours + " saat dolmadan istek gitmez");
            now.updateAndGet(t -> t.plusSeconds(1));
            news.headlines();
            assertEquals(before + 1, reads.get());
        }
        busy.set(false);
        now.updateAndGet(t -> t.plus(News.LONGEST));
        assertTrue(news.headlines().failed().isEmpty());
        busy.set(true);
        now.updateAndGet(t -> t.plus(Duration.ofHours(1)));
        news.headlines();
        var before = reads.get();
        now.updateAndGet(t -> t.plus(News.BUSY));
        news.headlines();
        assertEquals(before + 1, reads.get());
    }

    /** Başlıkları gönderip gövdede takılan sunucu kaynağı meşgul bırakmaz. */
    @Test
    void stalledReplyIsAbandoned() {
        var release = new CountDownLatch(1);
        stub.createContext("/takilan", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertThrows(IOException.class, () -> new NewsHttp(Duration.ofMillis(300)).get(url + "/takilan")));
        } finally {
            release.countDown();
        }
    }

    /** Yavaş kaynak ekranı ve diğer kaynağı bekletmez, bir kez okunur; başlıkları gelince görünür. */
    @Test
    void slowSourceFinishesInTheBackground() throws Exception {
        var answer = new CountDownLatch(1);
        var reads = new AtomicInteger();
        var now = Instant.parse("2026-12-24T10:00:00Z");
        var slow = source(NewsSource.Kind.world, () -> {
            reads.incrementAndGet();
            answer.await();
            return List.of(new NewsSource.Item(NewsSource.Kind.world, "Geç gelen", "https://a.example/1", "a", null, now, false));
        });
        var fast = source(NewsSource.Kind.research, () -> List.of(new NewsSource.Item(NewsSource.Kind.research, "Hızlı", "https://b.example/1", "b", null, now, false)));
        var news = new News(List.of(slow, fast), Clock.fixed(now, ZoneOffset.UTC), Duration.ofMillis(500));
        for (var i = 0; i < 2; i++) {
            var first = news.headlines();
            assertEquals(List.of("Hızlı"), first.items().stream().map(NewsSource.Item::title).toList());
            assertEquals(Set.of(NewsSource.Kind.world), first.failed());
        }
        answer.countDown();
        var later = news.headlines();
        assertEquals(2, later.items().size());
        assertTrue(later.failed().isEmpty());
        assertEquals(1, reads.get());
    }

    private interface Read {
        List<NewsSource.Item> get() throws IOException, InterruptedException;
    }

    private static NewsSource source(NewsSource.Kind kind, Read read) {
        return new NewsSource() {
            @Override
            public Kind kind() {
                return kind;
            }

            @Override
            public List<Item> read() throws IOException, InterruptedException {
                return read.get();
            }
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {"New Type 1 Diabetes drug", "Living with type one diabetes", "TİP 1 DİYABET farkındalığı", "Tip 1 diyabetli çocuklar", "Leben mit Typ-1-Diabetes",
            "La diabetes tipo 1 en niños", "Le diabète de type 1", "Diabete di tipo 1: la ricerca", "T1D screening", "Diabetes mellitus type 1", "Type 1 and type 2 diabetes", "1型糖尿病の治療", "Сахарный диабет 1 типа"})
    void titlesAboutType1(String title) {
        assertTrue(WorldNews.about(title));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Type 2 diabetes drug", "Tip 2 diyabet artıyor", "Diabetes tipo 2", "Diabetes and heart health", "Type 1 error explained"})
    void otherTitles(String title) {
        assertFalse(WorldNews.about(title));
    }

    @Test
    void researchUsesTheDayItWasAdded() throws Exception {
        replies.put("/esearch.fcgi", "{\"esearchresult\":{\"idlist\":[\"42\",\"43\"]}}");
        replies.put("/esummary.fcgi", """
                {"result":{"uids":["42","43"],
                "42":{"title":"Insulin in <i>type 1</i> diabetes, p&lt;0.05.","source":"Diabetes Care","sortpubdate":"2027/02/01 00:00","history":[{"pubstatus":"pubmed","date":"2026/12/21 00:00"},{"pubstatus":"entrez","date":"2026/12/20 06:32"}]},
                "43":{"error":"cannot get document summary"}}}""");
        assertEquals(List.of(new NewsSource.Item(NewsSource.Kind.research, "Insulin in type 1 diabetes, p<0.05.", "https://pubmed.ncbi.nlm.nih.gov/42/", "Diabetes Care", "en",
                Instant.parse("2026-12-20T06:32:00Z"), false)), new Research(new NewsHttp(Duration.ofSeconds(10)), JSON, url).read());
        assertTrue(asked.get(1).contains("id=42,43"));
    }

    @Test
    void blogFeedIsReadWithoutExternalEntities() throws Exception {
        var item = "<item><title>Baz&#305; &amp;#8220;notlar&amp;#8221;</title><link>https://blog.example/%d</link><pubDate>Wed, 18 Nov 2026 04:22:11 +0000</pubDate><description>Uzun metin</description></item>";
        var feed = new StringBuilder("<?xml version=\"1.0\"?><rss><channel><title>Blog</title>");
        for (var i = 0; i < 9; i++) feed.append(item.formatted(i));
        replies.put("/feed", feed.append("</channel></rss>").toString());
        var creator = new Creators.Creator("ornek", "Örnek", "tr", List.of(), List.of(), null, null, url + "/feed", "UCornek");
        var posts = new BlogPosts(new NewsHttp(Duration.ofSeconds(10)), creator).read();
        assertEquals(5, posts.size());
        assertEquals(new NewsSource.Item(NewsSource.Kind.post, "Bazı “notlar”", "https://blog.example/0", "Örnek", "tr", Instant.parse("2026-11-18T04:22:11Z"), false), posts.getFirst());

        replies.put("/feed", "<!DOCTYPE rss [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><rss><channel><item><title>&x;</title></item></channel></rss>");
        assertThrows(IOException.class, () -> new BlogPosts(new NewsHttp(Duration.ofSeconds(10)), creator).read());
    }

    @Test
    void videosComeFromTheOfficialApi() throws Exception {
        replies.put("/playlistItems", """
                {"items":[{"snippet":{"title":"Yeni sensör"},"contentDetails":{"videoId":"abc-1","videoPublishedAt":"2026-12-01T10:00:00Z"}},
                {"snippet":{"title":"Private video"},"contentDetails":{"videoId":"abc-2"}}]}""");
        var creator = new Creators.Creator("ornek", "Örnek", "tr", List.of(), List.of(), null, null, null, "UCornek");
        var videos = new YouTubePosts(new NewsHttp(Duration.ofSeconds(10)), JSON, creator, "gizli-anahtar", url).read();
        assertEquals(List.of(new NewsSource.Item(NewsSource.Kind.post, "Yeni sensör", "https://www.youtube.com/watch?v=abc-1", "Örnek", "tr", Instant.parse("2026-12-01T10:00:00Z"), true)), videos);
        assertTrue(asked.getFirst().contains("playlistId=UUornek"));
        assertFalse(asked.getFirst().contains("gizli-anahtar"), "Anahtar adreste gitmez");
        assertTrue(headers.getFirst().contains("X-goog-api-key"));
    }

    /** Elle ilerletilen saat ve sayaçlı kaynakla. */
    @Test
    void sourcesAreReadOncePerHourAndOldTitlesSurviveFailure() {
        var clock = new Clock() {
            Instant now = Instant.parse("2026-12-24T10:00:00Z");

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now;
            }
        };
        var source = new NewsSource() {
            int reads;
            boolean broken;

            @Override
            public Kind kind() {
                return Kind.world;
            }

            @Override
            public List<Item> read() throws IOException {
                reads++;
                if (broken) throw new IOException("yok");
                return List.of(new Item(Kind.world, "Aynı haber", "https://a.example/1", "a", null, clock.now.minusSeconds(60), false),
                        new Item(Kind.world, "Aynı Haber", "https://b.example/1", "b", null, clock.now.minusSeconds(30), false),
                        new Item(Kind.world, "Başka", "https://a.example/2", "a", null, clock.now.minusSeconds(90), false));
            }
        };
        var news = new News(List.of(source), clock);
        assertEquals(List.of("Aynı Haber", "Başka"), news.headlines().items().stream().map(NewsSource.Item::title).toList());
        news.headlines();
        assertEquals(1, source.reads);
        clock.now = clock.now.plus(source.fresh());
        source.broken = true;
        var stale = news.headlines();
        assertEquals(2, source.reads);
        assertEquals(2, stale.items().size());
        assertEquals(Set.of(NewsSource.Kind.world), stale.failed());
        clock.now = clock.now.plus(Duration.ofMinutes(5));
        news.headlines();
        assertEquals(2, source.reads);
        clock.now = clock.now.plus(News.RETRY);
        source.broken = false;
        assertTrue(news.headlines().failed().isEmpty());
    }

    @Test
    void titlesAreShortPlainText() {
        assertEquals("a b", NewsSource.plain("  a\u202e\n<b>b</b> "));
        assertEquals("1 < 2 > 0", NewsSource.plain("1 &lt; 2 &gt; 0"));
        assertEquals(NewsSource.MAX_TITLE, NewsSource.plain("x".repeat(1000)).length());
        assertEquals("", NewsSource.plain(null));
    }

    @Test
    void creatorListIsUsable() throws Exception {
        var ids = new HashSet<String>();
        var hosts = Map.of("youtube", "www.youtube.com", "instagram", "www.instagram.com", "tiktok", "www.tiktok.com", "facebook", "www.facebook.com");
        for (var creator : new Creators(JSON).all()) {
            assertTrue(ids.add(creator.id()), creator.id());
            assertTrue(creator.proof().startsWith("https://"), creator.id());
            assertFalse(creator.checkedOn().isBlank() || creator.links().isEmpty() || creator.topics().isEmpty(), creator.id());
            assertTrue(Set.of("daily", "technology", "sport", "food", "advocacy", "podcast").containsAll(creator.topics()), creator.id());
            assertTrue(creator.youtubeChannel() == null || creator.youtubeChannel().matches("UC[\\w-]{22}"), creator.id());
            for (var link : creator.links()) {
                var address = URI.create(link.url());
                assertEquals("https", address.getScheme(), link.url());
                if (!link.kind().equals("blog")) assertEquals(hosts.get(link.kind()), address.getHost(), link.url());
            }
        }
    }

    @Test
    void sampleModeShowsMarkedTestDataAndPersonalDiaryNeverDoes() throws Exception {
        try (var server = start()) {
            var view = JSON.valueToTree(server.getBean(NewsController.class).news());
            assertEquals("test", view.get("service").asString());
            assertEquals(8, view.get("items").size());
            for (var item : view.get("items")) assertTrue(item.get("url").asString().startsWith("https://example.org/"));
            assertNull(view.get("creators").get(0).get("proof"));
            assertNull(view.get("creators").get(0).get("feed"));
        }
        assertThrows(Exception.class, () -> start("--spring.profiles.active=kisisel", "--news.service=test"));
    }

    /** Haberler günlükten hiçbir şey göstermez; giriş yapan herkes açabilir, girişsiz açılmaz. */
    @Test
    void newsNeedsSignIn() {
        System.setProperty("news.service", "none");
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            assertEquals(200, owner.send("GET", "news", null).status());
            assertEquals(401, server.phone().send("GET", "news", null).status());
        } finally {
            System.clearProperty("news.service");
        }
    }

    private ConfigurableApplicationContext start(String... extra) {
        var args = new ArrayList<>(List.of("--server.port=0", "--separate-doses.file=" + folder.resolve("onay.json"),
                "--diary.database=" + folder.resolve("gunluk.db"), "--diary.key-file=" + folder.resolve("anahtar/gunluk.key")));
        args.addAll(List.of(extra));
        return new SpringApplicationBuilder(Application.class).run(args.toArray(String[]::new));
    }
}
