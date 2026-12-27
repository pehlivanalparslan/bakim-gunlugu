package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.GenericApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** İsteğe bağlı yapay zeka yorumu. Gerçek servise bağlanılmaz; yanıtlar uydurmadır. */
class AiTest {
    private static final JsonMapper JSON = PersonalServer.JSON;
    private static final String SETTINGS = "{\"periods\":[{\"from\":\"00:00\",\"gramsPerUnit\":12,\"mgDlPerUnit\":50}],\"targetMgDl\":100,\"actionHours\":6,"
            + "\"stepUnits\":0.5,\"maxUnits\":10,\"automatic\":false}";
    private static final String GOOD = note("Şeker 150 dolayında ve durağan.", List.of("30 dakika sonra yeniden bakın."), List.of());

    @TempDir
    Path folder;

    private HttpServer stub;
    private final List<JsonNode> sent = new ArrayList<>();
    private volatile String reply = GOOD;
    private volatile String stop = "end_turn";
    private volatile int status = 200;

    @BeforeEach
    void claude() throws Exception {
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/", exchange -> {
            sent.add(JSON.readTree(exchange.getRequestBody().readAllBytes()));
            var body = (status == 200
                    ? JSON.writeValueAsString(Map.of("id", "msg_1", "type", "message", "role", "assistant", "model", "deneme", "stop_reason", stop,
                            "content", List.of(Map.of("type", "text", "text", reply)), "usage", Map.of("input_tokens", 1, "output_tokens", 1)))
                    : "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"x\"}}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stub.start();
    }

    @AfterEach
    void close() {
        stub.stop(0);
    }

    private static String note(String summary, List<String> points, List<Map<String, Object>> proposals) {
        // "Şimdi ne yapmalı?" yanıtının biçiminde öneri alanı yoktur.
        return JSON.writeValueAsString(proposals.isEmpty() ? Map.of("summary", summary, "points", points) : Map.of("summary", summary, "points", points, "proposals", proposals));
    }

    private static Map<String, Object> proposal(String id, double value, String reason) {
        return Map.of("id", id, "value", value, "reason", reason);
    }

    /** Kişisel günlük; Claude'un yerinde sahte sunucu vardır. */
    private PersonalServer server(String... extra) {
        var url = "http://127.0.0.1:" + stub.getAddress().getPort();
        return new PersonalServer(folder, app -> app.initializers(context -> ((GenericApplicationContext) context)
                .registerBean("fakeAssistant", Assistant.class, () -> new ClaudeAssistant(() -> AnthropicOkHttpClient.builder().apiKey("deneme").maxRetries(0).baseUrl(url).build(),
                        "deneme-model", JSON), definition -> definition.setPrimary(true))), extra);
    }

    private static void glucose(PersonalServer.Phone phone, int value, double perMinute) {
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        phone.ok("PUT", "glucose", "{\"source\":\"GizliKaynak\",\"readings\":[" + IntStream.rangeClosed(0, 4).map(i -> 4 - i)
                .mapToObj(i -> "{\"at\":\"" + CareRules.iso(now.minusSeconds(60 + i * 300L)) + "\",\"mgDl\":" + Math.round(value - perMinute * i * 5) + "}")
                .collect(Collectors.joining(",")) + "]}");
    }

    private static JsonNode ask(PersonalServer.Phone phone, String path) {
        return phone.ok("POST", path, null).json();
    }

    private static void rules(JsonNode answer, String reason) {
        assertEquals("rules", answer.get("by").asString(), answer.toString());
        assertTrue(answer.get("note").asString().contains(reason), answer.toString());
        assertFalse(answer.has("summary"), answer.toString());
        assertEquals(0, answer.get("proposals").size());
        // Yeniden sormak yalnız servis yanıt vermediğinde veya yanıt gösterilmediğinde işe yarar.
        assertEquals(reason.equals("ulaşılamadı") || reason.equals("güvenlik denetiminden"), answer.get("retry").asBoolean(), answer.toString());
    }

    @Test
    void offUntilTheOwnerTurnsItOn() {
        try (var server = server()) {
            var owner = server.owner();
            glucose(owner, 150, 0);
            var view = owner.get("ai");
            assertEquals("claude", view.get("service").asString());
            assertFalse(view.get("on").asBoolean());
            assertTrue(view.get("mayChange").asBoolean());
            assertTrue(view.get("consent").toString().contains("Anthropic"));
            rules(ask(owner, "now/ai"), "kapalı");
            assertEquals(400, owner.send("PUT", "ai", "{}").status());
            assertEquals(0, sent.size(), "Onaydan önce hiçbir şey gitmez");

            owner.ok("PUT", "ai", "{\"on\":true}");
            assertEquals("ai", ask(owner, "now/ai").get("by").asString());
            assertEquals(1, sent.size());
            owner.ok("PUT", "ai", "{\"on\":false}");
            rules(ask(owner, "now/ai"), "kapalı");
            assertEquals(1, sent.size());
        }
    }

    @Test
    void onlyTheOwnerDecidesAndOthersNeedPermission() {
        try (var server = server()) {
            var owner = server.owner();
            glucose(owner, 150, 0);
            owner.ok("PUT", "ai", "{\"on\":true}");
            var parent = member(owner, server, "dose", "glucose", "insulin", "meals", "settings");
            assertFalse(parent.get("ai").get("mayChange").asBoolean());
            assertEquals(403, parent.send("PUT", "ai", "{\"on\":false}").status());
            assertEquals("ai", ask(parent, "now/ai").get("by").asString());
            assertEquals(403, parent.status("POST", "dose-estimate/ai"), "Geçmişi göremeyen oran yorumu isteyemez");
            var school = member(owner, server, "card", "tasks");
            for (var path : List.of("GET ai", "PUT ai", "POST now/ai", "POST dose-estimate/ai")) {
                assertEquals(403, school.status(path.split(" ")[0], path.split(" ")[1]), path);
            }
        }
    }

    private static PersonalServer.Phone member(PersonalServer.Phone owner, PersonalServer server, String... permissions) {
        return MembersTest.add(server, owner, UUID.randomUUID(), MembersTest.member("Kişi " + permissions.length, "parent", Duration.ofDays(30), permissions));
    }

    @Test
    void sendsNoNamesNotesOrDatesAndShowsTheComment() {
        try (var server = server()) {
            var owner = server.owner();
            glucose(owner, 150, 0);
            var now = CareRules.iso(Instant.now().minusSeconds(600));
            var meal = UUID.randomUUID();
            owner.ok("PUT", "entries/" + meal, "{\"type\":\"meal\",\"effectiveAt\":\"" + now + "\",\"mealName\":\"GizliYemek\",\"carbsG\":47}");
            owner.ok("PUT", "care/records/" + UUID.randomUUID(), "{\"kind\":\"note\",\"at\":\"" + now + "\",\"text\":\"GizliNot\"}");
            owner.ok("PUT", "dose-settings", SETTINGS);
            owner.ok("PUT", "ai", "{\"on\":true}");
            var answer = ask(owner, "now/ai");
            assertEquals("Şeker 150 dolayında ve durağan.", answer.get("summary").asString());
            assertEquals(1, answer.get("points").size());
            assertFalse(answer.get("test").asBoolean());
            assertEquals(owner.ok("POST", "now", "{}").json().get("basis"), answer.get("basis"));

            var request = sent.getFirst();
            assertEquals("deneme-model", request.get("model").asString());
            assertEquals("json_schema", request.at("/output_config/format/type").asString());
            var data = request.get("messages").toString();
            assertTrue(data.contains("47") && data.contains("150"), data);
            for (var hidden : List.of("GizliKaynak", "GizliYemek", "GizliNot", meal.toString(), now.substring(0, 10))) assertFalse(data.contains(hidden), hidden);

            ask(owner, "now/ai");
            assertEquals(1, sent.size(), "Aynı kayıtlar için ikinci kez para ödenmez");
            assertEquals("ai", ask(owner, "now/ai?again=true").get("by").asString());
            assertEquals(2, sent.size(), "Kişi isterse yenisi istenir");
        }
    }

    /** Hata, yarım yanıt ve denetimden geçmeyen metin: uygulamanın kendi sonucu değişmez, nedeni yazılır. */
    @Test
    void anyFailureLeavesTheAppsOwnResult() {
        try (var server = server()) {
            var owner = server.owner();
            glucose(owner, 150, 0);
            owner.ok("PUT", "ai", "{\"on\":true}");
            var before = owner.ok("POST", "now", "{}").json().get("title");
            status = 401;
            rules(ask(owner, "now/ai"), "ulaşılamadı");
            status = 200;
            stop = "max_tokens";
            rules(ask(owner, "now/ai"), "ulaşılamadı");
            stop = "refusal";
            rules(ask(owner, "now/ai"), "ulaşılamadı");
            stop = "end_turn";
            reply = "{\"summary\":";
            rules(ask(owner, "now/ai"), "ulaşılamadı");
            reply = note("Şimdi 3 ünite insülin yapın.", List.of(), List.of());
            rules(ask(owner, "now/ai"), "güvenlik denetiminden");
            reply = note("Şeker birazdan 212 olur.", List.of(), List.of());
            rules(ask(owner, "now/ai"), "güvenlik denetiminden");
            reply = note("Şeker durağan.", List.of("Bolus yapın.", "30 dakika sonra bakın."), List.of());
            assertEquals("[\"30 dakika sonra bakın.\"]", ask(owner, "now/ai").get("points").toString());
            assertEquals(before, owner.ok("POST", "now", "{}").json().get("title"));
            stub.stop(0);
            owner.ok("PUT", "ai", "{\"on\":false}");
            owner.ok("PUT", "ai", "{\"on\":true}");
            rules(ask(owner, "now/ai"), "ulaşılamadı");
        }
    }

    @Test
    void notAskedWhenFixedSafetyStepsApply() {
        try (var server = server()) {
            var owner = server.owner();
            owner.ok("PUT", "ai", "{\"on\":true}");
            rules(ask(owner, "now/ai"), "sabit güvenlik");
            glucose(owner, 62, 0);
            rules(ask(owner, "now/ai"), "sabit güvenlik");
            assertEquals(0, sent.size());
        }
    }

    @Test
    void fallingFastIsNotAsked() {
        try (var server = server()) {
            var owner = server.owner();
            owner.ok("PUT", "ai", "{\"on\":true}");
            glucose(owner, 170, -3);
            rules(ask(owner, "now/ai"), "sabit güvenlik");
            assertEquals(0, sent.size());
        }
    }

    @Test
    void dailyLimitStopsSpending() {
        try (var server = server("--ai.daily-limit=1")) {
            var owner = server.owner();
            glucose(owner, 150, 0);
            owner.ok("PUT", "ai", "{\"on\":true}");
            status = 500;
            rules(ask(owner, "now/ai"), "ulaşılamadı");
            rules(ask(owner, "now/ai"), "doldu");
            rules(ask(owner, "now/ai?again=true"), "doldu");
            assertEquals(1, sent.size());
        }
    }

    /** 12 g'dan 11 g'a adım önerilen satır: aradaki değer kabul edilir, sınırı aşan ve ters yöndeki atılır. */
    @Test
    void proposalsStayWithinTheAppsLimits() {
        try (var server = server()) {
            var owner = server.owner();
            owner.ok("PUT", "dose-settings", SETTINGS);
            owner.ok("PUT", "ai", "{\"on\":true}");
            rules(ask(owner, "dose-estimate/ai"), "uygun kayıt yok");
            var today = Instant.now().atOffset(CareRules.TURKEY).toLocalDate();
            for (var day = 1; day <= 5; day++) {
                var at = today.minusDays(day).atTime(12, 0).toInstant(CareRules.TURKEY);
                owner.ok("PUT", "glucose", "{\"source\":\"A\",\"readings\":[" + IntStream.rangeClosed(0, 50)
                        .mapToObj(i -> "{\"at\":\"" + CareRules.iso(at.plusSeconds(i * 300L)) + "\",\"mgDl\":" + (120 + i) + "}").collect(Collectors.joining(",")) + "]}");
                owner.ok("PUT", "entries/" + UUID.randomUUID(), "{\"type\":\"meal\",\"effectiveAt\":\"" + CareRules.iso(at) + "\",\"mealName\":\"GizliYemek\",\"carbsG\":48}");
                owner.ok("PUT", "entries/" + UUID.randomUUID(), "{\"type\":\"insulin\",\"effectiveAt\":\"" + CareRules.iso(at) + "\",\"units\":4}");
            }
            for (var refused : new double[] {10.9, 12, 12.4, 0, -3, 1e9}) {
                reply = note("Öğle değerleri benzer.", List.of(), List.of(proposal("carbs-11:00", refused, "Kayıtlar benzer.")));
                var answer = ask(owner, "dose-estimate/ai");
                assertEquals("ai", answer.get("by").asString());
                assertEquals(0, answer.get("proposals").size(), "" + refused);
                owner.ok("PUT", "ai", "{\"on\":false}");
                owner.ok("PUT", "ai", "{\"on\":true}");
            }
            reply = note("Öğle değerleri benzer.", List.of(), List.of(proposal("carbs-11:00", 11.5, "Önce 11,5 denenir, kayıtlar benzer."),
                    proposal("carbs-11:00", 11.2, "Yineleme."), proposal("yok", 11.5, "Olmayan satır."), proposal("factor-11:00", 45, "Önerisi olmayan satır.")));
            var proposals = ask(owner, "dose-estimate/ai").get("proposals");
            assertEquals(1, proposals.size(), proposals.toString());
            assertEquals(11.5, proposals.get(0).get("to").asDouble());
            assertFalse(sent.getLast().get("messages").toString().contains("GizliYemek"));
            assertFalse(sent.getLast().get("messages").toString().contains(today.minusDays(1).toString()));
            assertEquals(1, owner.get("dose-settings").get("periods").size(), "Öneri ayarı değiştirmez");

            assertEquals(409, owner.send("PUT", "dose-estimate/applied", change("11.5", "")).status(), "Uygulamanın kendi önerisi değil");
            assertEquals(409, owner.send("PUT", "dose-estimate/applied", change("10", ",\"ai\":true")).status());
            owner.ok("PUT", "dose-estimate/applied", change("11.5", ",\"ai\":true"));
            assertEquals(11.5, owner.get("dose-settings").at("/periods/2/gramsPerUnit").asDouble());
        }
    }

    private static String change(String to, String extra) {
        return "{\"changes\":[{\"id\":\"carbs-11:00\",\"from\":12,\"to\":" + to + extra + "}]}";
    }

    @Test
    void increasesAreAtMostTenPercent() {
        var row = new DoseEstimate.Row("factor", DoseEstimate.Kind.CORRECTION, "", "", new BigDecimal(50), new BigDecimal(60), new BigDecimal(52), "", List.of());
        assertTrue(row.accepts(new BigDecimal(55)));
        assertFalse(row.accepts(new BigDecimal(56)));
        assertFalse(row.accepts(new BigDecimal(49)), "Uygulamanın önerisinin tersine gidilmez");
        assertFalse(row.accepts(new BigDecimal("52.5")), "İDF tam sayıdır");
        var none = new DoseEstimate.Row("factor", DoseEstimate.Kind.CORRECTION, "", "", new BigDecimal(50), null, null, "", List.of());
        assertFalse(none.accepts(new BigDecimal(49)));
    }

    /** Sunucu anahtarsız da açılır; test yorumu yalnız örnek kiptedir. */
    @Test
    void missingKeyNeverStopsTheServer() {
        try (var server = new PersonalServer(folder, app -> {}, "--ai.service=claude")) {
            var owner = server.owner();
            glucose(owner, 150, 0);
            owner.ok("PUT", "ai", "{\"on\":true}");
            rules(ask(owner, "now/ai"), "ulaşılamadı");
        }
        try (var server = new PersonalServer(folder.resolve("baska"))) {
            assertEquals("none", server.owner().get("ai").get("service").asString());
        }
        assertThrows(Exception.class, () -> new PersonalServer(folder.resolve("test"), app -> {}, "--ai.service=test"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Şimdi 2 ünite yeterli.", "Take 2 units.", "3 U yeterli.", "İnsülin yapın.", "Hemen düzeltme dozu yapın.", "Bolus yapmanız gerekir.", "İnsülin verin.",
            "Düzeltme insülini yapılabilir.", "Give a correction dose.", "You should take more insulin.", "Şeker 151 oldu.", "15 insülin uygun.", "", " "})
    void dangerousTextIsRefused(String text) {
        assertFalse(AiRules.allowed(text, AiRules.known("{\"a\":150,\"b\":3}")), text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Son dozun etkisi sürüyor; üst üste insülin yapmayın.", "Son 3 saatte insülin yaptıysanız günlüğe yazın.", "Şeker 150 ve durağan, 30 dakika sonra bakın.",
            "Doz gerekiyorsa doz hesabını açın.", "Do not take more insulin yet; check again in 15 minutes.", "İnsülin alımından sonra şeker düşmüş."})
    void ordinaryTextIsShown(String text) {
        assertTrue(AiRules.allowed(text, AiRules.known("{\"a\":150,\"b\":3}")), text);
    }
}
