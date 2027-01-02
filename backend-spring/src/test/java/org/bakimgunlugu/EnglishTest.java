package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sunucunun İngilizce yazdığı metinler: hiçbiri Türkçe kalmaz, güvenlik metinlerindeki sayılar değişmez. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"separate-doses.file=target/english-test/none.json", "diary.database=target/english-test/none.db", "diary.key-file=target/english-test/none.key"})
class EnglishTest {
    private static final Pattern TURKISH = Pattern.compile("[çğışÇĞİŞ]");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");

    @LocalServerPort
    int port;

    private final JsonMapper json = JsonMapper.builder().build();

    @AfterEach
    void turkish() {
        Texts.clear();
    }

    private JsonNode get(String path, String language) throws Exception {
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path)).header("App-Language", language).build();
            return json.readTree(client.send(request, HttpResponse.BodyHandlers.ofString()).body());
        }
    }

    private static void compare(String at, JsonNode turkish, JsonNode english, JsonNode texts, List<String> left) {
        if (turkish.isString()) {
            var text = turkish.stringValue();
            if (texts.has(text) && !texts.get(text).stringValue().equals(text) && english.stringValue().equals(text)) left.add(at + ": " + text);
        }
        assertEquals(turkish.size(), english.size(), at);
        turkish.properties().forEach(p -> compare(at + "." + p.getKey(), p.getValue(), english.get(p.getKey()), texts, left));
        if (turkish.isArray()) for (var i = 0; i < turkish.size(); i++) compare(at, turkish.get(i), english.get(i), texts, left);
    }

    /** Çevirisi olan bir metin İngilizce yanıtta Türkçe duruyorsa çeviri unutulmuştur. Kişinin yazdığı adlar çevrilmez. */
    @ParameterizedTest
    @ValueSource(strings = {"days/today", "reports/14", "meals/30", "sleep-report/14", "visit-summary/30", "care", "health", "foods", "dose-estimate", "insulin-sensitivity", "tasks", "members", "frequent-meals", "ai"})
    void nothingTranslatableStaysTurkish(String path) throws Exception {
        var texts = json.readTree(Files.readString(Path.of("../contract/i18n/en.json")));
        var left = new ArrayList<String>();
        compare(path, get(path, "tr"), get(path, "en"), texts, left);
        left.removeIf(line -> line.matches("care\\.(supplies|records)\\.name: .*|health\\.documents\\.title: .*|(meals|frequent-meals).*\\.name: .*"));
        assertEquals(List.of(), left);
    }

    private static NowAdvice advice(String language, int glucose, double perMinute, String ketones) {
        Texts.use(language);
        var now = CareRules.instant("2026-12-23T13:00:00+03:00");
        var readings = new ArrayList<Glucose.Reading>();
        for (var minute = 17; minute >= 2; minute -= 5) {
            readings.add(new Glucose.Reading(now.minus(Duration.ofMinutes(minute)), (int) Math.round(glucose - perMinute * (minute - 2)), "Test"));
        }
        var settings = new DoseSettings(List.of(new DoseSettings.Period("00:00", new BigDecimal("7.5"), new BigDecimal(50))), 100, new BigDecimal(5), new BigDecimal("0.1"),
                new BigDecimal(15), false);
        return NowAdvice.of(now, readings, List.of(), settings, null, new NowAdvice.Question(new BigDecimal("37.5"), true, ketones));
    }

    /** Düşük, düşüyor, yüksek, ketonlu ve olağan durum: metin bütünüyle İngilizce, doz ve eşikler Türkçedekiyle aynı. */
    @ParameterizedTest
    @CsvSource({"48,0,none", "65,0,none", "85,-2.5,none", "150,0,none", "290,0,present", "290,0,unknown", "350,1,none"})
    void safetyTextsAreWholeAndKeepTheirNumbers(int glucose, double perMinute, String ketones) {
        var turkish = json.writeValueAsString(advice("tr", glucose, perMinute, ketones));
        var english = json.writeValueAsString(advice("en", glucose, perMinute, ketones));
        assertFalse(TURKISH.matcher(english).find(), english);
        assertEquals(numbers(turkish), numbers(english), () -> turkish + "\n" + english);
    }

    private static List<String> numbers(String text) {
        return NUMBER.matcher(text).results().map(m -> m.group().replace(',', '.')).sorted().toList();
    }

    @Test
    void doseIsWrittenWithTheDecimalPoint() {
        var english = json.writeValueAsString(advice("en", 150, 0, "none"));
        assertTrue(english.contains("37.5 g ÷ 7.5 = 5 units"), english);
    }
}
