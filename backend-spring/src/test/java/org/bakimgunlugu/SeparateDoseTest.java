package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Gap;
import org.bakimgunlugu.Model.PumpEvent;
import org.bakimgunlugu.Model.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataAccessException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Olası kopyanın ayrı doz olarak onaylanması, geri alınması ve onayın saklanması. */
class SeparateDoseTest {
    private static final LocalDate DAY = LocalDate.parse("2026-12-23");
    private static final Event PUMP = dose("p", "pump", "Pompa", "08:00", 5, 1);
    private static final Event PEN = dose("m", "manual", "Elle", "08:01", 3, null);

    @TempDir
    Path folder;

    private static Event dose(String id, String kind, String source, String time, double units, Integer sequence) {
        var at = "2026-12-23T" + time + ":00+03:00";
        return new Event("insulin", id, id, new Source(kind, source), at, at, "verified", "U", null, null, null,
                "bolus", "completed", null, units, null, null, null,
                sequence == null ? null : new PumpEvent("ORNEK-POMPA-1", sequence), null, null, null, null, null, null, null);
    }

    private static Event basal(String id, String source, String endsAt, Integer sequence) {
        var at = "2026-12-23T08:00:00+03:00";
        return new Event("insulin", id, id, new Source("pump", source), at, at, "verified", "U", null, null, null,
                "basal", "completed", null, 0.8, null, null, endsAt,
                sequence == null ? null : new PumpEvent("ORNEK-POMPA-1", sequence), null, null, null, null, null, null, null);
    }

