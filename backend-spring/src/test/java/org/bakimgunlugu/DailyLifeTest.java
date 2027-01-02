package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.CareView;
import org.bakimgunlugu.CareModel.Card;
import org.bakimgunlugu.CareModel.Supply;
import org.bakimgunlugu.Glucose.Reading;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Konumlu stok, seyahat, uyku düzenine göre rapor, plan süresi ve randevu özeti. */
class DailyLifeTest {
    private static final Instant NOW = CareRules.instant("2026-12-23T14:00:00+03:00");
    private static final String A = "0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a01", B = "0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a02", C = "0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a03";

    @TempDir
    Path folder;
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void oneChangeUsesOneBoxOnly() {
        var records = List.of(supply("home", "home", 5, null), supply("school", "school", 3, null), change("a", "2026-12-20T10:00:00+03:00", null),
                change("b", "2026-12-21T10:00:00+03:00", "school"));
        assertEquals(List.of(4, 2), remaining(view(records, null), "home", "school"));
        // Evdeki bitince okuldakinden düşer; hiçbir kutu sıfırın altına inmez.
        var few = List.of(supply("home", "home", 1, null), supply("school", "school", 1, null), change("a", "2026-12-18T10:00:00+03:00", null),
                change("b", "2026-12-20T10:00:00+03:00", null), change("c", "2026-12-22T10:00:00+03:00", null));
        assertEquals(List.of(0, 0), remaining(view(few, null), "home", "school"));
    }

    @Test
    void theBoxThatExpiresFirstIsUsedFirst() {
        var records = List.of(supply("late", "home", 5, "2028-01-01"), supply("soon", "home", 5, "2027-06-01"), change("a", "2026-12-20T10:00:00+03:00", null));
        assertEquals(List.of(5, 4), remaining(view(records, null), "late", "soon"));
    }

    @Test
    void smallSchoolStockIsNotLowWhenHomeHasEnough() {
        var view = view(List.of(supply("home", "home", 10, null), supply("bag", "bag", 1, null), supply("school", "school", 0, null),
                change("a", "2026-12-22T10:00:00+03:00", null)), null);
        assertEquals("ok", box(view, "bag").status());
        assertTrue(view.todos().stream().anyMatch(t -> t.text().equals("Set: okul stoğu bitti") && t.level().equals("caution")));
        assertEquals(1, view.reminders().stream().filter(r -> r.id().startsWith("stock-")).count());
    }

    @Test
    void finishIsNotGuessedFromMissingHistory() {
        var records = new ArrayList<>(List.of(supply("home", "home", 4, null), change("a", "2026-12-22T10:00:00+03:00", null), change("b", "2026-12-18T10:00:00+03:00", null)));
        assertNull(view(records, null).stocks().getFirst().finishFrom());
        records.addAll(List.of(change("c", "2026-12-14T10:00:00+03:00", null), change("d", "2026-12-10T10:00:00+03:00", null)));
        // Sayımdan sonra 2 değişim: 2 adet kaldı, 1 tane de takılı. Yazılan süre 3 gün, gerçek aralık 4 gün.
        var stock = view(records, null).stocks().getFirst();
        assertEquals(List.of(LocalDate.parse("2026-12-31"), LocalDate.parse("2027-01-03")), List.of(stock.finishFrom(), stock.finishTo()));
        records.add(change("e", "2026-11-20T10:00:00+03:00", null));
        assertTrue(view(records, null).stocks().getFirst().note().contains("boşluk"));
    }

