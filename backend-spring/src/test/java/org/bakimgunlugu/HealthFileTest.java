package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.bakimgunlugu.CareModel.Todo;
import org.bakimgunlugu.HealthModel.Document;
import org.bakimgunlugu.HealthModel.HealthView;
import org.bakimgunlugu.HealthModel.Measure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** Tıbbi belgeler ve sağlık verileri: süre ve ortalama hesapları, saklama, dosya denetimi. */
class HealthFileTest {
    private static final LocalDate TODAY = LocalDate.parse("2026-12-23");
    private static final Instant NOW = CareRules.instant("2026-12-23T14:00:00+03:00");
    private static final String DOCUMENT = "documents/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";
    private static final String PDF = "%PDF-1.7 gizli içerik";

    @TempDir
    Path folder;

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "cozger,2026-12-22,expired", "cozger,2026-12-23,soon", "cozger,2027-03-23,soon", "cozger,2027-03-24,ok", "cozger,-,undated",
        "medicationReport,2027-01-22,soon", "medicationReport,2027-01-23,ok", "labResult,2026-12-24,ok"})
    void validityIsReported(String type, LocalDate until, String status) {
        assertEquals(status, view(document("a", type, null, "2024-01-01", until)).documents().getFirst().status());
    }

    @Test
    void renewedReportStopsTheWarningOfTheOldOne() {
        var old = document("a", "medicationReport", null, "2025-12-01", LocalDate.parse("2026-12-01"));
        var renewed = document("b", "medicationReport", "ilaç kullanım raporu ", "2026-11-20", LocalDate.parse("2027-11-20"));
        assertEquals(List.of(new Todo("stop", "İlaç kullanım raporu: süresi doldu")), HealthFile.todos(view(old), null));
        assertTrue(HealthFile.todos(view(old, renewed), null).isEmpty());
        assertEquals("replaced", view(old, renewed).documents().getLast().status());
        // Ayrı adla eklenen rapor (sensör ve pompa) ötekinin yerine geçmez.
        var pump = document("c", "deviceReport", "Pompa raporu", "2026-01-01", LocalDate.parse("2027-01-01"));
        var sensor = document("d", "deviceReport", "Sensör raporu", "2026-06-01", LocalDate.parse("2028-01-01"));
        assertEquals(List.of(new Todo("caution", "Pompa raporu: süresinin dolmasına 9 gün kaldı")), HealthFile.todos(view(pump, sensor), null));
    }

    /** Uygulama aylarca açılmasa da son güne kadar bildirim gelsin diye hepsi birden gönderilir. */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "cozger,-,2027-06-01,2027-03-03 2027-05-02 2027-05-25 2027-06-01", "cozger,180,2027-07-01,2027-01-02 2027-06-01 2027-06-24 2027-07-01",
        "medicationReport,-,2027-02-01,2027-01-02 2027-01-25 2027-02-01", "medicationReport,14,2027-02-01,2027-01-18 2027-01-25 2027-02-01",
        "medicationReport,-,2026-12-28,2026-12-28", "medicationReport,-,2026-12-23,-", "medicationReport,3,2027-02-01,2027-01-29 2027-02-01",
        "labResult,-,2027-02-01,-", "labResult,30,2027-02-01,2027-01-02 2027-01-25 2027-02-01", "cozger,-,-,-"})
    void remindsUntilTheLastDay(String type, Integer notice, LocalDate until, String days) {
        var reminders = HealthFile.reminders(view(noticed(type, notice, until)), NOW);
        assertEquals(days == null ? List.of() : List.of(days.split(" ")), reminders.stream().map(r -> r.at().substring(0, 10)).toList());
        assertTrue(reminders.stream().allMatch(r -> r.at().endsWith("T10:00:00+03:00")));
        assertEquals(reminders.size(), reminders.stream().map(CareModel.Reminder::id).distinct().count());
    }

    @Test
    void reminderSaysWhatEndsAndStopsAfterRenewal() {
        var old = document("a", "medicationReport", null, "2025-01-01", LocalDate.parse("2027-01-01"));
        assertEquals(List.of(new CareModel.Reminder("document-a", "2027-01-01T10:00:00+03:00", "İlaç kullanım raporu: bugün son gün", "Yenilediyseniz yeni belgeyi Bakım bölümüne ekleyin.")),
                HealthFile.reminders(view(old), CareRules.instant("2026-12-25T10:00:00+03:00")));
        var renewed = document("b", "medicationReport", null, "2026-12-20", LocalDate.parse("2028-12-20"));
        assertTrue(HealthFile.reminders(view(old, renewed), NOW).stream().allMatch(r -> r.id().startsWith("document-b")));
    }

    @Test
    void chosenNoticeAlsoMovesTheWarning() {
        assertEquals("soon", view(noticed("cozger", 180, LocalDate.parse("2027-06-01"))).documents().getFirst().status());
        assertEquals("ok", view(noticed("cozger", 14, LocalDate.parse("2027-01-15"))).documents().getFirst().status());
    }

    @ParameterizedTest
    @CsvSource({"30,32.9,0", "30,33,1", "30,27,1", ",40,0"})
    void warnsWhenTheCardWeightIsOutdated(BigDecimal card, BigDecimal measured, int count) {
        var view = HealthFile.view(TODAY, List.of(), List.of(measure("a", "weight", "2026-12-20", measured.toString(), null), measure("b", "weight", "2025-12-20", "10", null)));
        assertEquals(count, HealthFile.todos(view, card).size());
    }

    @Test
    void averageLeavesOutTodayAndUnmeasuredDays() {
        var steps = HealthFile.view(TODAY, List.of(), List.of(measure("a", "steps", "2026-12-23", "10", "A"), measure("b", "steps", "2026-12-22", "4000", "A"),
                measure("c", "steps", "2026-12-22", "5000", "B"), measure("d", "steps", "2026-12-16", "8001", "A"), measure("e", "steps", "2026-12-15", "90000", "A")))
                .series().getFirst();
        assertEquals(new BigDecimal("6501"), steps.average7());
        assertEquals("2026-12-23", steps.values().getFirst().day().toString());
        assertNull(HealthFile.view(TODAY, List.of(), List.of(measure("a", "steps", "2026-12-23", "10", "A"))).series().getFirst().average7());
    }

    @Test
    void differentUnitsAreNotOneSeries() {
        var values = List.of(lab("a", "Ferritin", "ng/mL", "12", "15", null), lab("b", "ferritin", "ng/mL", "20", null, "15"), lab("c", "Ferritin", "µg/L", "15", "15", "15.5"));
        var series = HealthFile.view(TODAY, List.of(), values).series();
        assertEquals(List.of(2, 1), series.stream().map(s -> s.values().size()).toList());
        assertEquals(List.of("below", "inside"), series.stream().map(s -> s.range()).toList());
    }

    @Test
    void keepsDocumentsAndFilesEncryptedAfterRestart() throws Exception {
        var file = DOCUMENT + "/files/" + UUID.randomUUID();
        var body = "{\"type\":\"cozger\",\"title\":\"Gizli rapor\",\"issued\":\"2026-12-01\",\"validUntil\":\"2028-12-01\",\"noticeDays\":120}";
        try (var server = start()) {
            assertEquals(404, send(server, "PUT", file, "application/pdf", PDF).statusCode(), "Önce belge kaydedilir");
            assertEquals(204, put(server, DOCUMENT, body));
            assertEquals(204, send(server, "PUT", file, "application/pdf", PDF).statusCode());
            assertEquals(204, send(server, "PUT", file, "application/pdf", PDF).statusCode());
            // Belgenin bilgileri düzeltilince dosyaları kalır.
            assertEquals(204, put(server, DOCUMENT, body.replace("2028", "2029")));
        }
        var stored = new String(Files.readAllBytes(folder.resolve("gunluk.db")), StandardCharsets.UTF_8);
        assertFalse(stored.contains("gizli") || stored.contains("Gizli") || stored.contains("cozger") || stored.contains("%PDF"));
        try (var server = start()) {
            var saved = view(server).documents().stream().filter(d -> Boolean.TRUE.equals(d.editable())).toList();
            assertEquals(1, saved.size());
            assertEquals(1, saved.getFirst().files().size());
            assertEquals("2029-12-01", saved.getFirst().validUntil().toString());
            assertEquals(120, saved.getFirst().noticeDays());
            var opened = send(server, "GET", file, null, null);
            assertArrayEquals(PDF.getBytes(StandardCharsets.UTF_8), opened.body());
            assertEquals("application/pdf", opened.headers().firstValue("Content-Type").orElseThrow());
            assertEquals("nosniff", opened.headers().firstValue("X-Content-Type-Options").orElseThrow());
            assertTrue(opened.headers().firstValue("Cache-Control").orElseThrow().contains("no-store"));
            assertEquals(404, send(server, "GET", file.replace("0b9f7c1e", "1b9f7c1e"), null, null).statusCode());

            for (var i = 0; i < 9; i++) assertEquals(204, send(server, "PUT", DOCUMENT + "/files/" + UUID.randomUUID(), "application/pdf", PDF).statusCode());
            assertEquals(409, send(server, "PUT", DOCUMENT + "/files/" + UUID.randomUUID(), "application/pdf", PDF).statusCode());
            assertEquals(204, send(server, "DELETE", file, null, null).statusCode());
            assertEquals(404, send(server, "GET", file, null, null).statusCode());

            assertEquals(204, send(server, "DELETE", DOCUMENT, null, null).statusCode());
            assertTrue(view(server).documents().stream().noneMatch(d -> Boolean.TRUE.equals(d.editable())));
            var db = server.getBean(org.springframework.jdbc.core.simple.JdbcClient.class);
            assertEquals(0, db.sql("SELECT (SELECT COUNT(*) FROM sealed_document) + (SELECT COUNT(*) FROM sealed_health_file)").query(Integer.class).single());
        }
    }

    @Test
    void refusesWrongFilesAndValues() throws Exception {
        try (var server = start()) {
            put(server, DOCUMENT, "{\"type\":\"other\"}");
            var file = DOCUMENT + "/files/" + UUID.randomUUID();
            assertEquals(400, send(server, "PUT", file, "application/pdf", "<script>alert(1)</script>").statusCode());
            assertEquals(400, send(server, "PUT", file, "image/jpeg", PDF).statusCode());
            assertEquals(415, send(server, "PUT", file, "text/html", PDF).statusCode());
            for (var bad : List.of("{}", "{\"type\":\"x\"}", "{\"type\":\"cozger\",\"issued\":\"2026-12-24\"}",
                    "{\"type\":\"cozger\",\"issued\":\"2026-12-01\",\"validUntil\":\"2026-11-30\"}", "{\"type\":\"cozger\",\"noticeDays\":0}", "{\"type\":\"cozger\",\"noticeDays\":366}", "{\"type\":\"cozger\",\"notes\":\"" + "x".repeat(501) + "\"}")) {
                assertEquals(400, put(server, DOCUMENT, bad), bad);
            }
            var measure = "measures/" + UUID.randomUUID();
            for (var bad : List.of("{}", "{\"type\":\"weight\",\"day\":\"2026-12-24\",\"value\":30}", "{\"type\":\"weight\",\"day\":\"2026-12-23\",\"value\":30.55}",
                    "{\"type\":\"weight\",\"day\":\"2026-12-23\",\"value\":3000}", "{\"type\":\"weight\",\"day\":\"2026-12-23\",\"value\":30,\"low\":20}",
                    "{\"type\":\"bloodPressure\",\"day\":\"2026-12-23\",\"value\":110}", "{\"type\":\"bloodPressure\",\"day\":\"2026-12-23\",\"value\":70,\"value2\":110}",
                    "{\"type\":\"otherLab\",\"day\":\"2026-12-23\",\"value\":1}", "{\"type\":\"tsh\",\"day\":\"2026-12-23\",\"value\":1,\"name\":\"x\",\"unit\":\"y\"}",
                    "{\"type\":\"tsh\",\"day\":\"2026-12-23\",\"value\":1,\"low\":5,\"high\":2}", "{\"type\":\"tsh\",\"day\":\"2026-12-23\",\"value\":1,\"name\":\"x\"}")) {
                assertEquals(400, put(server, measure, bad), bad);
            }
            var message = new String(send(server, "PUT", measure, "application/json", "{\"type\":\"steps\",\"day\":\"2026-12-23\",\"value\":1.5}").body(), StandardCharsets.UTF_8);
            assertTrue(message.contains("Adım 0 ile 200000 adım arasında, tam sayı olmalı"), message);
            assertEquals(204, put(server, measure, "{\"type\":\"otherLab\",\"day\":\"2026-12-23\",\"value\":1.25,\"name\":\"Ferritin\",\"unit\":\"ng/mL\",\"high\":300}"));
            assertEquals(204, send(server, "DELETE", measure, null, null).statusCode());
            assertEquals(409, put(server, "imports", "{\"source\":\"A\",\"measures\":[{\"type\":\"steps\",\"day\":\"2026-12-23\",\"value\":1}]}"), "Örnek kipe gerçek veri aktarılmaz");
        }
    }

    /** Uygulamaların testleri aynı dosyayı kullanır; kurallar değişirse dosya da yenilenmelidir. */
    @Test
    void sampleMatchesContract() throws Exception {
        try (var server = start()) {
            var json = JsonMapper.builder().build();
            assertEquals(json.readTree(Files.readString(Path.of("../contract/expected/health.json"))), json.readTree(send(server, "GET", "", null, null).body()));
        }
    }

    private static HealthView view(Document... documents) {
        return HealthFile.view(TODAY, List.of(documents), List.of());
    }

    private static HealthView view(ConfigurableApplicationContext server) throws Exception {
        return JsonMapper.builder().build().readValue(send(server, "GET", "", null, null).body(), HealthView.class);
    }

    private static Document document(String id, String type, String title, String issued, LocalDate until) {
        return new Document(id, type, title, LocalDate.parse(issued), until, null, null, null, null, null, null, null);
    }

    private static Document noticed(String type, Integer notice, LocalDate until) {
        return new Document("a", type, null, LocalDate.parse("2024-01-01"), until, null, null, notice, null, null, null, null);
    }

    private static Measure measure(String id, String type, String day, String value, String source) {
        return new Measure(id, type, LocalDate.parse(day), new BigDecimal(value), null, null, null, null, null, source, null);
    }

    private static Measure lab(String id, String name, String unit, String value, String low, String high) {
        return new Measure(id, "otherLab", TODAY, new BigDecimal(value), null, name, unit, low == null ? null : new BigDecimal(low), high == null ? null : new BigDecimal(high), null, null);
    }

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(Application.class).run("--server.port=0", "--separate-doses.file=" + folder.resolve("onay.json"),
                "--diary.database=" + folder.resolve("gunluk.db"), "--diary.key-file=" + folder.resolve("gunluk.key"));
    }

    private static int put(ConfigurableApplicationContext server, String path, String body) throws Exception {
        return send(server, "PUT", path, "application/json", body).statusCode();
    }

    private static HttpResponse<byte[]> send(ConfigurableApplicationContext server, String method, String path, String type, String body) throws Exception {
        var url = "http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port") + "/api/v1/health" + (path.isEmpty() ? "" : "/" + path);
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create(url)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            if (type != null) request.header("Content-Type", type);
            return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        }
    }
}
