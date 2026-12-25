package org.bakimgunlugu;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Dünyadaki haber siteleri: GDELT Project'in ücretsiz ve anahtarsız DOC API'si. Kaynak gösterme şartı vardır.
 * 5 saniyede en çok bir istek ister ama seyrek istekleri de 429 ile geri çevirebiliyor; bu yüzden tek haber kaynağı değildir (WorldFeed).
 * 65 dili İngilizceye çevirerek taradığı için İngilizce arama diğer dilleri de bulur.
 */
class WorldNews implements NewsSource {
    static final String URL = "https://api.gdeltproject.org/api/v2/doc/doc";
    /** Yanıtı 15 saniyeyi bulabiliyor. */
    static final Duration LIMIT = Duration.ofSeconds(60);
    static final Duration PAUSE = Duration.ofSeconds(30);
    private static final int TRIES = 2;
    private static final String QUERY = "(\"type 1 diabetes\" OR \"type 1 diabetic\" OR \"tip 1 diyabet\")";
    private static final DateTimeFormatter SEEN = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    /** Metninde yalnız adı geçen haberler elenir; başlığın kendisi tip 1 diyabetle ilgili olmalıdır. */
    private static final Pattern ABOUT = Pattern.compile(String.join("|",
            "\\bT1D\\b",
            // type 1 diabetes, type 1 and type 2 diabetes, tip 1 diyabet, Typ-1-Diabetes
            "\\bt[iy]pe?[ -]?(1|I|one)\\b.{0,12}\\bd[iı]y?ab",
            // diabetes tipo 1, diabète de type 1, diabete di tipo 1, diabetes mellitus type 1
            "\\bdiab\\p{L}*( mellitus)?( d[aeio])?[ -]t[iy]p[eo]?[ -]?(1|I|uno|um)\\b",
            "1 ?型糖尿病", "диабет\\p{L}* 1"), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Map<String, String> LANGUAGES = Stream.of(Locale.getISOLanguages())
            .collect(Collectors.toMap(code -> Locale.of(code).getDisplayLanguage(Locale.ENGLISH), code -> code, (first, second) -> first));

    private final NewsHttp http;
    private final JsonMapper json;
    private final String url;
    private final Duration pause;

    WorldNews(NewsHttp http, JsonMapper json, String url, Duration pause) {
        this.http = http;
        this.json = json;
        this.url = url;
        this.pause = pause;
    }

    @Override
    public Duration fresh() {
        return Duration.ofHours(3);
    }

    @Override
    public Kind kind() {
        return Kind.world;
    }

    /** Zaman aşımında bekleyip bir kez daha dener, "çok sık istek" yanıtında denemez; arka planda çalıştığı için ekranı bekletmez. */
    @Override
    public List<Item> read() throws IOException, InterruptedException {
        for (var left = TRIES - 1; ; left--) {
            try {
                return ask();
            } catch (NewsBusy e) {
                throw e;
            } catch (IOException e) {
                if (left == 0) throw e;
                Thread.sleep(pause);
            }
        }
    }

    private List<Item> ask() throws IOException, InterruptedException {
        var body = http.get(url + "?mode=artlist&format=json&sort=datedesc&maxrecords=250&timespan=14d&query=" + NewsHttp.encode(QUERY));
        try {
            var items = new ArrayList<Item>();
            // Sık istekte ve hatada JSON yerine düz metin döner; okunamaması hata sayılır. Sonuç yoksa articles alanı olmaz.
            for (var article : json.readTree(body).path("articles")) {
                var title = NewsSource.plain(article.path("title").asString(""));
                if (!about(title)) continue;
                NewsSource.item(Kind.world, title, article.path("url").asString(""), article.path("domain").asString(""),
                        LANGUAGES.get(article.path("language").asString("")), seen(article.path("seendate").asString("")), false).ifPresent(items::add);
            }
            return items;
        } catch (JacksonException e) {
            throw new NewsBusy("GDELT yanıtı JSON değil");
        }
    }

    static boolean about(String title) {
        return ABOUT.matcher(title).find();
    }

    private static Instant seen(String text) {
        try {
            return LocalDateTime.parse(text, SEEN).toInstant(ZoneOffset.UTC);
        } catch (DateTimeException e) {
            return null;
        }
    }
}
