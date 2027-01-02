package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.bakimgunlugu.LoopModel.App;
import org.bakimgunlugu.LoopModel.Check;
import org.bakimgunlugu.LoopModel.LoopView;
import org.bakimgunlugu.LoopModel.Run;
import org.bakimgunlugu.LoopModel.Saved;
import org.bakimgunlugu.LoopModel.Step;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Loop/Trio kurulum yardımcısı. GitHub'ın yerinde, yanıtlarını taklit eden yerel bir sunucu durur. */
class LoopSetupTest {
    private static final Instant NOW = CareRules.instant("2026-12-28T12:00:00+03:00");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String COPY = "/repos/ayse-t1d/LoopWorkspace";

    @TempDir
    Path folder;

    private final Map<String, String> replies = new ConcurrentHashMap<>();
    private final List<String> credentials = new ArrayList<>();
    private volatile int status = 200;
    private HttpServer github;
    private LoopBuilds builds;

    @BeforeEach
    void start() throws IOException {
        github = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        github.createContext("/", exchange -> {
            if (exchange.getRequestHeaders().containsKey("Authorization")) credentials.add("Authorization");
            var reply = replies.get(exchange.getRequestURI().getPath());
            var body = (reply == null ? "{}" : reply).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status != 200 ? status : reply == null ? 404 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        github.start();
        builds = new LoopBuilds(JSON, "http://127.0.0.1:" + github.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        github.stop(0);
        Texts.clear();
    }

    private void copyOf(String official) {
        replies.put(COPY, "{\"fork\":true,\"parent\":{\"full_name\":\"" + official + "\"},\"source\":{\"full_name\":\"" + official + "\"}}");
    }

    private static String run(int id, String name, String conclusion) {
        return "{\"id\":%d,\"name\":\"%s\",\"status\":\"%s\",\"conclusion\":%s}".formatted(id, name, conclusion == null ? "in_progress" : "completed", conclusion == null ? "null" : "\"" + conclusion + "\"");
    }

    private void runs(String... runs) {
        replies.put(COPY + "/actions/runs", "{\"workflow_runs\":[" + String.join(",", runs) + "]}");
    }

    private void job(int run, String conclusion, String from, String to, String steps) {
        replies.put(COPY + "/actions/runs/" + run + "/jobs", "{\"jobs\":[{\"conclusion\":\"%s\",\"started_at\":\"%s\",\"completed_at\":\"%s\",\"steps\":[%s]}]}".formatted(conclusion, from, to, steps));
    }

    private Check check() {
        return builds.check(App.loop, "ayse-t1d", NOW);
    }

    @Test
    void readsPublicRunsWithoutCredentials() {
        copyOf("LoopKit/LoopWorkspace");
        runs(run(3, "4. Build Loop", "success"), run(2, "2. Add Identifiers", "success"), run(1, "1. Validate Secrets", "success"));
        job(3, "success", "2026-12-20T08:00:00Z", "2026-12-20T08:25:00Z", "{}");
        assertEquals(new Check("2026-12-28T12:00:00+03:00", "ok", Run.ok, Run.ok, Run.ok, "2026-12-20T11:25:00+03:00"), check());
        assertEquals(List.of(), credentials);
    }

    /** Derlenecek bir şey bulamayan zamanlanmış çalışma da yeşildir; 90 gün ondan başlamaz. */
    @Test
    void greenRunThatBuiltNothingDoesNotRestartTheNinetyDays() {
        copyOf("LoopKit/LoopWorkspace");
        runs(run(9, "4. Build Loop", "success"), run(3, "4. Build Loop", "success"));
        job(9, "success", "2026-12-27T07:33:00Z", "2026-12-27T07:33:40Z", "{}");
        job(3, "success", "2026-12-01T08:00:00Z", "2026-12-01T08:25:00Z", "{}");
        assertEquals("2026-12-01T11:25:00+03:00", check().builtAt());
    }

    @Test
    void jobWithoutStepsMeansThereWasNoMac() {
        copyOf("LoopKit/LoopWorkspace");
        runs(run(4, "4. Build Loop", "failure"));
        job(4, "failure", "2026-12-27T07:33:00Z", "2026-12-27T07:48:00Z", "");
        assertEquals(Run.noMac, check().build());
        job(4, "failure", "2026-12-27T07:33:00Z", "2026-12-27T07:48:00Z", "{}");
        assertEquals(Run.failed, check().build());
    }

    @Test
    void cancelledRunIsNotAResult() {
        copyOf("LoopKit/LoopWorkspace");
        runs(run(5, "1. Validate Secrets", "cancelled"), run(4, "1. Validate Secrets", "success"), run(6, "2. Add Identifiers", null));
        assertEquals(List.of(Run.ok, Run.running, Run.none), List.of(check().validate(), check().identifiers(), check().build()));
    }

    @Test
    void missingAndUnofficialCopies() {
        assertEquals("missing", check().fork());
        copyOf("someone/LoopWorkspace");
        assertEquals("other", check().fork());
    }

    private static Saved saved(List<String> done, LocalDate builtOn, Check check) {
        return new Saved(App.loop, "ayse-t1d", done, "2026-12-01T10:00:00+03:00", builtOn, check);
    }

    private static Map<String, Step> steps(Saved saved) {
        return LoopSetup.view(saved, NOW).steps().stream().collect(Collectors.toMap(Step::code, s -> s));
    }

    private static Check result(Run validate, Run build, String builtAt) {
        return new Check("2026-12-28T12:00:00+03:00", "ok", validate, Run.none, build, builtAt);
    }

    /** Derleme yeşilse öncesi de olmuştur; telefona kurmak ve ayarlar kişinin işaretidir. */
    @Test
    void finishedBuildProvesTheStepsBeforeItOnly() {
        var steps = steps(saved(List.of("team", "devices"), null, result(Run.none, Run.ok, "2026-12-20T11:25:00+03:00")));
        for (var code : LoopGuide.BEFORE_BUILD) assertEquals("done github", steps.get(code).status() + " " + steps.get(code).by(), code);
        assertEquals("done self", steps.get("team").status() + " " + steps.get("team").by());
        assertEquals("next", steps.get("testflight").status());
        assertEquals("open", steps.get("install").status());
    }

    /** Kişi tamamladım dese de son çalışma başarısızsa adım bitmiş görünmez. */
    @Test
    void failedRunOverridesTheMark() {
        var step = steps(saved(List.of("validate"), null, result(Run.failed, Run.none, null))).get("validate");
        assertEquals("failed", step.status());
        assertNull(step.by());
        assertNull(steps(saved(List.of("validate"), null, result(Run.failed, Run.ok, "2026-12-20T11:25:00+03:00"))).get("validate").message());
        assertTrue(steps(saved(List.of(), null, result(Run.ok, Run.noMac, null))).get("build").message().contains("değiştirmeden"));
    }

    private static String build(LocalDate own, String read) {
        var build = LoopSetup.view(saved(List.of(), own, read == null ? null : result(Run.ok, Run.ok, read)), NOW).build();
        return build == null ? null : build.builtOn() + " " + build.expiresOn() + " " + build.daysLeft() + " " + build.status() + " " + build.by();
    }

    @Test
    void buildExpiresNinetyDaysAfterTheLatestKnownBuild() {
        assertNull(build(null, null));
        assertEquals("2026-12-20 2027-03-20 82 ok github", build(LocalDate.parse("2026-12-01"), "2026-12-20T11:25:00+03:00"));
        assertEquals("2026-10-29 2027-01-27 30 soon self", build(LocalDate.parse("2026-10-29"), null));
        assertEquals("2026-10-06 2027-01-04 7 urgent self", build(LocalDate.parse("2026-10-06"), "2026-09-01T11:25:00+03:00"));
        assertEquals("2026-09-29 2026-12-28 0 expired self", build(LocalDate.parse("2026-09-29"), null));
    }

    private static boolean has(JsonNode list, String field, String text) {
        for (var item : list) if (item.path(field).asString("").contains(text)) return true;
        return false;
    }

    private String input(String github, String builtOn) {
        return "{\"app\":\"loop\",\"github\":" + (github == null ? "null" : "\"" + github + "\"") + ",\"done\":[\"team\"],\"accepted\":true,\"builtOn\":" + (builtOn == null ? "null" : "\"" + builtOn + "\"") + "}";
    }

    @Test
    void ownerSavesChecksAndIsRemindedButOthersSeeNothing() {
        try (var server = new PersonalServer(folder, "--loop.github-url=http://127.0.0.1:" + github.getAddress().getPort())) {
            var owner = server.owner();
            assertFalse(owner.get("loop-setup").path("accepted").asBoolean());
            assertTrue(owner.get("loop-setup").path("steps").isEmpty());
            assertEquals(400, owner.send("PUT", "loop-setup", "{\"app\":\"loop\",\"accepted\":false}").status());
            assertEquals(400, owner.status("POST", "loop-setup/check"));
            var built = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofDays(70));
            owner.ok("PUT", "loop-setup", input("ayse-t1d", null));
            copyOf("LoopKit/LoopWorkspace");
            runs(run(3, "4. Build Loop", "success"));
            job(3, "success", built.minus(Duration.ofMinutes(20)).toString(), built.toString(), "{}");
            var view = owner.ok("POST", "loop-setup/check", null).json();
            assertEquals("soon", view.path("build").path("status").asString());
            assertEquals(429, owner.send("POST", "loop-setup/check", null).status());
            var care = owner.get("care");
            assertTrue(has(care.path("todos"), "text", "Loop derlemesinin süresi"), care.toString());
            assertTrue(has(care.path("reminders"), "id", "loop-7"));
            // Başka hesaba geçince eski sonuç kalmaz.
            owner.ok("PUT", "loop-setup", input("baska-hesap", null));
            assertTrue(owner.get("loop-setup").path("build").isMissingNode());
            owner.ok("DELETE", "loop-setup", null);
            assertFalse(owner.get("loop-setup").path("accepted").asBoolean());
            assertEquals(401, server.phone().status("GET", "loop-setup"));
        }
    }

    /** Kişinin yanlış kutuya yapıştırdığı gizli değer saklanmaz ve yanıtta geri yazılmaz. */
    @Test
    void secretsAreRefusedAsAccountName() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            for (var wrong : List.of("ghp_abcdefghijklmnopqrstuvwxyz0123456789", "69a6de70-03db-47e3-e053-5b8c7c11a4d1", "ayse@example.com", "../x", "-ayse", "ayse--t1d")) {
                var answer = owner.send("PUT", "loop-setup", input(wrong, null));
                assertEquals(400, answer.status(), wrong);
                assertFalse(answer.text().contains(wrong), answer.text());
            }
            assertEquals(400, owner.send("PUT", "loop-setup", input(null, LocalDate.now().plusDays(2).toString())).status());
            owner.ok("PUT", "loop-setup", input(null, LocalDate.now().minusDays(1).toString()));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 429, 500})
    void gitHubErrorIsToldAndChangesNothing(int error) {
        try (var server = new PersonalServer(folder, "--loop.github-url=http://127.0.0.1:" + github.getAddress().getPort())) {
            var owner = server.owner();
            owner.ok("PUT", "loop-setup", input("ayse-t1d", null));
            status = error;
            assertEquals(503, owner.send("POST", "loop-setup/check", null).status());
            assertTrue(owner.get("loop-setup").path("checkedAt").isMissingNode());
        }
    }