    @Test
    void tripListsTwiceTheNeedAndOnlyTheBag() {
        var trip = record("t", "trip", "2026-12-20T10:00:00+03:00", null, null, "Gezi", null, null, null, null, null, LocalDate.parse("2027-01-01"), LocalDate.parse("2027-01-07"), List.of("sugar"));
        var records = List.of(trip, supply("home", "home", 9, null), supply("bag", "bag", 2, null), supply("old", "bag", 4, "2027-01-03"), change("a", "2026-12-14T10:00:00+03:00", null));
        var item = view(records, null).trips().getFirst().items();
        assertEquals(6, item.getFirst().need());
        assertEquals(2, item.getFirst().inBag());
        assertTrue(item.stream().filter(i -> i.code().equals("sugar")).allMatch(CareModel.TripItem::done));
        assertTrue(Care.view(records, null, HealthFile.Notices.NONE, CareRules.instant("2027-01-08T00:01:00+03:00")).trips().isEmpty());
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"-,undated", "2026-12-22,expired", "2026-12-23,soon", "2027-01-22,soon", "2027-01-23,ok"})
    void planValidityIsShown(String until, String status) {
        var card = new Card("Ad", null, null, null, null, null, null, null, null, until == null ? null : LocalDate.parse(until), null);
        var view = view(List.of(), card);
        assertEquals(status, view.card().status());
        assertEquals("2027-01-06T14:00:00+03:00", view.card().offlineUntil());
        assertEquals(status.equals("expired"), view.todos().stream().anyMatch(t -> t.level().equals("stop")));
    }

    /** Gece vardiyası: uyku gündüzdür. Her ölçüm tek gruba yazılır. */
    @Test
    void nightShiftIsReportedByTheSleepOfThatDay() {
        var readings = new ArrayList<Reading>();
        for (var at = CareRules.instant("2026-12-21T00:00:00+03:00"); at.isBefore(NOW); at = at.plusSeconds(300)) readings.add(new Reading(at, 100, "s"));
        var sleep = record("s1", "sleep", "2026-12-22T09:00:00+03:00", null, null, null, 360, null, null, null, null, null, null, null);
        var report = SleepReport.of(7, NOW, Target.GENERAL, null, List.of(sleep), readings);
        assertEquals(List.of(360L, 180L, 1260L), report.groups().stream().map(SleepReport.Group::measuredMinutes).toList());
        assertTrue(report.notes().getFirst().startsWith("Uykusu bilinmeyen 3 gün"));

        var usual = SleepReport.of(7, NOW, Target.GENERAL, new SleepHours("23:00", "07:00"), List.of(sleep), readings);
        // 20-21 ve 22-23 gecelerinde alışılmış saat, 22 Aralık gündüz kayıt kullanılır; hiçbir ölçüm kaybolmaz.
        assertEquals(List.of(false, true, false), usual.sleeps().subList(0, 3).stream().map(s -> s.recordId() != null).toList());
        assertEquals(Math.round(Report.minutes(Report.spans(readings, NOW))), usual.groups().stream().mapToLong(SleepReport.Group::measuredMinutes).sum(), 1);
        assertTrue(SleepReport.of(7, NOW, Target.GENERAL, null, List.of(), readings).groups().isEmpty());
    }

    @Test
    void movingTwiceWithTheSameIdMovesOnce() throws Exception {
        try (var server = start()) {
            assertEquals(204, send(server, "PUT", "care/records/" + A, """
                    {"kind":"supply","at":"2026-12-23T09:00:00+03:00","name":"Çubuk","count":10,"place":"home"}"""));
            var move = "{\"newId\":\"" + B + "\",\"to\":\"school\",\"count\":4}";
            assertEquals(204, send(server, "POST", "care/supplies/" + A + "/move", move));
            assertEquals(204, send(server, "POST", "care/supplies/" + A + "/move", move));
            var view = care(server);
            assertEquals(List.of(6, 4), remaining(view, A, B));
            assertEquals("school", box(view, B).place());
            assertEquals(409, send(server, "POST", "care/supplies/" + A + "/move", "{\"newId\":\"" + C + "\",\"to\":\"bag\",\"count\":7}"));
            assertEquals(404, send(server, "POST", "care/supplies/" + C + "/move", "{\"newId\":\"" + A.replace("01", "09") + "\",\"to\":\"bag\",\"count\":1}"));
            assertEquals(400, send(server, "POST", "care/supplies/" + A + "/move", "{\"newId\":\"" + C + "\",\"to\":\"moon\",\"count\":1}"));
            assertEquals(List.of(6, 4), remaining(care(server), A, B));
        }
    }

    /** Güncellenmemiş uygulama "plan" göndermez; listeyi işaretleyince ülke silinmemeli. */
    @Test
    void oldAppDoesNotEraseTheTripsCountry() throws Exception {
        try (var server = start()) {
            var trip = "{\"kind\":\"trip\",\"at\":\"2026-12-23T13:00:00+03:00\",\"name\":\"Gezi\",\"startsOn\":\"2027-01-02\",\"endsOn\":\"2027-01-05\"";
            assertEquals(204, send(server, "PUT", "care/records/" + A, trip + ",\"plan\":{\"country\":\"DE\",\"flight\":true}}"));
            assertEquals(204, send(server, "PUT", "care/records/" + A, trip + ",\"done\":[\"sugar\"]}"));
            var saved = care(server).records().stream().filter(r -> r.id().equals(A)).findFirst().orElseThrow();
            assertEquals("DE", saved.plan().country());
            assertEquals(List.of("sugar"), saved.done());
            // Türkiye içi seçilince boş plan gelir ve ülke gider.
            assertEquals(204, send(server, "PUT", "care/records/" + A, trip + ",\"plan\":{\"flight\":false}}"));
            assertNull(care(server).trips().stream().filter(t -> t.recordId().equals(A)).findFirst().orElseThrow().country());
        }
    }

    @Test
    void unselectedNotesStayOutOfTheVisitSummary() throws Exception {
        try (var server = start()) {
            assertEquals(204, send(server, "PUT", "care/records/" + A, "{\"kind\":\"note\",\"at\":\"2026-12-23T09:00:00+03:00\",\"text\":\"Özel not\"}"));
            assertEquals(204, send(server, "PUT", "care/records/" + B, "{\"kind\":\"question\",\"at\":\"2026-12-23T09:00:00+03:00\",\"text\":\"Üçüncü soru\",\"share\":true}"));
            assertEquals(400, send(server, "PUT", "care/records/" + C, "{\"kind\":\"question\",\"at\":\"2026-12-23T09:00:00+03:00\",\"text\":\"Dördüncü\",\"share\":true}"));
            // Seçili soru düzeltilebilir; kendisi dördüncü sayılmaz.
            assertEquals(204, send(server, "PUT", "care/records/" + B, "{\"kind\":\"question\",\"at\":\"2026-12-23T09:00:00+03:00\",\"text\":\"Üçüncü soru?\",\"share\":true}"));
            var text = get(server, "visit-summary/14").toString();
            assertFalse(text.contains("Özel not") || text.contains("Okulda set"));
            assertTrue(text.contains("Üçüncü soru?"));
            assertEquals(204, send(server, "PUT", "sleep-hours", "{\"sleepAt\":\"23:00\",\"wakeAt\":\"07:00\"}"));
            assertEquals("23:00", get(server, "sleep-report/7").get("usual").get("sleepAt").asString());
            assertEquals(400, send(server, "PUT", "sleep-hours", "{\"sleepAt\":\"25:00\",\"wakeAt\":\"07:00\"}"));
            assertEquals(400, send(server, "PUT", "care/records/" + C, "{\"kind\":\"sleep\",\"at\":\"2026-12-23T13:00:00+03:00\",\"minutes\":120}"));
            assertEquals(400, send(server, "PUT", "care/records/" + C, "{\"kind\":\"trip\",\"at\":\"2026-12-23T13:00:00+03:00\",\"name\":\"x\",\"startsOn\":\"2027-01-02\",\"endsOn\":\"2027-01-01\"}"));
            assertEquals(400, send(server, "PUT", "care/card", "{\"validUntil\":\"2026-01-01\",\"approvedOn\":\"2026-02-01\"}"));
            assertEquals(204, send(server, "PUT", "care/card", "{\"validUntil\":\"2026-12-01\",\"updatedAt\":\"1999-01-01T00:00:00+03:00\"}"));
            var card = care(server).card();
            // Güncelleme zamanını istemci yazamaz.
            assertEquals("2026-12-23T14:00:00+03:00", card.card().updatedAt());
            assertEquals("expired", card.status());
        }
    }

    @ParameterizedTest
    @CsvSource({"sleep-report/7,sleep-report-7", "visit-summary/14,visit-summary-14"})
    void sampleMatchesContract(String path, String file) throws Exception {
        try (var server = start()) {
            assertEquals(json.readTree(Files.readString(Path.of("../contract/expected/" + file + ".json"))), get(server, path));
        }
    }

    private static CareView view(List<CareRecord> records, Card card) {
        return Care.view(records, card, HealthFile.Notices.NONE, NOW);
    }

    private static Supply box(CareView view, String id) {
        return view.supplies().stream().filter(s -> s.recordId().equals(id)).findFirst().orElseThrow();
    }

    private static List<Integer> remaining(CareView view, String... ids) {
        return List.of(ids).stream().map(id -> box(view, id).remaining()).toList();
    }

    private static CareRecord supply(String id, String place, int count, String expires) {
        return record(id, "supply", "2026-12-15T10:00:00+03:00", "set", null, "Set", null, count, expires == null ? null : LocalDate.parse(expires), place, null, null, null, null);
    }

    private static CareRecord change(String id, String at, String place) {
        return record(id, "change", at, "set", 3, null, null, null, null, place, null, null, null, null);
    }

    private static CareRecord record(String id, String kind, String at, String item, Integer lastsDays, String name, Integer minutes, Integer count, LocalDate expires,
            String place, Boolean share, LocalDate startsOn, LocalDate endsOn, List<String> done) {
        return new CareRecord(id, kind, at, item, lastsDays, null, null, null, name, minutes, null, null, null, count, expires, null, place, null, share, startsOn, endsOn, done, null, null);
    }

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(Application.class).run("--server.port=0", "--separate-doses.file=" + folder.resolve("onay.json"),
                "--diary.database=" + folder.resolve("gunluk.db"), "--diary.key-file=" + folder.resolve("gunluk.key"));
    }

    private CareView care(ConfigurableApplicationContext server) throws Exception {
        return json.treeToValue(get(server, "care"), CareView.class);
    }

    private JsonNode get(ConfigurableApplicationContext server, String path) throws Exception {
        return json.readTree(request(server, "GET", path, null).body());
    }

    private static int send(ConfigurableApplicationContext server, String method, String path, String body) throws Exception {
        return request(server, method, path, body).statusCode();
    }

    private static HttpResponse<String> request(ConfigurableApplicationContext server, String method, String path, String body) throws Exception {
        var port = server.getEnvironment().getProperty("local.server.port");
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path)).header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
