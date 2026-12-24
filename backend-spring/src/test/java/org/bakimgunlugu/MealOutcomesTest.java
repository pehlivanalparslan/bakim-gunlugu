package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.MealOutcomes.Bolus;
import org.bakimgunlugu.MealOutcomes.Meal;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.junit.jupiter.api.Test;

/** Öğün sonrası tepe, düşük ve bolus zamanının ne zaman hesaplandığı. Veri sentetiktir. */
class MealOutcomesTest {
    private static final Instant NOW = CareRules.instant("2026-12-23T20:00:00+03:00");
    private static final Instant NOON = CareRules.instant("2026-12-23T12:00:00+03:00");
    /** 60. dakikada 180'e çıkıp iner. */
    private static final IntUnaryOperator RISE = m -> m <= 0 ? 110 : Math.max(110, 180 - Math.abs(m - 60));

    private static Event meal(String id, Instant at, String name) {
        return new Event("meal", id, id, new Source("manual", "Elle"), CareRules.iso(at), CareRules.iso(at), "verified", "g", null, name, 40.0,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static Event bolus(String id, Instant at, String status, Double units) {
        return new Event("insulin", id, id, new Source("pump", "Pompa"), CareRules.iso(at), CareRules.iso(at), "verified", "U", null, null, null,
                "bolus", status, null, units, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** Öğünden 30 dakika önceden 4 saat sonrasına, 5 dakikada bir. */
    private static List<Reading> curve(Instant at, IntUnaryOperator value) {
        return IntStream.rangeClosed(-6, 48).map(i -> i * 5).mapToObj(m -> new Reading(at.plus(Duration.ofMinutes(m)), value.applyAsInt(m), "Sensör")).toList();
    }

    private static MealOutcomes outcomes(List<Reading> readings, Event... events) {
        return MealOutcomes.of(7, NOW, Target.GENERAL, readings, List.of(events), List.of());
    }

    private static Meal noon(List<Reading> readings, Event... events) {
        var all = new ArrayList<>(List.of(events));
        all.add(meal("a", NOON, "Pilav"));
        return outcomes(readings, all.toArray(Event[]::new)).meals().getFirst();
    }

    @Test
    void measuresRiseAndBolusLead() {
        var meal = noon(curve(NOON, RISE), bolus("b", NOON.minusSeconds(15 * 60), "completed", 4.0));
        assertEquals("measured", meal.state());
        assertEquals(110, meal.startMgDl());
        assertEquals(180, meal.peakMgDl());
        assertEquals(60, meal.peakMinute());
        assertEquals(70, meal.riseMgDl());
        assertEquals(new Bolus(4, 15), meal.bolus());
        assertNull(meal.lowestMgDl());
        assertEquals(List.of(), meal.notes());
        assertEquals(55, meal.points().size());
    }

    @Test
    void lateAndSplitBolusesAreSummed() {
        var meal = noon(curve(NOON, RISE), bolus("b", NOON.plusSeconds(10 * 60), "completed", 3.0), bolus("c", NOON.plusSeconds(40 * 60), "completed", 1.5));
        assertEquals(new Bolus(4.5, -10), meal.bolus());
    }

    @Test
    void unknownBolusIsNotGuessed() {
        assertTrue(noon(curve(NOON, RISE)).notes().getFirst().startsWith("Yakınında bolus kaydı yok"));
        // Bir saatten uzaktaki bolus ve öneri öğünün sayılmaz.
        var far = noon(curve(NOON, RISE), bolus("b", NOON.minusSeconds(61 * 60), "completed", 3.0), bolus("c", NOON, "recommended", null));
        assertNull(far.bolus());
        assertTrue(far.notes().getFirst().startsWith("Yakınında bolus kaydı yok"));
        var pending = noon(curve(NOON, RISE), bolus("b", NOON, "started", null));
        assertNull(pending.bolus());
        assertTrue(pending.notes().getFirst().startsWith("Miktarı bilinmeyen"));
    }

    @Test
    void lowAfterMealIsReportedUntilFourHours() {
        var meal = noon(curve(NOON, m -> m < 200 ? 110 : 62));
        assertEquals(62, meal.lowestMgDl());
        assertEquals(200, meal.lowestMinute());
        assertNull(noon(curve(NOON, m -> 70)).lowestMgDl());
    }

    @Test
    void nextMealCutsTheWindow() {
        var readings = curve(NOON, m -> m < 130 ? 120 : 250);
        var cut = outcomes(readings, meal("a", NOON, "Pilav"), meal("b", NOON.plusSeconds(120 * 60), "Meyve")).meals();
        assertEquals("b", cut.getFirst().id());
        assertEquals(120, cut.getLast().peakMgDl());
        var mixed = outcomes(readings, meal("a", NOON, "Pilav"), meal("b", NOON.plusSeconds(60 * 60), "Meyve")).meals().getLast();
        assertEquals("mixed", mixed.state());
        assertNull(mixed.riseMgDl());
    }

    @Test
    void missingReadingsGiveNoPeak() {
        var meal = noon(curve(NOON, RISE).stream().filter(r -> r.at().isBefore(NOON.plusSeconds(40 * 60)) || r.at().isAfter(NOON.plusSeconds(80 * 60))).toList());
        assertEquals("insufficient", meal.state());
        assertNull(meal.peakMgDl());
        assertEquals(110, meal.startMgDl());
        assertEquals("insufficient", noon(List.of()).state());
    }

    @Test
    void unfinishedMealHasNoPeak() {
        var at = NOW.minus(Duration.ofMinutes(100));
        var meal = outcomes(curve(at, RISE), meal("a", at, null)).meals().getFirst();
        assertEquals("ongoing", meal.state());
        assertNull(meal.riseMgDl());
        // Gelecekteki ölçüm gösterilmez.
        assertEquals(100, meal.points().getLast().minute());
    }

    @Test
    void unusualStartIsNoted() {
        assertTrue(noon(curve(NOON, m -> 220)).notes().getLast().contains("yüksekken"));
        assertTrue(noon(curve(NOON, m -> 65)).notes().getLast().contains("düşükken"));
    }

    @Test
    void secondSensorDoesNotMixIn() {
        var readings = new ArrayList<>(curve(NOON, RISE));
        for (var m = 0; m < 180; m += 15) readings.add(new Reading(NOON.plusSeconds(m * 60L + 30), 300, "Eski sensör"));
        assertEquals(180, noon(readings).peakMgDl());
    }

    @Test
    void comparesTimingOnlyWithEnoughMeals() {
        var readings = new ArrayList<Reading>();
        var events = new ArrayList<Event>();
        for (var i = 0; i < 10; i++) {
            var early = i % 2 == 0;
            var at = NOON.minus(Duration.ofHours(12L * (i + 1)));
            readings.addAll(curve(at, m -> m <= 0 ? 110 : early ? 140 : 200));
            events.add(meal("m" + i, at, early ? "Çorba" : "PİLAV "));
            events.add(bolus("b" + i, at.minusSeconds(early ? 900 : 0), "completed", 3.0));
        }
        var result = outcomes(readings, events.toArray(Event[]::new));
        assertNotNull(result.timing().early(), result.timing().text());
        assertEquals(30, result.timing().early().medianRiseMgDl());
        assertEquals(90, result.timing().late().medianRiseMgDl());
        assertEquals(new MealOutcomes.Same(5, 30), result.meals().get(0).same());
        var fewer = outcomes(readings, events.subList(0, 18).toArray(Event[]::new));
        assertNull(fewer.timing().early());
        assertTrue(fewer.timing().text().contains("5 ve 4"), fewer.timing().text());
    }

    @Test
    void periodStartsAtMidnight() {
        var first = CareRules.instant("2026-12-17T00:10:00+03:00");
        var meals = outcomes(List.of(), meal("a", first, "İçeride"), meal("b", first.minus(Duration.ofMinutes(20)), "Dışarıda")).meals();
        assertEquals(List.of("a"), meals.stream().map(Meal::id).toList());
    }
}
