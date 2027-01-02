package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.bakimgunlugu.CareInput.ExerciseCheck;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.CareModel.CareView;
import org.bakimgunlugu.CareModel.Device;
import org.bakimgunlugu.CareModel.Supply;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** Bakım bölümü: süre, stok ve kontrol hesapları, rehber eşikleri, saklama. */
class CareTest {
    private static final String ID = "0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";
    private static final Instant NOW = CareRules.instant("2026-12-23T14:00:00+03:00");

    @TempDir
    Path folder;

    @ParameterizedTest
    @CsvSource({"2026-12-20T14:01:00+03:00,soon", "2026-12-20T14:00:00+03:00,due", "2026-12-21T14:01:00+03:00,ok"})
    void changeIsDueWhenItsDaysAreOver(String at, String status) {
        assertEquals(status, device(view(change("a", "set", at, 3, "armLeft")), "set").status());
    }

    @Test
    void unrecordedDeviceIsNotOverdue() {
        var view = view();
        assertEquals("unrecorded", device(view, "sensor").status());
        assertTrue(view.checkups().stream().allMatch(c -> c.status().equals("unrecorded")));
        assertTrue(view.todos().isEmpty());
        assertNull(view.nextSite());
    }

    @Test
    void suggestsTheSiteThatRestedLongest() {
        var view = view(change("a", "set", "2026-12-10T10:00:00+03:00", 3, "armLeft"), change("b", "set", "2026-12-13T10:00:00+03:00", 3, "thighLeft"),
                change("c", "sensor", "2026-12-01T10:00:00+03:00", 30, "abdomenLeft"), change("d", "set", "2026-12-22T10:00:00+03:00", 3, "armRight"));
        // En eski bölge abdomenLeft'tir, ama sensör hâlâ oradadır.
        assertEquals("armLeft", view.nextSite());
    }

    @Test
    void changesAfterTheCountReduceStock() {
        var before = change("a", "set", "2026-12-01T10:00:00+03:00", 3, null);
        var after = change("b", "set", "2026-12-22T10:00:00+03:00", 3, null);
        assertEquals(new Supply("s", "Set", "set", 9, 27, null, "ok", null), view(before, after, supply(10, "set", null)).supplies().getFirst());
        assertEquals("low", view(before, after, supply(5, "set", null)).supplies().getFirst().status());
        assertEquals("out", view(before, after, supply(1, "set", null)).supplies().getFirst().status());
        // Hiç değişim yazılmadıysa kaç gün yeteceği tahmin edilmez.
        assertNull(view(supply(5, "set", null)).supplies().getFirst().daysLeft());
    }

    @ParameterizedTest
    @CsvSource({"2026-12-22,expired", "2026-12-23,expiring", "2027-01-22,expiring", "2027-01-23,ok"})
    void expiryIsReported(String expires, String status) {
        assertEquals(status, view(supply(1, null, expires)).supplies().getFirst().status());
    }

    @ParameterizedTest
    @CsvSource({"0.5,false,ok", "0.6,false,caution", "1.4,false,caution", "1.5,false,stop", "2.9,false,stop", "3.0,false,emergency",
        "1.5,true,emergency", "0.6,true,caution", "0.2,true,caution"})
    void ketoneLevels(String value, boolean vomiting, String level) {
        var advice = CareAdvice.ketone(new BigDecimal(value), vomiting);
        assertEquals(level, advice.level());
        if (vomiting) assertTrue(String.join(" ", advice.steps()).contains("acil") || advice.title().contains("Acile"));
    }