    private static String text(App app, String language) {
        Texts.use(language);
        return JSON.writeValueAsString(LoopSetup.view(new Saved(app, null, List.of(), "2026-12-01T10:00:00+03:00", null, null), NOW));
    }

    /** Tedavi ayarı değeri yazılmaz; yalnız resmî ve bilinen adreslere bağlanır. */
    @ParameterizedTest
    @EnumSource(App.class)
    void guideHasNoTherapyValuesAndOnlyOfficialLinks(App app) {
        var text = text(app, "tr");
        assertFalse(Pattern.compile("\\d\\s*(ünite|mg/dL|mmol|gram)").matcher(text).find(), text);
        var view = LoopSetup.view(new Saved(app, null, List.of(), "2026-12-01T10:00:00+03:00", null, null), NOW);
        assertEquals(LoopGuide.CODES, view.steps().stream().map(Step::code).toList());
        for (var step : view.steps()) {
            assertFalse(step.links().isEmpty(), step.code());
            for (var link : step.links()) {
                assertTrue(link.url().matches("https://(loopkit\\.github\\.io/loopdocs/|triodocs\\.org/|github\\.com/(signup$|LoopKit/|nightscout/Trio)).*"), link.url());
            }
        }
        var english = text(app, "en");
        assertFalse(Pattern.compile("[çğışÇĞİŞ]").matcher(english).find(), english);
    }

    /** İstemci testlerinin okuduğu örnek; metin değişince -Dloop.write=true ile yenilenir. */
    @Test
    void clientExampleIsCurrent() throws IOException {
        LoopView view = LoopSetup.view(saved(List.of("team", "devices", "apple", "secrets"), null,
                new Check("2026-12-28T12:00:00+03:00", "ok", Run.ok, Run.ok, Run.noMac, "2026-10-10T11:25:00+03:00")), NOW);
        var file = Path.of("../contract/expected/loop-setup.json");
        var text = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(view) + "\n";
        if (Boolean.getBoolean("loop.write")) Files.writeString(file, text);
        assertEquals(JSON.readTree(Files.readString(file)), JSON.readTree(text));
    }
}
