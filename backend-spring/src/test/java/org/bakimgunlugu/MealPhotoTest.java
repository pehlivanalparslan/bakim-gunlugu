package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Yiyecek tablosu ve fotoğraftan tahmin. Gerçek servise bağlanılmaz. */
class MealPhotoTest {
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2, 3};
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path folder;

    @Test
    void foodTableIsUsable() throws Exception {
        var ids = new HashSet<String>();
        for (var food : new Foods(JSON).all()) {
            assertTrue(ids.add(food.id()), food.id());
            assertTrue(food.carbsPer100g() >= 0 && food.carbsPer100g() <= 100, food.id());
            assertTrue(food.margin() >= 0 && food.margin() <= 0.5, food.id());
            assertFalse(food.portions().isEmpty(), food.id());
            assertTrue(food.portions().stream().allMatch(p -> p.grams() > 0 && !p.label().isBlank()), food.id());
        }
    }

    @Test
    void sampleModeAnswersWithMarkedTestData() throws Exception {
        try (var server = start(); var client = client()) {
            var table = JSON.readTree(client.send(request(server, "foods").build(), HttpResponse.BodyHandlers.ofString()).body());
            assertEquals("test", table.get("photo").asString());
            assertNull(table.get("foods").get(0).get("photo"), "İngilizce tanım istemciye gitmemeli");
            var answer = post(client, server, JPEG);
            assertEquals(200, answer.statusCode());
            assertTrue(JSON.readTree(answer.body()).get("test").asBoolean());
            assertFalse(JSON.readTree(answer.body()).get("items").isEmpty());
            assertEquals(answer.body(), post(client, server, JPEG).body());
            assertEquals(400, post(client, server, "resim değil".getBytes(StandardCharsets.UTF_8)).statusCode());
            assertEquals(413, post(client, server, new byte[4_000_001]).statusCode());
        }
    }

    @Test
    void personalDiaryNeverGetsTestData() {
        assertThrows(Exception.class, () -> start("--spring.profiles.active=kisisel", "--photo.service=test"));
        try (var server = start("--spring.profiles.active=kisisel")) {
            var photo = server.getBean(MealPhoto.class);
            assertEquals(MealPhoto.Kind.none, photo.kind());
            assertThrows(MealPhoto.Unavailable.class, () -> photo.look(JPEG));
        }
    }

    /** İstek ve yanıtın biçimi sahte sunucuyla denenir; tahminin isabeti denenmez. */
    @Test
    void claudeAnswerIsCheckedAgainstTheTable() throws Exception {
        var sent = new AtomicReference<JsonNode>();
        var reply = new AtomicReference<String>();
        var status = new AtomicReference<>(200);
        var stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/", exchange -> {
            sent.set(JSON.readTree(exchange.getRequestBody().readAllBytes()));
            var body = reply.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stub.start();
        try {
            var photo = new ClaudeMealPhoto(AnthropicOkHttpClient.builder().apiKey("deneme").maxRetries(0)
                    .baseUrl("http://127.0.0.1:" + stub.getAddress().getPort()).build(), new Foods(JSON), "claude-opus-5-6");
            reply.set(message("end_turn", """
                    {"foods":[{"id":"pilav","name":"Pilav","grams":171.6,"carbsPer100g":90},
                    {"id":"","name":"Kestaneli tatlı","grams":80,"carbsPer100g":35},
                    {"id":"","name":"Bozuk","grams":-5,"carbsPer100g":35}]}"""));
            var items = photo.look(JPEG);
            assertEquals(2, items.size());
            assertEquals(new MealPhoto.Item("pilav", "Pirinç pilavı", 172, 28, 0.3), items.get(0));
            assertEquals(new MealPhoto.Item(null, "Kestaneli tatlı", 80, 35, 0.5), items.get(1));
            assertEquals("claude-opus-5-6", sent.get().get("model").asString());
            assertEquals("json_schema", sent.get().get("output_config").get("format").get("type").asString());
            var image = sent.get().get("messages").get(0).get("content").get(0);
            assertEquals("/9j/AQID", image.get("source").get("data").asString());
            assertTrue(sent.get().toString().contains("mercimek-corbasi"));

            reply.set(message("max_tokens", "{\\\"foods\\\":["));
            assertThrows(MealPhoto.Unavailable.class, () -> photo.look(JPEG));
            status.set(401);
            reply.set("{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"x\"}}");
            assertThrows(MealPhoto.Unavailable.class, () -> photo.look(JPEG));
        } finally {
            stub.stop(0);
        }
    }

    private static String message(String stop, String text) {
        return JSON.writeValueAsString(Map.of("id", "msg_1", "type", "message", "role", "assistant", "model", "claude-opus-5-6",
                "stop_reason", stop, "content", List.of(Map.of("type", "text", "text", text)),
                "usage", Map.of("input_tokens", 1, "output_tokens", 1)));
    }

    private ConfigurableApplicationContext start(String... extra) {
        var args = Stream.concat(Stream.of("--server.port=0",
                "--separate-doses.file=" + folder.resolve("onay.json"), "--diary.database=" + folder.resolve("gunluk.db"),
                "--diary.key-file=" + folder.resolve("anahtar/gunluk.key")), Stream.of(extra));
        return new SpringApplicationBuilder(Application.class).run(args.toArray(String[]::new));
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
    }

    private static HttpRequest.Builder request(ConfigurableApplicationContext server, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port") + "/api/v1/" + path));
    }

    private static HttpResponse<String> post(HttpClient client, ConfigurableApplicationContext server, byte[] body) throws Exception {
        return client.send(request(server, "meal-photo").header("Content-Type", "image/jpeg")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
