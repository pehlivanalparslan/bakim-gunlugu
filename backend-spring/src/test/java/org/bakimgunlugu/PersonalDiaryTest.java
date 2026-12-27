package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.DayView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** Kişisel kip: giriş, gerçek saat, şifreli saklama. */
@ExtendWith(OutputCaptureExtension.class)
class PersonalDiaryTest {
    private static final String PASSWORD = "uzun bir deneme sifresi";
    private static final String ENTRY = "entries/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";

    @TempDir
    Path folder;

    @Test
    void nothingIsReachableBeforeSignIn(CapturedOutput output) throws Exception {
        try (var server = start(); var browser = new Browser(server)) {
            assertEquals("{\"personal\":true,\"accountExists\":false,\"signedIn\":false}", browser.send("GET", "session", null).body());
            assertEquals(403, browser.send("POST", "account", "{\"setupCode\":\"YANLIS\",\"password\":\"" + PASSWORD + "\"}").statusCode());
            assertEquals(400, browser.send("POST", "account", "{\"setupCode\":\"" + code(output) + "\",\"password\":\"kisa\"}").statusCode());
            for (var path : new String[] {"GET days/today", "PUT " + ENTRY, "DELETE " + ENTRY, "PUT insulin/a/separate-from/b", "PUT pump-events"}) {
                var parts = path.split(" ");
                assertEquals(401, browser.send(parts[0], parts[1], "GET".equals(parts[0]) ? null : "{}").statusCode(), path);
            }
            assertEquals(204, browser.send("POST", "account", account(output)).statusCode());
            assertEquals(200, browser.send("GET", "days/today", null).statusCode());
            assertEquals(409, browser.send("POST", "account", account(output)).statusCode());
            assertEquals(204, browser.send("DELETE", "session", null).statusCode());
            assertEquals(401, browser.send("GET", "days/today", null).statusCode());
        }
    }

