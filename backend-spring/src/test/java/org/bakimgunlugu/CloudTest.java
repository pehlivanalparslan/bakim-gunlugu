package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.bakimgunlugu.Model.DayView;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Bulut kipi: PostgreSQL'i paylaşan iki sunucu kopyası, yük dengeleyicinin arkasında. Docker yoksa atlanır. */
@Testcontainers(disabledWithoutDocker = true)
@ExtendWith(OutputCaptureExtension.class)
class CloudTest {
    private static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String CODE = "KURULUM-KODU-2026";
    private static final String PASSWORD = "uzun bir deneme sifresi";
    private static final String ENTRY = "entries/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";

    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

    @TempDir
    Path folder;

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, String> cookies = new HashMap<>();

    @BeforeEach
    void emptyDatabase() {
        database().sql("DROP SCHEMA public CASCADE").update();
        database().sql("CREATE SCHEMA public").update();
    }

    private static JdbcClient database() {
        return JdbcClient.create(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
    }

    @Test
    void copiesShareLoginAndEntries(CapturedOutput output) throws Exception {
        var at = CareRules.iso(Instant.now().minusSeconds(3600));
        try (var a = start(); var b = start()) {
            signUp(a);
            assertEquals(200, send(b, "GET", "days/today", null).statusCode(), "Oturum öbür kopyada da geçerli olmalı");
            assertEquals(204, send(a, "PUT", ENTRY, meal(at, "Gizli mercimek")).statusCode());
            assertEquals("Gizli mercimek", day(b, at).events().getFirst().name());
            assertEquals(204, send(b, "PUT", ENTRY, meal(at, "Gizli bulgur")).statusCode());
            assertEquals("Gizli bulgur", day(a, at).events().getFirst().name());
            assertEquals(204, send(b, "DELETE", ENTRY, null).statusCode());
            assertEquals(0, day(a, at).events().size());

            // Pompa kaydı bir kopyaya, elle giriş ve "ayrı doz" onayı öbürüne gelir.
            assertEquals(204, send(a, "PUT", "pump-events", pump(at, 2)).statusCode());
            assertEquals(204, send(b, "PUT", ENTRY, "{\"type\":\"insulin\",\"effectiveAt\":\"" + at + "\",\"units\":3}").statusCode());
            var manual = day(a, at).events().stream().filter(e -> e.possibleDuplicateOf() != null).findFirst().orElseThrow();
            assertEquals(2.0, day(a, at).summary().total());
            assertEquals(204, send(b, "PUT", "insulin/" + manual.id() + "/separate-from/" + manual.possibleDuplicateOf(), null).statusCode());
            assertEquals(5.0, day(a, at).summary().total());
            assertEquals(204, send(b, "PUT", "pump-events", pump(at, 4)).statusCode());
            assertEquals(7.0, day(a, at).summary().total());

            assertEquals(204, send(b, "DELETE", "session", null).statusCode());
            assertEquals(401, send(a, "GET", "days/today", null).statusCode());
        }
        assertFalse(output.getAll().contains(CODE) || output.getAll().contains("Kurulum kodu:"), "Kod merkezi günlüğe yazılmamalı");
        // Yerel diske hiçbir şey yazılmaz.
        try (var files = Files.list(folder)) {
            assertEquals(0, files.count());
        }
    }

    /** Flyway'in kendisi bu durumda yarışır; tek denemede görülmeyebileceği için yinelenir. */
    @Test
    void copiesStartedTogetherSetUpEmptyDatabase() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var round = 0; round < 10; round++) {
                emptyDatabase();
                var together = new CyclicBarrier(4);
                Callable<Void> copy = () -> {
                    var flyway = Flyway.configure().dataSource(source).baselineOnMigrate(true).baselineVersion("0");
                    Database.blobType(source).customize(flyway);
                    together.await();
                    Database.oneCopyAtATime(source).migrate(flyway.load());
                    return null;
                };
                for (var result : pool.invokeAll(Collections.nCopies(4, copy))) result.get();
            }
        }
    }

    @Test
    void parallelWritesLoseNothing() throws Exception {
        var now = Instant.now().minusSeconds(4000);
        try (var a = start(); var b = start(); var pool = Executors.newFixedThreadPool(8)) {
            signUp(a);
            var work = new ArrayList<Callable<Integer>>();
            for (var i = 0; i < 40; i++) {
                var server = i % 2 == 0 ? a : b;
                var body = "{\"source\":\"A\",\"readings\":[{\"at\":\"" + CareRules.iso(now.plusSeconds(60L * i)) + "\",\"mgDl\":" + (100 + i) + "}]}";
                work.add(() -> send(server, "PUT", "glucose", body).statusCode());
            }
            for (var result : pool.invokeAll(work)) assertEquals(204, result.get());
            assertEquals(40, json.readTree(send(a, "GET", "reports/7", null).body()).get("sources").get(0).get("readings").asInt());
        }
    }

    @Test
    void copiesShareDocuments() throws Exception {
        var document = "health/documents/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";
        try (var a = start(); var b = start(); var pool = Executors.newFixedThreadPool(4)) {
            signUp(a);
            assertEquals(204, send(a, "PUT", document, "{\"type\":\"cozger\"}").statusCode());
            var work = IntStream.range(0, 12).<Callable<Integer>>mapToObj(i -> () -> send(i % 2 == 0 ? a : b, "PUT", document + "/files/" + new UUID(1, i),
                    "%PDF-1.7 belge", "application/pdf").statusCode()).toList();
            var answers = new ArrayList<Integer>();
            for (var result : pool.invokeAll(work)) answers.add(result.get());
            assertEquals(10, answers.stream().filter(s -> s == 204).count(), answers.toString());
            assertEquals(2, answers.stream().filter(s -> s == 409).count(), answers.toString());
            var file = document + "/files/" + new UUID(1, answers.indexOf(204));
            assertEquals("%PDF-1.7 belge", send(b, "GET", file, null).body());
            assertEquals(204, send(b, "DELETE", document, null).statusCode());
            assertEquals(404, send(a, "GET", file, null).statusCode());
        }
        assertEquals(0, database().sql("SELECT COUNT(*) FROM sealed_document").query(Integer.class).single());
    }

    @Test
    void copiesCountWrongPasswordsTogether() throws Exception {
        try (var a = start(); var b = start(); var pool = Executors.newFixedThreadPool(8)) {
            signUp(a);
            var work = IntStream.range(0, 12).<Callable<Integer>>mapToObj(i ->
                    () -> send(i % 2 == 0 ? a : b, "POST", "session", "{\"password\":\"yanlis\"}").statusCode()).toList();
            var answers = new ArrayList<Integer>();
            for (var result : pool.invokeAll(work)) answers.add(result.get());
            assertEquals(5, answers.stream().filter(s -> s == 403).count(), answers.toString());
            assertEquals(7, answers.stream().filter(s -> s == 429).count(), answers.toString());
            assertEquals(429, send(b, "POST", "session", "{\"password\":\"" + PASSWORD + "\"}").statusCode());
        }
    }

    @Test
    void onlyOneTakesTheTaskAcrossCopies() throws Exception {
        var task = "tasks/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6c";
        try (var a = start(); var b = start(); var pool = Executors.newFixedThreadPool(8)) {
            signUp(a);
            assertEquals(204, send(a, "PUT", task, "{\"kind\":\"insulin\",\"title\":\"Öğle\",\"audience\":[]}").statusCode());
            var work = IntStream.range(0, 12).<Callable<Integer>>mapToObj(i -> () -> send(i % 2 == 0 ? a : b, "PUT",
                    task + "/actions/" + java.util.UUID.randomUUID(), "{\"action\":\"take\",\"version\":1}").statusCode()).toList();
            var answers = new ArrayList<Integer>();
            for (var result : pool.invokeAll(work)) answers.add(result.get());
            assertEquals(1, answers.stream().filter(s -> s == 200).count(), answers.toString());
            assertEquals(11, answers.stream().filter(s -> s == 409).count(), answers.toString());
            // Kişi bir kopyada eklenir ve öbüründe katılır.
            var member = "members/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6d";
            assertEquals(204, send(a, "PUT", member, "{\"name\":\"Teyze\",\"role\":\"carer\",\"permissions\":[\"glucose\"],\"until\":\"" + CareRules.iso(Instant.now().plusSeconds(3600)) + "\"}").statusCode());
            var code = json.readTree(send(b, "POST", member + "/invite", null).body()).get("code").asString();
            assertTrue(send(b, "GET", "members/log", null).body().contains("davet edildi"));
            assertEquals(204, send(b, "POST", "join", "{\"code\":\"" + code + "\",\"password\":\"" + PASSWORD + "\"}").statusCode());
            assertEquals(403, send(a, "GET", "reports/7", null).statusCode());
            assertEquals(200, send(a, "GET", "days/today", null).statusCode());
        }
    }

    @Test
    void refusesUnsafeSetups() throws Exception {
        try (var server = start()) {
            var plain = HttpRequest.newBuilder(address(server, "session")).build();
            try (var client = client()) {
                assertEquals(403, client.send(plain, HttpResponse.BodyHandlers.ofString()).statusCode(), "HTTPS olmadan gelen istek");
            }
            assertTrue(send(server, "GET", "session", null).headers().allValues("Set-Cookie").stream().allMatch(c -> c.contains("Secure")));
        }
        // Boş veritabanında bile yanlış anahtarla devam edilmez.
        assertThrows(Exception.class, () -> start("--diary.key=" + "A".repeat(43) + "="));
        assertThrows(Exception.class, () -> start("--diary.key="));
        assertThrows(Exception.class, () -> start("--diary.setup-code=kisa"));
        start().close();
    }

    /** Aile dışındaki kişinin günlüğü: rızadan önce ve rıza geri alınınca kayıt ne alınır ne gösterilir. */
    @Test
    void takesNothingWithoutConsent() throws Exception {
        assertThrows(Exception.class, () -> start("--diary.consent=true"));
        var at = CareRules.iso(Instant.now().minusSeconds(3600));
        String[] settings = {"--diary.consent=true", "--diary.controller=Deneme Kişi, deneme@example.org", "--diary.place=Deneme"};
        try (var a = start(settings); var b = start(settings)) {
            signUp(a);
            var before = send(a, "PUT", ENTRY, meal(at, "Gizli mercimek"));
            assertEquals(403, before.statusCode());
            assertTrue(before.body().contains("aydınlatma"), before.body());
            assertEquals(403, send(a, "GET", "screen", null).statusCode());
            assertEquals(0, database().sql("SELECT COUNT(*) FROM sealed_entry").query(Integer.class).single());

            assertEquals(400, send(a, "PUT", "consent", "{\"version\":\"" + Consent.TEXTS + "\",\"health\":true,\"abroad\":false,\"entitled\":true}").statusCode());
            assertEquals(409, send(a, "PUT", "consent", "{\"version\":\"eski\",\"health\":true,\"abroad\":true,\"entitled\":true}").statusCode());
            assertEquals(204, send(a, "PUT", "consent", "{\"version\":\"" + Consent.TEXTS + "\",\"health\":true,\"abroad\":true,\"entitled\":true}").statusCode());
            assertTrue(json.readTree(send(b, "GET", "session", null).body()).get("consent").has("givenAt"));
            assertEquals(204, send(b, "PUT", ENTRY, meal(at, "Gizli mercimek")).statusCode());

            assertEquals(204, send(a, "DELETE", "consent", null).statusCode());
            assertEquals(403, send(b, "GET", "days/today", null).statusCode());
        }
    }

    private void signUp(ConfigurableApplicationContext server) throws Exception {
        send(server, "GET", "session", null);
        assertEquals(204, send(server, "POST", "account", "{\"setupCode\":\"" + CODE + "\",\"password\":\"" + PASSWORD + "\"}").statusCode());
    }

    private static String meal(String at, String name) {
        return "{\"type\":\"meal\",\"effectiveAt\":\"" + at + "\",\"mealName\":\"" + name + "\"}";
    }

    private static String pump(String at, int units) {
        var time = CareRules.instant(at);
        return """
                {"source":{"kind":"loop","name":"Nightscout"},"from":"%s","to":"%s","events":[
                {"id":"1","delivery":"bolus","at":"%s","deliveredUnits":%d}]}""".formatted(CareRules.iso(time.minusSeconds(60)), CareRules.iso(time.plusSeconds(60)), at, units);
    }

    private DayView day(ConfigurableApplicationContext server, String at) throws Exception {
        return json.readValue(send(server, "GET", "days/" + CareRules.day(at), null).body(), DayView.class);
    }

    private ConfigurableApplicationContext start(String... extra) {
        var args = new ArrayList<>(List.of("--spring.profiles.active=bulut", "--server.port=0", "--user.home=" + folder, "--DIARY_KEY=" + KEY,
                "--DIARY_SETUP_CODE=" + CODE, "--DATABASE_URL=" + DATABASE.getJdbcUrl(), "--DATABASE_USER=" + DATABASE.getUsername(),
                "--DATABASE_PASSWORD=" + DATABASE.getPassword(), "--DIARY_CONSENT=false"));
        args.addAll(List.of(extra));
        return new SpringApplicationBuilder(Application.class).run(args.toArray(String[]::new));
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
    }

    private static URI address(ConfigurableApplicationContext server, String path) {
        return URI.create("http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port") + "/api/v1/" + path);
    }

    /** Yük dengeleyici gibi davranır: HTTPS'i kendisi karşılamış, isteği HTTP ile iletmiştir. */
    private HttpResponse<String> send(ConfigurableApplicationContext server, String method, String path, String body) throws Exception {
        return send(server, method, path, body, "application/json");
    }

    private HttpResponse<String> send(ConfigurableApplicationContext server, String method, String path, String body, String type) throws Exception {
        var request = HttpRequest.newBuilder(address(server, path)).header("Content-Type", type).header("X-Forwarded-Proto", "https")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        synchronized (cookies) {
            if (!cookies.isEmpty()) request.header("Cookie", cookies.entrySet().stream().map(c -> c.getKey() + "=" + c.getValue()).collect(Collectors.joining("; ")));
            if (cookies.containsKey("XSRF-TOKEN")) request.header("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN"));
        }
        try (var client = client()) {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            synchronized (cookies) {
                for (var cookie : response.headers().allValues("Set-Cookie")) {
                    var pair = cookie.substring(0, cookie.indexOf(';')).split("=", 2);
                    if (!pair[1].isEmpty()) cookies.put(pair[0], pair[1]);
                }
            }
            return response;
        }
    }
}
