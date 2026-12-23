package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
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
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/days/" + day)).build();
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

    @ParameterizedTest
    @ValueSource(strings = {"dun", "2026-13-01"})
    void rejectsBadDay(String day) throws Exception {
        assertEquals(400, get(day).statusCode());
    }
}
