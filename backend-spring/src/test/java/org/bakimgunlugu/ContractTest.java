package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"separate-doses.file=target/contract-test/none.json", "diary.database=target/contract-test/none.db",
        "diary.key-file=target/contract-test/none.key"})
class ContractTest {
    @LocalServerPort
    int port;

    private final JsonMapper json = JsonMapper.builder().build();

    private HttpResponse<String> get(String day) throws Exception {
        return getPath("days/" + day);
    }

    private HttpResponse<String> getPath(String path) throws Exception {
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path)).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    /** 2 ile 2.0 aynı sayıdır. */
    private static boolean same(JsonNode a, JsonNode b) {
        return a.equals((x, y) -> x.isNumber() && y.isNumber() ? Double.compare(x.asDouble(), y.asDouble()) : x.equals(y) ? 0 : 1, b);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-20", "2026-12-21", "2026-12-22", "2026-12-23"})
    void matchesExpected(String day) throws Exception {
        var expected = json.readTree(Files.readString(Path.of("../contract/expected/day-" + day + ".json")));
        var actual = json.readTree(get(day).body());
        assertEquals(true, same(expected, actual), () -> "Fark: " + actual);
    }

    /** Örnek kipte üç aylık geçmişle rapor denenebilir; gerçek ölçüm yazılamaz. */
    @Test
    void sampleReport() throws Exception {
        var report = json.readTree(getPath("reports/90").body());
        assertEquals(90, report.get("daily").size());
        assertEquals(true, report.get("coveragePercent").asDouble() > 90);
        assertEquals("LOW", report.get("advice").get(0).get("kind").asString());
        var expected = json.readTree(Files.readString(Path.of("../contract/expected/report-14.json")));
        var actual = json.readTree(getPath("reports/14").body());
        assertEquals(true, same(expected, actual), () -> "Fark: " + actual);
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var body = "{\"source\":\"Dexcom\",\"readings\":[{\"at\":\"2026-12-23T13:00:00+03:00\",\"mgDl\":120}]}";
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/glucose")).header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(body)).build();
            assertEquals(409, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
        }
    }

    @Test
    void sampleMeals() throws Exception {
        var expected = json.readTree(Files.readString(Path.of("../contract/expected/meals-7.json")));
        var actual = json.readTree(getPath("meals/7").body());
        assertEquals(true, same(expected, actual), () -> "Fark: " + actual);
        assertEquals(400, getPath("meals/8").statusCode());
    }

    @Test
    void sampleNews() throws Exception {
        var expected = json.readTree(Files.readString(Path.of("../contract/expected/news.json")));
        var actual = json.readTree(getPath("news").body());
        assertEquals(true, same(expected, actual), () -> "Fark: " + actual);
    }

    /** İstemcilerin testleri bu yanıtı okur. */
    @Test
    void sampleRecipes() throws Exception {
        var expected = json.readTree(Files.readString(Path.of("../contract/expected/recipes.json")));
        var actual = json.readTree(getPath("recipes").body());
        assertEquals(true, same(expected, actual), () -> "Fark: " + actual);
    }

    @ParameterizedTest
    @ValueSource(strings = {"hospital", "pharmacy"})
    void samplePlaces(String kind) throws Exception {
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/places")).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"kind\":\"" + kind + "\",\"latitude\":39,\"longitude\":33}")).build();
            var actual = json.readTree(client.send(request, HttpResponse.BodyHandlers.ofString()).body());
            var expected = json.readTree(Files.readString(Path.of("../contract/expected/places-" + kind + ".json")));
            assertEquals(true, same(expected, actual), () -> "Fark: " + actual);
        }
    }

    @Test
    void sampleFrequentMeals() throws Exception {
        var expected = json.readTree(Files.readString(Path.of("../contract/expected/frequent-meals.json")));
        var actual = json.readTree(getPath("frequent-meals").body());
        assertEquals(true, same(expected, actual), () -> "Fark: " + actual);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dun", "2026-13-01"})
    void rejectsBadDay(String day) throws Exception {
        assertEquals(400, get(day).statusCode());
    }
}
