package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import org.bakimgunlugu.Model.DayView;
import org.bakimgunlugu.Model.Event;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** Elle girilen kayıtların eklenmesi, düzeltilmesi, silinmesi ve saklanması. */
class EntriesTest {
    private static final String ID = "0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";
    private static final String OTHER = "1b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";

    @TempDir
    static Path sharedFolder;
    private static ConfigurableApplicationContext shared;

    @TempDir
    Path folder;

    @BeforeAll
    static void startShared() {
        shared = start(sharedFolder);
    }

    @AfterAll
    static void stopShared() {
        shared.close();
    }

    @Test
    void keepsEntriesAfterRestart() throws Exception {
        try (var server = start(folder)) {
            assertEquals(204, put(server, ID, """
                    {"type":"insulin","effectiveAt":"2026-12-23T08:30:00Z","units":2.5}"""));
            // Yanıtı kaybolup yinelenen istek dozu iki kez saymaz.
            assertEquals(204, put(server, ID, """
                    {"type":"insulin","effectiveAt":"2026-12-23T08:30:00Z","units":2.5}"""));
            assertEquals(204, put(server, OTHER, """
                    {"type":"meal","effectiveAt":"2026-12-23T11:31:00+03:00","mealName":" Elma "}"""));
        }
        try (var server = start(folder)) {
            var view = view(server, "2026-12-23");
            assertEquals(17.05, view.summary().total());
            assertEquals(ID, view.summary().lastBolusId());
            var dose = find(view, ID);
            assertEquals("2026-12-23T11:30:00+03:00", dose.effectiveAt());
            assertEquals(2.5, dose.countedUnits());
            assertEquals(true, dose.editable());
            var meal = find(view, OTHER);
            assertEquals("Elma", meal.name());
            assertNull(meal.consumedCarbsG(), "Bilinmeyen karbonhidrat sıfır olmamalı");
            assertNull(meal.value());
        }
    }

    /** Uzun etkili doz toplama girer, ama bolus veya pompa bazalı olarak görünmez; türü sonradan düzeltilebilir. */
    @Test
    void keepsLongActingInsulinApart() throws Exception {
        try (var server = start(folder)) {
            put(server, ID, """
                    {"type":"insulin","effectiveAt":"2026-12-23T08:30:00+03:00","units":14,"delivery":"longActing"}""");
        }
        try (var server = start(folder)) {
            var view = view(server, "2026-12-23");
            assertEquals("longActing", find(view, ID).delivery());
            assertEquals(14, find(view, ID).countedUnits());
            assertEquals(14, view.summary().longActing());
            assertEquals(28.55, view.summary().total());
            assertTrue(!ID.equals(view.summary().lastBolusId()));
            put(server, ID, """
                    {"type":"insulin","effectiveAt":"2026-12-23T08:30:00+03:00","units":14}""");
            view = view(server, "2026-12-23");
            assertEquals("bolus", find(view, ID).delivery());
            assertNull(view.summary().longActing(), "Kayıt yoksa alan da yoktur");
        }
    }

    @Test
    void correctsMovesAndDeletes() throws Exception {
        try (var server = start(folder)) {
            put(server, ID, """
                    {"type":"fingerstick","effectiveAt":"2026-12-23T11:30:00+03:00","glucoseMgDl":121}""");
            assertEquals(121, find(view(server, "2026-12-23"), ID).value());
            put(server, ID, """
                    {"type":"fingerstick","effectiveAt":"2026-12-22T11:30:00+03:00","glucoseMgDl":112}""");
            assertTrue(view(server, "2026-12-23").events().stream().noneMatch(e -> e.id().equals(ID)));
            assertEquals(112, find(view(server, "2026-12-22"), ID).value());
            assertEquals(204, send(server, "DELETE", "entries/" + ID, null).statusCode());
            assertEquals(204, send(server, "DELETE", "entries/" + ID, null).statusCode());
        }
        try (var server = start(folder)) {
            assertTrue(view(server, "2026-12-22").events().stream().noneMatch(e -> e.id().equals(ID)));
        }
    }

    /** Pompanın bildirdiği dozu elle de giren kullanıcı toplamı artırmaz; ayrı dozsa onaylayabilir. */
    @Test
    void entryNearPumpBolusIsPossibleDuplicate() throws Exception {
        try (var server = start(folder)) {
            put(server, ID, """
                    {"type":"insulin","effectiveAt":"2026-12-23T07:51:00+03:00","units":2}""");
            assertEquals("pump-3100", find(view(server, "2026-12-23"), ID).possibleDuplicateOf());
            assertEquals(14.55, view(server, "2026-12-23").summary().total());
            assertEquals(204, send(server, "PUT", "insulin/" + ID + "/separate-from/pump-3100", null).statusCode());
            assertEquals(16.55, view(server, "2026-12-23").summary().total());
        }
    }