    private static Event find(List<Event> events, String id) {
        return events.stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    private static Double total(List<Event> events) {
        return CareRules.summarize(events, DAY, CareRules.instant("2026-12-24T00:00:00+03:00")).total();
    }

    @Test
    void confirmedDoseIsCounted() {
        var before = CareRules.reconcile(List.of(PUMP, PEN));
        assertEquals("p", find(before, "m").possibleDuplicateOf());
        assertEquals(true, find(before, "m").separateConfirmable());
        assertEquals(5.0, total(before));

        for (var pair : List.of(SeparateDoses.of(PEN, PUMP), SeparateDoses.of(PUMP, PEN))) {
            var after = CareRules.reconcile(List.of(PUMP, PEN), List.of(pair));
            assertNull(find(after, "m").possibleDuplicateOf());
            assertEquals("p", find(after, "m").separateFrom());
            assertEquals(8.0, total(after));
        }
    }

    /** Pompa kaydı sonradan Loop kaydıyla birleşip görünen kimliği değiştirse de onay geçerlidir. */
    @Test
    void confirmationSurvivesMerge() {
        var loop = dose("l", "loop", "Loop", "08:00", 5, 1);
        var after = CareRules.reconcile(List.of(loop, PEN, PUMP), List.of(SeparateDoses.of(PEN, loop)));
        assertEquals("p", find(after, "m").separateFrom());
        assertEquals(8.0, total(after));
    }

    /** Onay yalnız o çift içindir: elle girilen dozun başka kaynaktaki kopyası yine sayılmaz. */
    @Test
    void confirmationDoesNotCoverThirdRecord() {
        var copy = dose("x", "manual", "Başka uygulama", "08:02", 3, null);
        var after = CareRules.reconcile(List.of(PUMP, PEN, copy), List.of(SeparateDoses.of(PEN, PUMP)));
        assertEquals("p", find(after, "x").possibleDuplicateOf());
        assertEquals(8.0, total(after));

        // İkisi de pompadan ayrı onaylansa bile birbirlerinin olası kopyasıdırlar.
        after = CareRules.reconcile(List.of(PUMP, PEN, copy), List.of(SeparateDoses.of(PEN, PUMP), SeparateDoses.of(copy, PUMP)));
        assertEquals("m", find(after, "x").possibleDuplicateOf());
        assertEquals("p", find(after, "x").separateFrom());
        assertEquals(8.0, total(after));
    }

    @Test
    void overlappingBasalAndCancelledCannotBeConfirmed() {
        var a = basal("a", "Pompa", "2026-12-23T09:00:00+03:00", 1);
        var b = basal("b", "Başka uygulama", "2026-12-23T09:00:00+03:00", null);
        var after = CareRules.reconcile(List.of(a, b), List.of(SeparateDoses.of(a, b)));
        assertEquals("a", find(after, "b").possibleDuplicateOf());
        assertNull(find(after, "b").separateConfirmable());
        assertEquals(0.8, total(after));

        after = CareRules.reconcile(List.of(PUMP, PEN.withStatus("cancelled")));
        assertEquals("p", find(after, "m").possibleDuplicateOf());
        assertNull(find(after, "m").separateConfirmable());
    }

    @Test
    void failedWriteChangesNothing() throws Exception {
        var store = TestStore.open(folder);
        var diary = store.diary("");
        store.db().sql("CREATE TRIGGER dolu BEFORE INSERT ON sealed_setting BEGIN SELECT RAISE(ABORT, 'disk dolu'); END").update();
        assertThrows(DataAccessException.class, () -> diary.confirmSeparate("elle-2001", "pump-2103"));
        assertEquals("pump-2103", find(diary.events(), "elle-2001").possibleDuplicateOf());
    }

    /** Onaylar önceden dosyadaydı; bir kez alınır, sonra geri alınan onay dosyadan geri gelmez. */
    @Test
    void takesOverConfirmationsFromTheOldFile() throws Exception {
        var pair = new SeparateDoses(ref("elle-2001"), ref("pump-2103"));
        var file = Files.writeString(folder.resolve("onay.json"), JsonMapper.builder().build().writeValueAsString(List.of(pair))).toString();
        var diary = TestStore.open(folder).diary(file);
        assertEquals("pump-2103", find(diary.events(), "elle-2001").separateFrom());
        diary.withdrawSeparate("elle-2001", "pump-2103");
        assertEquals("pump-2103", find(TestStore.open(folder).diary(file).events(), "elle-2001").possibleDuplicateOf());

        Files.writeString(folder.resolve("onay.json"), "bozuk");
        Files.createDirectory(folder.resolve("yeni"));
        assertThrows(JacksonException.class, () -> TestStore.open(folder.resolve("yeni")).diary(file));
    }

    private SeparateDoses.Ref ref(String id) throws Exception {
        Files.createDirectories(folder.resolve("ornek"));
        return SeparateDoses.Ref.of(find(TestStore.open(folder.resolve("ornek")).diary("").events(), id));
    }

    @Test
    void apiConfirmsKeepsAfterRestartAndWithdraws() throws Exception {
        var path = "insulin/elle-2001/separate-from/pump-2103";
        try (var server = start()) {
            assertEquals(30.3, dayTotal(server));
            assertEquals(404, send(server, "PUT", "insulin/yok/separate-from/pump-2103").statusCode());
            assertEquals(409, send(server, "PUT", "insulin/elle-2001/separate-from/pump-2100").statusCode());
            assertEquals(409, send(server, "PUT", "insulin/pump-2103/separate-from/elle-2001").statusCode());
            assertEquals(30.3, dayTotal(server));
            assertEquals(204, send(server, "PUT", path).statusCode());
            assertEquals(204, send(server, "PUT", path).statusCode());
            assertEquals(32.3, dayTotal(server));
        }
        try (var server = start()) {
            var view = view(server);
            assertEquals(32.3, view.summary().total());
            assertEquals("elle-2001", view.summary().lastBolusId());
            assertEquals(List.of(), view.summary().gaps().stream().map(Gap::code).toList());
            assertEquals(204, send(server, "DELETE", path).statusCode());
            assertEquals(30.3, dayTotal(server));
        }
        try (var server = start()) {
            assertEquals(30.3, dayTotal(server));
        }
    }

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(Application.class)
                .run("--server.port=0", "--separate-doses.file=" + folder.resolve("alt/onay.json"),
                "--diary.database=" + folder.resolve("alt/gunluk.db"),
                "--diary.key-file=" + folder.resolve("gunluk.key"));
    }

    private static Double dayTotal(ApplicationContext server) throws Exception {
        return view(server).summary().total();
    }

    private static Model.DayView view(ApplicationContext server) throws Exception {
        return JsonMapper.builder().build().readValue(send(server, "GET", "days/2026-12-22").body(), Model.DayView.class);
    }

    private static HttpResponse<String> send(ApplicationContext server, String method, String path) throws Exception {
        var port = server.getEnvironment().getProperty("local.server.port");
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path))
                    .method(method, HttpRequest.BodyPublishers.noBody()).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