    /** Tarayıcı not ve malzemenin zamanını kendisi, milisaniyesiyle yazar; saati sunucununkinden biraz ileri de olabilir. */
    @Test
    void careRecordMadeRightNowIsNotInTheFuture() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var note = "care/records/1c0f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a61";
            var supply = "care/records/1c0f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a62";
            // Saniyenin sonu: sunucu saatini saniyeye kırpınca bu an ileride görünür.
            var lateInSecond = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusMillis(999);
            owner.ok("PUT", note, "{\"kind\":\"note\",\"at\":\"" + lateInSecond + "\",\"text\":\"Deneme\"}");
            owner.ok("PUT", supply, "{\"kind\":\"supply\",\"at\":\"" + Instant.now().plusSeconds(20) + "\",\"name\":\"Sensör\",\"count\":2,\"place\":\"home\"}");
            var view = owner.get("care");
            assertEquals(2, view.path("records").size());
            for (var record : view.path("records")) {
                assertFalse(CareRules.instant(record.path("at").asString()).isAfter(CareRules.instant(view.path("now").asString())), record.toString());
            }
            assertEquals(400, owner.send("PUT", note, "{\"kind\":\"note\",\"at\":\"" + Instant.now().plusSeconds(3600) + "\",\"text\":\"Yarın\"}").status());
        }
    }

    /** Kaynağın adı kaydın kimliğine girer: onay veren kişinin dili değişince doz toplamdan düşmez, ad herkese kendi dilinde yazılır. */
    @Test
    void separateDoseStaysCountedWhateverTheLanguage() {
        var first = "0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a61";
        var second = "0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a62";
        var dose = "{\"type\":\"insulin\",\"effectiveAt\":\"" + CareRules.iso(Instant.now().minusSeconds(1)) + "\",\"units\":2}";
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            owner.language = "en";
            owner.ok("PUT", "entries/" + first, dose);
            owner.ok("PUT", "entries/" + second, dose);
            var copy = owner.get("days/today").path("events").valueStream().filter(e -> e.has("possibleDuplicateOf")).findFirst().orElseThrow();
            owner.ok("PUT", "insulin/" + copy.path("id").asString() + "/separate-from/" + copy.path("possibleDuplicateOf").asString(), null);
            assertEquals("Entered by hand", owner.get("days/today").path("events").get(0).path("source").path("name").asString());
            owner.language = "tr";
            assertEquals("Elle giriş", owner.get("days/today").path("events").get(0).path("source").path("name").asString());
        }
        try (var server = new PersonalServer(folder)) {
            var owner = server.phone();
            owner.ok("POST", "session", "{\"password\":\"" + PersonalServer.PASSWORD + "\"}");
            for (var event : owner.get("days/today").path("events")) assertEquals(2.0, event.path("countedUnits").asDouble(0), event.toString());
        }
    }

    @Test
    void keepsRealEntriesSealedAndSurvivesRestart(CapturedOutput output) throws Exception {
        var now = CareRules.iso(Instant.now().minusSeconds(60));
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "account", account(output));
            var empty = browser.today();
            assertEquals(0, empty.events().size(), "Örnek veri kişisel günlüğe karışmamalı");
            assertTrue(Math.abs(CareRules.instant(empty.now()).getEpochSecond() - Instant.now().getEpochSecond()) < 60);
            assertEquals(204, browser.send("PUT", ENTRY, "{\"type\":\"meal\",\"effectiveAt\":\"" + now + "\",\"mealName\":\"Gizli mercimek\",\"carbsG\":12.5}").statusCode());
            var future = CareRules.iso(Instant.now().plusSeconds(3600));
            assertEquals(400, browser.send("PUT", ENTRY, "{\"type\":\"meal\",\"effectiveAt\":\"" + future + "\",\"mealName\":\"Yarın\"}").statusCode());
        }
        try (Stream<Path> files = Files.walk(folder)) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                var text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
                assertFalse(text.contains("mercimek") || text.contains("effectiveAt") || text.contains(PASSWORD), file.toString());
                if (file.toString().endsWith(".db") || file.toString().endsWith(".key")) {
                    assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
                }
            }
        }
        try (var server = start(); var browser = new Browser(server)) {
            assertEquals(403, browser.send("POST", "session", "{\"password\":\"yanlis sifre 123\"}").statusCode());
            assertEquals(204, browser.send("POST", "session", "{\"password\":\"" + PASSWORD + "\"}").statusCode());
            assertEquals("Gizli mercimek", JsonMapper.builder().build()
                    .readValue(browser.send("GET", "days/" + CareRules.day(now), null).body(), DayView.class).events().getFirst().name());
        }
        // Şifre sıfırlanınca eski şifre geçmez, kayıtlar kalır.
        try (var server = start("--diary.reset-password=true"); var browser = new Browser(server)) {
            assertEquals(403, browser.send("POST", "session", "{\"password\":\"" + PASSWORD + "\"}").statusCode());
            assertEquals(204, browser.send("POST", "account", account(output)).statusCode());
            assertTrue(browser.send("GET", "days/" + CareRules.day(now), null).body().contains("Gizli mercimek"));
        }
        // Anahtar kaybolursa yeni anahtar üretilip kayıtlar sessizce kaybedilmez.
        var key = folder.resolve("anahtar/gunluk.key");
        var saved = Files.readString(key);
        Files.delete(key);
        assertThrows(Exception.class, this::start);
        assertFalse(Files.exists(key));
        Files.writeString(key, "A".repeat(43) + "=");
        assertThrows(Exception.class, this::start);
        Files.writeString(key, saved);
        start().close();
    }

    @Test
    void keepsGlucoseSealedAndReportsIt(CapturedOutput output) throws Exception {
        var time = Instant.now().minusSeconds(600);
        // İki ölçüm aynı günde kalmalı; gece yarısından hemen sonra ilki düne, ikincisi bugüne düşerdi.
        if (!CareRules.day(CareRules.iso(time)).equals(CareRules.day(CareRules.iso(time.plusSeconds(300))))) time = time.minusSeconds(600);
        var now = CareRules.iso(time);
        var body = "{\"source\":\"Gizli kaynak\",\"readings\":[{\"at\":\"" + now + "\",\"mgDl\":123}]}";
        try (var server = start(); var browser = new Browser(server)) {
            for (var request : new String[] {"PUT glucose", "DELETE glucose?source=x", "PUT target", "GET reports/7", "GET dose-settings", "PUT dose-settings", "POST now"}) {
                var parts = request.split(" ");
                assertEquals(401, browser.send(parts[0], parts[1], "GET".equals(parts[0]) || "DELETE".equals(parts[0]) ? null : "{}").statusCode(), request);
            }
            browser.send("POST", "account", account(output));
            assertEquals(204, browser.send("PUT", "glucose", body).statusCode());
            // Yinelenen gönderim ikinci ölçüm oluşturmaz, sonraki gönderim eskisini silmez.
            assertEquals(204, browser.send("PUT", "glucose", body).statusCode());
            assertEquals(204, browser.send("PUT", "glucose", body.replace(now, CareRules.iso(time.plusSeconds(300))).replace("123", "130")).statusCode());
            // Belirlenmemiş aralık, genel aralıkla doldurulmaz; istemci onu kişisel hedef sanırdı.
            assertFalse(browser.send("GET", "days/today", null).body().contains("\"target\""));
            assertEquals(204, browser.send("PUT", "target", "{\"lowMgDl\":80,\"highMgDl\":125,\"goalPercent\":60}").statusCode());
            assertEquals(400, browser.send("PUT", "target", "{\"lowMgDl\":80,\"highMgDl\":300,\"goalPercent\":60}").statusCode());
            for (var bad : new String[] {"{}", "{\"source\":\"A\",\"readings\":[]}", body.replace("123", "12"), body.replace("123", "12.5"), body.replace("123", "null"),
                    body.replace(now, CareRules.iso(time.plusSeconds(7200)))}) {
                assertEquals(400, browser.send("PUT", "glucose", bad).statusCode(), bad);
            }
        }
        var text = new String(Files.readAllBytes(folder.resolve("alt/kisisel.db")), StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("Gizli kaynak") || text.contains("lowMgDl"));
        // Dosyada tabloların kurulduğu gün yazar; ölçümün günü ise satırından okunamamalı.
        var rows = JdbcClient.create(Database.dataSource(folder.resolve("alt/kisisel.db"))).sql("SELECT id, payload FROM sealed_glucose_day")
                .query((row, n) -> row.getString("id") + new String(row.getBytes("payload"), StandardCharsets.ISO_8859_1)).list();
        assertEquals(1, rows.size());
        assertFalse(rows.getFirst().contains(CareRules.day(now).toString()));
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "session", "{\"password\":\"" + PASSWORD + "\"}");
            var json = JsonMapper.builder().build();
            var report = json.readTree(browser.send("GET", "reports/7", null).body());
            assertEquals(2, report.get("sources").get(0).get("readings").asInt());
            assertEquals(125, report.get("target").get("highMgDl").asInt());
            assertEquals(400, browser.send("GET", "reports/8", null).statusCode());
            var view = json.readValue(browser.send("GET", "days/" + CareRules.day(now), null).body(), DayView.class);
            assertEquals(123, view.events().getFirst().value());
            assertEquals(new Target(80, 125, 60), view.target());
            assertEquals(204, browser.send("DELETE", "glucose?source=Gizli%20kaynak", null).statusCode());
            assertEquals(0, json.readTree(browser.send("GET", "reports/7", null).body()).get("sources").size());
        }
    }

    @Test
    void keepsPumpEventsSealed(CapturedOutput output) throws Exception {
        var now = Instant.now();
        var at = CareRules.iso(now.minusSeconds(3600));
        var body = """
                {"source":{"kind":"loop","name":"Nightscout"},"from":"%s","to":"%s","events":[
                {"id":"gizli/1","delivery":"bolus","at":"%s","requestedUnits":5,"deliveredUnits":1.8}]}"""
                .formatted(CareRules.iso(now.minusSeconds(7200)), CareRules.iso(now), at);
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "account", account(output));
            assertEquals(204, browser.send("PUT", "pump-events", body).statusCode());
            assertEquals(204, browser.send("PUT", "pump-events", body).statusCode());
            assertEquals(400, browser.send("PUT", "pump-events", body.replace("loop", "manual")).statusCode());
        }
        try (Stream<Path> files = Files.walk(folder)) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                var text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
                assertFalse(text.contains("gizli") || text.contains("Nightscout"), file.toString());
            }
        }
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "session", "{\"password\":\"" + PASSWORD + "\"}");
            var day = JsonMapper.builder().build().readValue(browser.send("GET", "days/" + CareRules.day(at), null).body(), DayView.class);
            assertEquals(1, day.events().size());
            assertEquals("partial", day.events().getFirst().status());
            assertEquals(1.8, day.summary().bolus());
        }
        // Yalnız pompa kaydı varken de kaybolan anahtarın yerine yenisi üretilmez.
        Files.delete(folder.resolve("anahtar/gunluk.key"));
        assertThrows(Exception.class, this::start);
    }

    @Test
    void importsHealthDataOncePerDayAndSource(CapturedOutput output) throws Exception {
        var today = Instant.now().atOffset(CareRules.TURKEY).toLocalDate();
        var steps = "{\"source\":\"Gizli telefon\",\"measures\":[{\"type\":\"steps\",\"day\":\"" + today + "\",\"value\":4000}]}";
        try (var server = start(); var browser = new Browser(server)) {
            for (var path : new String[] {"GET health", "PUT health/imports", "GET health/documents/" + java.util.UUID.randomUUID() + "/files/" + java.util.UUID.randomUUID()}) {
                var parts = path.split(" ");
                assertEquals(401, browser.send(parts[0], parts[1], "GET".equals(parts[0]) ? null : "{}").statusCode(), path);
            }
            browser.send("POST", "account", account(output));
            assertEquals(204, browser.send("PUT", "health/imports", steps).statusCode());
            assertEquals(204, browser.send("PUT", "health/imports", steps.replace("4000", "9000")).statusCode());
            assertEquals(400, browser.send("PUT", "health/imports", steps.replace("steps", "tsh")).statusCode());
        }
        assertFalse(new String(Files.readAllBytes(folder.resolve("alt/kisisel.db")), StandardCharsets.ISO_8859_1).contains("Gizli telefon"));
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "session", "{\"password\":\"" + PASSWORD + "\"}");
            var json = JsonMapper.builder().build();
            var view = json.readTree(browser.send("GET", "health", null).body());
            assertEquals(1, view.get("series").size());
            assertEquals(1, view.get("series").get(0).get("values").size());
            assertEquals(9000, view.get("series").get(0).get("values").get(0).get("value").asInt());
            assertEquals("Gizli telefon", view.get("sources").get(0).asString());
            assertEquals(204, browser.send("DELETE", "health/imports?source=Gizli%20telefon", null).statusCode());
            assertEquals(0, json.readTree(browser.send("GET", "health", null).body()).get("series").size());
        }
    }

    @Test
    void doseUsesOnlySavedSettingsAndLeavesNoRecord(CapturedOutput output) throws Exception {
        var time = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS);
        var glucose = "{\"source\":\"A\",\"readings\":[{\"at\":\"" + CareRules.iso(time) + "\",\"mgDl\":100}]}";
        var settings = "{\"periods\":[{\"from\":\"00:00\",\"gramsPerUnit\":10,\"mgDlPerUnit\":50}],\"targetMgDl\":100,\"actionHours\":5,"
                + "\"stepUnits\":0.5,\"maxUnits\":10,\"automatic\":false}";
        var question = "{\"carbsG\":60,\"dosesComplete\":true}";
        var json = JsonMapper.builder().build();
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "account", account(output));
            browser.send("PUT", "glucose", glucose);
            assertEquals(204, browser.send("GET", "dose-settings", null).statusCode());
            assertFalse(json.readTree(browser.send("POST", "now", question).body()).has("dose"), "Ayar yokken rakam verilmez");
            for (var bad : new String[] {"{}", settings.replace("\"actionHours\":5", "\"actionHours\":2"), settings.replace(",\"automatic\":false", "")}) {
                assertEquals(400, browser.send("PUT", "dose-settings", bad).statusCode(), bad);
            }
            assertEquals(204, browser.send("PUT", "dose-settings", settings).statusCode());
            assertEquals(400, browser.send("POST", "now", "{\"carbsG\":-5}").statusCode());
        }
        assertFalse(new String(Files.readAllBytes(folder.resolve("alt/kisisel.db")), StandardCharsets.ISO_8859_1).contains("gramsPerUnit"));
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "session", "{\"password\":\"" + PASSWORD + "\"}");
            assertEquals(10, json.readTree(browser.send("GET", "dose-settings", null).body()).get("maxUnits").asInt());
            assertEquals(6, json.readTree(browser.send("POST", "now", question).body()).get("dose").get("units").asDouble());
            assertEquals(204, browser.send("PUT", "care/records/" + java.util.UUID.randomUUID(),
                    "{\"kind\":\"ketone\",\"at\":\"" + CareRules.iso(time) + "\",\"ketoneMmolL\":0.9}").statusCode());
            assertFalse(json.readTree(browser.send("POST", "now", question).body()).has("dose"), "Bakım'daki keton ölçümü hesabı durdurur");
            var view = json.readValue(browser.send("GET", "days/" + CareRules.day(CareRules.iso(time)), null).body(), DayView.class);
            assertTrue(view.events().stream().noneMatch(e -> "insulin".equals(e.type())), "Hesap kayıt oluşturmaz");
        }
    }

    /** Tahmine bakmak ayarı değiştirmez; seçilen değer uygulanır, önceki değer geri alınır. */
    @Test
    void ratiosChangeOnlyWhenAppliedAndCanBeRestored(CapturedOutput output) throws Exception {
        var settings = "{\"periods\":[{\"from\":\"00:00\",\"gramsPerUnit\":12,\"mgDlPerUnit\":50}],\"targetMgDl\":100,\"actionHours\":6,"
                + "\"stepUnits\":0.5,\"maxUnits\":10,\"automatic\":false}";
        var json = JsonMapper.builder().build();
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "account", account(output));
            browser.send("PUT", "dose-settings", settings);
            var today = Instant.now().atOffset(CareRules.TURKEY).toLocalDate();
            for (var day = 1; day <= 5; day++) {
                var at = today.minusDays(day).atTime(12, 0).toInstant(CareRules.TURKEY);
                var readings = java.util.stream.IntStream.rangeClosed(0, 50).mapToObj(i -> "{\"at\":\"" + CareRules.iso(at.plusSeconds(i * 300L)) + "\",\"mgDl\":" + (120 + i) + "}")
                        .collect(java.util.stream.Collectors.joining(","));
                assertEquals(204, browser.send("PUT", "glucose", "{\"source\":\"A\",\"readings\":[" + readings + "]}").statusCode());
                browser.send("PUT", "entries/" + java.util.UUID.randomUUID(), "{\"type\":\"meal\",\"effectiveAt\":\"" + CareRules.iso(at) + "\",\"mealName\":\"Deneme\",\"carbsG\":48}");
                browser.send("PUT", "entries/" + java.util.UUID.randomUUID(), "{\"type\":\"insulin\",\"effectiveAt\":\"" + CareRules.iso(at) + "\",\"units\":4}");
            }
            var estimate = json.readTree(browser.send("GET", "dose-estimate", null).body());
            var row = estimate.get("rows").valueStream().filter(r -> r.get("id").asString().equals("carbs-11:00")).findFirst().orElseThrow();
            assertEquals(11, row.get("offer").asDouble(), row.toString());
            assertEquals(5, row.get("records").size());
            assertEquals(1, json.readTree(browser.send("GET", "dose-settings", null).body()).get("periods").size(), "Bakmak ayarı değiştirmez");

            var change = "{\"changes\":[{\"id\":\"carbs-11:00\",\"from\":12,\"to\":11}]}";
            assertEquals(200, browser.send("PUT", "dose-estimate/applied", change).statusCode());
            assertEquals(11, json.readTree(browser.send("GET", "dose-settings", null).body()).get("periods").get(2).get("gramsPerUnit").asDouble());
            assertEquals(409, browser.send("PUT", "dose-estimate/applied", change).statusCode(), "Aynı değişiklik ikinci kez uygulanmaz");
            assertEquals(12, json.readTree(browser.send("GET", "dose-estimate", null).body()).at("/previous/periods/0/gramsPerUnit").asDouble());

            assertEquals(200, browser.send("DELETE", "dose-estimate/applied", null).statusCode());
            var restored = json.readTree(browser.send("GET", "dose-settings", null).body());
            assertEquals(1, restored.get("periods").size());
            assertEquals(12, restored.get("periods").get(0).get("gramsPerUnit").asDouble());
        }
    }

    @Test
    void slowsGuessingAndRejectsForgedRequests(CapturedOutput output) throws Exception {
        try (var server = start(); var browser = new Browser(server)) {
            browser.send("POST", "account", account(output));
            // CSRF belirteci olmayan yazma isteği oturum açıkken de geçmez.
            assertEquals(403, browser.sendWithoutToken("DELETE", ENTRY).statusCode());
            var statuses = Stream.generate(() -> "{\"password\":\"yanlis\"}").limit(5)
                    .map(body -> browser.send("POST", "session", body).statusCode()).toList();
            assertEquals(Arrays.asList(403, 403, 403, 403, 403), statuses);
            assertEquals(429, browser.send("POST", "session", "{\"password\":\"" + PASSWORD + "\"}").statusCode());
        }
    }

    @Test
    void communityLinkIsShownOnlyWhenItsAddressIsSet() throws Exception {
        try (var server = start("--community.url=http://127.0.0.1:8090"); var browser = new Browser(server)) {
            assertEquals("{\"personal\":true,\"accountExists\":false,\"signedIn\":false,\"communityUrl\":\"http://127.0.0.1:8090\"}",
                    browser.send("GET", "session", null).body());
        }
        assertThrows(Exception.class, () -> start("--community.url=javascript:alert(1)"));
    }

    @Test
    void refusesPlainHttpOnNetwork() {
        assertThrows(Exception.class, () -> start("--server.address=0.0.0.0"));
    }

    private ConfigurableApplicationContext start(String... extra) {
        var args = Stream.concat(Stream.of("--server.port=0", "--spring.profiles.active=kisisel",
                "--separate-doses.file=" + folder.resolve("onay.json"), "--diary.database=" + folder.resolve("alt/kisisel.db"),
                "--diary.key-file=" + folder.resolve("anahtar/gunluk.key")), Stream.of(extra));
        return new SpringApplicationBuilder(Application.class).run(args.toArray(String[]::new));
    }

    private static String code(CapturedOutput output) {
        var text = output.getAll();
        var start = text.lastIndexOf("Kurulum kodu: ") + "Kurulum kodu: ".length();
        return text.substring(start, start + 10);
    }

    private static String account(CapturedOutput output) {
        return "{\"setupCode\":\"" + code(output) + "\",\"password\":\"" + PASSWORD + "\"}";
    }

    /** Çerezleri ve CSRF belirtecini tarayıcıdaki gibi taşır. */
    private static class Browser implements AutoCloseable {
        private final CookieManager cookies = new CookieManager();
        private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).cookieHandler(cookies).build();
        private final String base;

        Browser(ConfigurableApplicationContext server) {
            base = "http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port") + "/api/v1/";
            send("GET", "session", null);
        }

        DayView today() {
            return JsonMapper.builder().build().readValue(send("GET", "days/today", null).body(), DayView.class);
        }

        HttpResponse<String> send(String method, String path, String body) {
            var token = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN")).findFirst();
            var request = request(method, path, body);
            token.ifPresent(t -> request.header("X-XSRF-TOKEN", t.getValue()));
            return send(request);
        }

        HttpResponse<String> sendWithoutToken(String method, String path) {
            return send(request(method, path, null));
        }

        private HttpRequest.Builder request(String method, String path, String body) {
            return HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        }

        private HttpResponse<String> send(HttpRequest.Builder request) {
            try {
                return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void close() {
            client.close();
        }
    }
}