    /** Aynı dozu iki kişi yazdıysa kişi tek mi ayrı mı olduğunu söyleyene kadar doz rakamı verilmez. */
    @Test
    void doseTypedByTwoPeopleWaitsForAnAnswer() throws Exception {
        var question = "{\"carbsG\":60,\"dosesComplete\":true}";
        var reason = "olası kopya doz";
        try (var server = start(folder)) {
            var before = view(server, "2026-12-23").summary().total();
            put(server, ID, """
                    {"type":"insulin","effectiveAt":"2026-12-23T13:10:00+03:00","units":2.5}""");
            assertFalse(send(server, "POST", "now", question).body().contains(reason));
            put(server, OTHER, """
                    {"type":"insulin","effectiveAt":"2026-12-23T13:11:00+03:00","units":2.5}""");
            var copy = view(server, "2026-12-23").events().stream().filter(e -> List.of(ID, OTHER).contains(e.id()) && e.possibleDuplicateOf() != null).findFirst().orElseThrow();
            assertEquals(before + 2.5, view(server, "2026-12-23").summary().total(), 1e-9);
            assertTrue(send(server, "POST", "now", question).body().contains(reason));
            // Ayrı dozmuş: ikisi de sayılır.
            assertEquals(204, send(server, "PUT", "insulin/" + copy.id() + "/separate-from/" + copy.possibleDuplicateOf(), null).statusCode());
            assertEquals(before + 5, view(server, "2026-12-23").summary().total(), 1e-9);
            assertFalse(send(server, "POST", "now", question).body().contains(reason));
            // Aynı dozmuş: onay geri alınıp fazla kayıt silinir.
            send(server, "DELETE", "insulin/" + copy.id() + "/separate-from/" + copy.possibleDuplicateOf(), null);
            assertTrue(send(server, "POST", "now", question).body().contains(reason));
            send(server, "DELETE", "entries/" + copy.id(), null);
            assertEquals(before + 2.5, view(server, "2026-12-23").summary().total(), 1e-9);
            assertFalse(send(server, "POST", "now", question).body().contains(reason));
        }
    }

    /** Bakım bölümüne yeni yazılan düşük şeker belirtisi, günlükteki ölçüm normal olsa da doz rakamını durdurur. */
    @Test
    void recentHypoRecordStopsTheDoseCalculation() throws Exception {
        try (var server = start(folder)) {
            put(server, ID, """
                    {"type":"fingerstick","effectiveAt":"2026-12-23T13:58:00+03:00","glucoseMgDl":110}""");
            var question = "{\"carbsG\":60,\"dosesComplete\":true}";
            var reason = "düşük şeker belirtisi";
            assertFalse(send(server, "POST", "now", question).body().contains(reason));
            assertEquals(204, send(server, "PUT", "care/records/" + OTHER, """
                    {"kind":"hypo","at":"2026-12-23T13:50:00+03:00","severe":false}""").statusCode());
            assertTrue(send(server, "POST", "now", question).body().contains(reason));
            send(server, "PUT", "care/records/" + OTHER, """
                    {"kind":"hypo","at":"2026-12-23T13:40:00+03:00","severe":false}""");
            assertFalse(send(server, "POST", "now", question).body().contains(reason));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{}",
        "bozuk",
        "{\"type\":\"sensor\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"glucoseMgDl\":120}",
        "{\"type\":\"fingerstick\",\"glucoseMgDl\":120}",
        "{\"type\":\"fingerstick\",\"effectiveAt\":\"2026-12-23T14:01:00+03:00\",\"glucoseMgDl\":120}",
        "{\"type\":\"fingerstick\",\"effectiveAt\":\"0026-12-23T11:30:00+03:00\",\"glucoseMgDl\":120}",
        "{\"type\":\"fingerstick\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"glucoseMgDl\":12}",
        "{\"type\":\"fingerstick\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"glucoseMgDl\":120.5}",
        "{\"type\":\"meal\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"mealName\":\" \"}",
        "{\"type\":\"meal\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"mealName\":\"Elma\",\"carbsG\":-1}",
        "{\"type\":\"insulin\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\"}",
        "{\"type\":\"insulin\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"units\":0}",
        "{\"type\":\"insulin\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"units\":101}",
        "{\"type\":\"insulin\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"units\":1.005}",
        "{\"type\":\"insulin\",\"effectiveAt\":\"2026-12-23T11:30:00+03:00\",\"units\":2,\"carbsG\":10}"
    })
    void rejectsInvalid(String body) throws Exception {
        assertEquals(400, put(shared, ID, body));
        assertEquals(14.55, view(shared, "2026-12-23").summary().total());
    }

    @Test
    void explainsRejectionAndProtectsSampleData() throws Exception {
        try (var server = start(folder)) {
            var answer = send(server, "PUT", "entries/" + ID, """
                    {"type":"insulin","effectiveAt":"2026-12-23T11:30:00+03:00","units":250}""");
            assertEquals("Doz 0,01 ile 100 ünite arasında, en çok iki ondalıklı olmalı",
                    JsonMapper.builder().build().readTree(answer.body()).get("detail").asString());
            assertEquals(400, send(server, "DELETE", "entries/pump-3100", null).statusCode());
        }
    }

    private static ConfigurableApplicationContext start(Path folder) {
        return new SpringApplicationBuilder(Application.class).run("--server.port=0",
                "--separate-doses.file=" + folder.resolve("onay.json"), "--diary.database=" + folder.resolve("alt/gunluk.db"),
                "--diary.key-file=" + folder.resolve("anahtar/gunluk.key"));
    }

    private static Event find(DayView view, String id) {
        return view.events().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    private static DayView view(ApplicationContext server, String day) throws Exception {
        return JsonMapper.builder().build().readValue(send(server, "GET", "days/" + day, null).body(), DayView.class);
    }

    private static int put(ApplicationContext server, String id, String body) throws Exception {
        return send(server, "PUT", "entries/" + id, body).statusCode();
    }

    private static HttpResponse<String> send(ApplicationContext server, String method, String path, String body) throws Exception {
        var port = server.getEnvironment().getProperty("local.server.port");
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path))
                    .header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
