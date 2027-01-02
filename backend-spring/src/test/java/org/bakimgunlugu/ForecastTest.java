package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** Değerler yalnız sınama içindir. */
class ForecastTest {
    private static final Instant NOW = CareRules.instant("2026-12-23T13:00:00+03:00");

    /** 10 g/ünite, 50 mg/dL/ünite, 6 saat. */
    private static DoseSettings settings(boolean automatic) {
        return new DoseSettings(List.of(new DoseSettings.Period("00:00", new BigDecimal(10), new BigDecimal(50))), 100, new BigDecimal(6), new BigDecimal("0.1"), new BigDecimal(15), automatic);
    }

    private static List<Reading> sensor(int value, double perMinute) {
        var result = new ArrayList<Reading>();
        for (var minute = 15; minute >= 0; minute -= 5) result.add(new Reading(NOW.minus(Duration.ofMinutes(minute)), (int) Math.round(value - perMinute * minute), "Sensör"));
        return result;
    }

    private static Event bolus(int minutesAgo, Double units) {
        var at = CareRules.iso(NOW.minus(Duration.ofMinutes(minutesAgo)));
        return new Event("insulin", "i" + minutesAgo, "i" + minutesAgo, new Source("manual", "Elle giriş"), at, at, "verified", "U", null, null, null, "bolus",
                units == null ? "unknown" : "completed", 3.0, units, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static Event meal(int minutesAgo, Double carbs) {
        var at = CareRules.iso(NOW.minus(Duration.ofMinutes(minutesAgo)));
        return new Event("meal", "m" + minutesAgo, "m", new Source("manual", "Elle giriş"), at, at, "verified", null, null, "Yemek", carbs, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, true);
    }

    private static Forecast forecast(List<Reading> readings, DoseSettings settings, Event... events) {
        return Forecast.of(NOW, readings, List.of(events), settings, List.of());
    }

    private static int end(Forecast forecast) {
        return forecast.points().getLast().mgDl();
    }

    @Test
    void etkenYoksaYonYirmiDakikadaSoner() {
        var forecast = forecast(sensor(150, 1), settings(false));
        assertEquals("records", forecast.method());
        assertEquals(12, forecast.points().size());
        assertEquals(155, forecast.points().getFirst().mgDl());
        assertEquals(160, forecast.points().get(3).mgDl());
        assertEquals(160, end(forecast));
        assertTrue(forecast.missing().isEmpty());
    }

    @Test
    void insulinDusururKarbonhidratYukseltir() {
        var flat = sensor(200, 0);
        assertTrue(end(forecast(flat, settings(false), bolus(60, 2.0))) < 180);
        assertTrue(end(forecast(flat, settings(false), meal(20, 40.0))) > 240);
        // 40 g ile 4 ünite birbirini götürür; karbonhidrat insülinden hızlıdır.
        var both = end(forecast(flat, settings(false), meal(60, 40.0), bolus(60, 4.0)));
        assertTrue(both > 150 && both < 250, "" + both);
    }

    @Test
    void aralikZamanlaVeEtkiyleGenisler() {
        var quiet = forecast(sensor(200, 0), settings(false)).points();
        var busy = forecast(sensor(200, 0), settings(false), meal(20, 40.0)).points();
        for (var i = 1; i < quiet.size(); i++) assertTrue(quiet.get(i).high() - quiet.get(i).low() > quiet.get(i - 1).high() - quiet.get(i - 1).low());
        assertTrue(busy.getLast().mgDl() - busy.getLast().low() > 1.5 * (quiet.getLast().mgDl() - quiet.getLast().low()));
    }

    /** Kayıt belirsizse insülin yokmuş gibi bir saatlik çizgi çizilmez. */
    @Test
    void belirsizKayittaYalnizYonKullanilir() {
        var readings = sensor(150, 1);
        for (var forecast : List.of(forecast(readings, null), forecast(readings, settings(true)), forecast(readings, settings(false), bolus(60, null)),
                forecast(readings, settings(false), meal(60, null)), Forecast.of(NOW, readings, List.of(), settings(false), List.of("Pompa kayıtları geride.")))) {
            assertEquals("trend", forecast.method());
            assertEquals(6, forecast.points().size());
            assertEquals(1, forecast.missing().size(), forecast.missing().toString());
            assertEquals(1, forecast.used().size());
        }
        // Öğün bütünüyle emildiyse yazılmamış olması çizgiyi değiştirmez.
        assertEquals("records", forecast(readings, settings(false), meal(300, null)).method());
    }

    @Test
    void emilmeEgrisiSifirdanBireCikar() {
        assertEquals(0, Forecast.absorbed(Duration.ofMinutes(10)));
        assertEquals(1, Forecast.absorbed(Duration.ofMinutes(190)), 1e-9);
        var before = 0.0;
        for (var minute = 11; minute <= 190; minute++) {
            var now = Forecast.absorbed(Duration.ofMinutes(minute));
            assertTrue(now > before && now - before < 0.01, "" + minute);
            before = now;
        }
    }

    /** Telefonlar da aynı örneklerle sınanır. */
    @Test
    void ortakOrneklerTelefonlarlaAyni() throws Exception {
        for (var c : new JsonMapper().readTree(Files.readString(Path.of("../contract/forecast-cases.json")))) {
            var readings = new ArrayList<Reading>();
            for (var r : c.get("readings")) readings.add(new Reading(NOW.minus(Duration.ofMinutes(r.get(0).asInt())), r.get(1).asInt(), "Sensör"));
            var points = new ArrayList<List<Integer>>();
            for (var p : c.get("points")) points.add(List.of(p.get(0).asInt(), p.get(1).asInt(), p.get(2).asInt(), p.get(3).asInt()));
            var forecast = forecast(readings, null);
            assertEquals(points, forecast.points().stream().map(p -> List.of(p.minutes(), p.mgDl(), p.low(), p.high())).toList(), c.get("name").asString());
        }
    }

    @Test
    void adresIzinVeKayitsizYanit(@TempDir Path folder) {
        try (var server = new PersonalServer(folder)) {
            var empty = server.owner().ok("GET", "forecast", null).json();
            assertEquals("none", empty.get("method").asString());
            assertEquals(1, empty.get("missing").size());
            assertNull(empty.get("start"));
            assertEquals(401, server.phone().send("GET", "forecast", null).status());
        }
    }
}