    @Test
    void raisedKetoneAsksForNewMeasurementAfterTwoHours() {
        assertEquals(false, view(ketone("2026-12-23T12:01:00+03:00", "0.8")).ketone().remeasureDue());
        assertEquals(true, view(ketone("2026-12-23T12:00:00+03:00", "0.8")).ketone().remeasureDue());
        assertEquals(false, view(ketone("2026-12-23T09:00:00+03:00", "0.2")).ketone().remeasureDue());
        assertNull(view(ketone("2026-12-22T14:00:00+03:00", "0.8")).ketone());
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "69,-,false,false,stop", "70,-,false,false,stop", "89,-,false,false,stop", "90,-,false,false,caution", "125,-,false,false,caution",
        "126,-,false,false,ok", "250,-,false,false,ok", "251,-,false,false,stop", "251,0.5,false,false,caution", "300,0.6,false,false,stop",
        "150,0.6,false,false,stop", "150,1.5,false,false,stop", "150,-,true,false,caution", "150,-,false,true,stop"})
    void exerciseLevels(int glucose, String ketone, boolean falling, boolean severeLow, String level) {
        var advice = CareAdvice.exercise(new ExerciseCheck(glucose, ketone == null ? null : new BigDecimal(ketone), falling, severeLow, false));
        assertEquals(level, advice.level());
        assertEquals(level.equals("stop"), !advice.title().equals("Başlanabilir"));
    }

    private static String reminder(CareView view, String id) {
        return view.reminders().stream().filter(r -> r.id().equals(id)).map(CareModel.Reminder::at).findFirst().orElse(null);
    }

    @Test
    void remindersAreOnlyInTheFuture() {
        assertEquals("2026-12-23T15:00:00+03:00", reminder(view(ketone("2026-12-23T13:00:00+03:00", "0.8")), "ketone"));
        assertNull(reminder(view(ketone("2026-12-23T12:00:00+03:00", "0.8")), "ketone"));
        assertNull(reminder(view(ketone("2026-12-23T13:00:00+03:00", "0.2")), "ketone"));
        assertEquals("2026-12-25T10:00:00+03:00", reminder(view(change("a", "set", "2026-12-22T10:00:00+03:00", 3, null)), "device-set"));
        assertNull(reminder(view(change("a", "set", "2026-12-19T10:00:00+03:00", 3, null)), "device-set"));
    }

    /** Gece değişmesi gereken set için uykudan uyandırılmaz; süre dolmadan akşam hatırlatılır. */
    @ParameterizedTest
    @CsvSource({"02:00,2026-12-24T20:00", "07:59,2026-12-24T20:00", "08:00,2026-12-25T08:00", "21:59,2026-12-25T21:59"})
    void nightChangeIsRemindedInTheEvening(String time, String expected) {
        assertEquals(expected + ":00+03:00", reminder(view(change("a", "set", "2026-12-22T" + time + ":00+03:00", 3, null)), "device-set"));
    }

    @Test
    void stockReminderIsTheDayStatusBecomesLow() {
        var change = change("b", "set", "2026-12-22T10:00:00+03:00", 3, null);
        var at = reminder(view(change, supply(10, "set", null)), "stock-s");
        // 9 set kaldı, 27 gün yeter; 13 güne indiği ilk gün.
        assertEquals("2027-01-06T10:00:00+03:00", at);
        assertNull(reminder(view(change, supply(3, "set", null)), "stock-s"));
        assertNull(reminder(view(supply(10, "set", null)), "stock-s"));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"2027-03-01,2027-01-30", "2027-01-10,2027-01-03", "2026-12-25,-"})
    void expiryIsRemindedTwice(String expires, String day) {
        assertEquals(day == null ? null : day + "T10:00:00+03:00", reminder(view(supply(1, null, expires)), "expiry-s"));
    }

    @Test
    void cardUsesWeightOnlyWhenKnown() {
        assertTrue(CareAdvice.card(new BigDecimal("30")).getFirst().steps().getFirst().startsWith("9 gram hızlı şeker verin"));
        assertTrue(CareAdvice.card(null).getFirst().steps().getFirst().startsWith("Kilo başına 0,3 gram"));
    }

    /** Ağır düşük şekerden sonra 24 saat egzersiz yapılmaz; hafif olanı uyarı çıkarmaz. */
    @Test
    void severeLowStopsExerciseForOneDay() {
        assertEquals(List.of("Son 24 saatte ağır düşük şeker kaydı var; bugün egzersiz yapılmaz"), view(hypo("2026-12-22T14:01:00+03:00", true)).todos().stream().map(t -> t.text()).toList());
        assertEquals(List.of(), view(hypo("2026-12-22T14:00:00+03:00", true)).todos());
        assertEquals(List.of(), view(hypo("2026-12-23T13:00:00+03:00", null)).todos());
    }

    private static CareRecord hypo(String at, Boolean severe) {
        return new CareRecord("h", "hypo", at, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, severe, null);
    }

    @Test
    void lateLowWatchLastsOneDayAfterExercise() {
        var exercise = new CareRecord("e", "exercise", "2026-12-22T13:30:00+03:00", null, null, null, null, null, "Koşu", 31, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        assertEquals("2026-12-23T14:01:00+03:00", view(exercise).lowWatchUntil());
    }

    @Test
    void keepsRecordsAndCardEncryptedAfterRestart() throws Exception {
        try (var server = start()) {
            assertEquals(204, put(server, "records/" + ID, """
                    {"kind":"change","at":"2026-12-23T09:00:00Z","item":"set","lastsDays":2,"site":"armRight"}"""));
            assertEquals(204, put(server, "card", """
                    {"name":"Gizli Ad","weightKg":25,"contacts":[{"name":"Anne","phone":"0500 000 00 00"}]}"""));
        }
        assertTrue(!new String(Files.readAllBytes(folder.resolve("gunluk.db")), StandardCharsets.ISO_8859_1).contains("Gizli Ad"));
        try (var server = start()) {
            var view = JsonMapper.builder().build().readValue(send(server, "GET", "", null).body(), CareView.class);
            var set = device(view, "set");
            assertEquals(ID, set.recordId());
            assertEquals("2026-12-25T12:00:00+03:00", set.dueAt());
            assertEquals("Gizli Ad", view.card().card().name());
            assertEquals(204, send(server, "DELETE", "/records/" + ID, null).statusCode());
            var after = JsonMapper.builder().build().readValue(send(server, "GET", "", null).body(), CareView.class);
            assertEquals("care-set-4", device(after, "set").recordId());
            var advice = send(server, "POST", "/exercise-check", """
                    {"glucoseMgDl":100,"falling":false,"severeLow":false,"loop":true}""");
            assertEquals(200, advice.statusCode());
            for (var body : INVALID) assertEquals(400, put(server, "records/" + ID, body), body);
            assertEquals(400, put(server, "card", "{\"contacts\":[{\"name\":\"Anne\",\"phone\":\"javascript:1\"}]}"));
            assertEquals(400, send(server, "POST", "/exercise-check", "{}").statusCode());
        }
    }

    /** Uygulamaların testleri aynı dosyayı kullanır; kurallar değişirse dosya da yenilenmelidir. */
    @Test
    void sampleMatchesContract() throws Exception {
        try (var server = start()) {
            var json = JsonMapper.builder().build();
            var expected = Path.of("../contract/expected/care.json");
            var actual = json.readTree(send(server, "GET", "", null).body());
            assertEquals(json.readTree(Files.readString(expected)), actual);
        }
    }

    private static final List<String> INVALID = List.of("{}", "{\"kind\":\"ketone\",\"at\":\"2026-12-23T14:01:00+03:00\",\"ketoneMmolL\":1}",
            "{\"kind\":\"ketone\",\"at\":\"2026-12-23T13:00:00+03:00\",\"ketoneMmolL\":11}",
            "{\"kind\":\"ketone\",\"at\":\"2026-12-23T13:00:00+03:00\",\"ketoneMmolL\":1,\"name\":\"x\"}",
            "{\"kind\":\"change\",\"at\":\"2026-12-23T13:00:00+03:00\",\"item\":\"set\"}",
            "{\"kind\":\"change\",\"at\":\"2026-12-23T13:00:00+03:00\",\"item\":\"battery\",\"lastsDays\":10,\"site\":\"armLeft\"}",
            "{\"kind\":\"checkup\",\"at\":\"2026-12-23T13:00:00+03:00\",\"test\":\"eye\",\"everyMonths\":24,\"valuePercent\":7}",
            "{\"kind\":\"supply\",\"at\":\"2026-12-23T13:00:00+03:00\",\"name\":\" \",\"count\":1}",
            "{\"kind\":\"medicine\",\"at\":\"2026-12-23T13:00:00+03:00\"}",
            "{\"kind\":\"medicine\",\"at\":\"2026-12-23T13:00:00+03:00\",\"name\":\"x\",\"severe\":true}",
            "{\"kind\":\"hypo\",\"at\":\"2026-12-23T13:00:00+03:00\",\"text\":\" \"}");

    private static CareView view(CareRecord... records) {
        return Care.view(List.of(records), null, HealthFile.Notices.NONE, NOW);
    }

    private static Device device(CareView view, String item) {
        return view.devices().stream().filter(d -> d.item().equals(item)).findFirst().orElseThrow();
    }

    private static CareRecord change(String id, String item, String at, int days, String site) {
        return new CareRecord(id, "change", at, item, days, site, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static CareRecord supply(int count, String item, String expires) {
        return new CareRecord("s", "supply", "2026-12-15T10:00:00+03:00", item, null, null, null, null, "Set", null, null, null, null, count,
                expires == null ? null : LocalDate.parse(expires), null, null, null, null, null, null, null, null, null);
    }

    private static CareRecord ketone(String at, String value) {
        return new CareRecord("k", "ketone", at, null, null, null, new BigDecimal(value), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(Application.class).run("--server.port=0", "--separate-doses.file=" + folder.resolve("onay.json"),
                "--diary.database=" + folder.resolve("gunluk.db"), "--diary.key-file=" + folder.resolve("gunluk.key"));
    }

    private static int put(ConfigurableApplicationContext server, String path, String body) throws Exception {
        return send(server, "PUT", "/" + path, body).statusCode();
    }

    private static HttpResponse<String> send(ConfigurableApplicationContext server, String method, String path, String body) throws Exception {
        var port = server.getEnvironment().getProperty("local.server.port");
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/care" + path)).header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
