package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.bakimgunlugu.CareModel.CareRecord;
import org.bakimgunlugu.DoseEstimate.Change;
import org.bakimgunlugu.DoseEstimate.Changes;
import org.bakimgunlugu.DoseEstimate.Previous;
import org.bakimgunlugu.DoseEstimate.Row;
import org.bakimgunlugu.DoseSettings.Period;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Gerçek oranları bilinen sentetik bir kişinin kayıtlarından oranların bulunması ve değer verilmeyen durumlar. */
class DoseEstimateTest {
    static final Instant NOW = CareRules.instant("2026-12-23T20:00:00+03:00");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-23");
    private static final Duration ACTION = Duration.ofHours(6);
    private static final double RATIO = 8, FACTOR = 40;

    /** Şekeri kayıtlardaki yemek ve insülinden üretir: karbonhidrat 3 saatte emilir, insülin uygulamadaki eğriyle etki eder. */
    static final class Child {
        final List<Event> events = new ArrayList<>();
        final List<Reading> readings = new ArrayList<>();
        final List<CareRecord> care = new ArrayList<>();
        final List<Instant> unrecorded = new ArrayList<>();
        final List<PumpGaps.Gap> pumpGaps = new ArrayList<>();
        Previous previous;

        void meal(int daysAgo, String time, double carbs, double units, int start, double ratio) {
            var at = at(daysAgo, time);
            events.add(eaten(at, carbs));
            events.add(bolus(at, units, "Pompa"));
            follow(at, start, m -> carbs / ratio * FACTOR * Math.min(1, m / 180.0) - units * FACTOR * acted(m));
        }

        void correction(int daysAgo, String time, double units, int start, double factor) {
            var at = at(daysAgo, time);
            events.add(bolus(at, units, "Pompa"));
            follow(at, start, m -> -units * factor * acted(m));
        }

        private void follow(Instant at, int start, java.util.function.IntToDoubleFunction change) {
            for (var m = -10; m <= 255; m += 5) {
                readings.add(new Reading(at.plus(Duration.ofMinutes(m)), (int) Math.round(start + change.applyAsDouble(Math.max(0, m))), "Sensör"));
            }
        }

        DoseEstimate estimate(DoseSettings settings) {
            return DoseEstimate.of(NOW, readings, events, settings, previous, care, true, unrecorded, pumpGaps);
        }
    }

    static double acted(int minutes) {
        return 1 - NowAdvice.remaining(Duration.ofMinutes(minutes), ACTION);
    }

    static Instant at(int daysAgo, String time) {
        return CareRules.instant(TODAY.minusDays(daysAgo) + "T" + time + ":00+03:00");
    }

    static Event eaten(Instant at, Double carbs) {
        var id = "ogun-" + at;
        return new Event("meal", id, id, new Source("manual", "Elle"), CareRules.iso(at), CareRules.iso(at), "verified", "g", null, "Deneme öğünü", carbs,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    static Event bolus(Instant at, Double units, String source) {
        var id = "doz-" + at;
        return new Event("insulin", id, id, new Source(source.equals("Loop") ? "loop" : "pump", source), CareRules.iso(at), CareRules.iso(at), "verified", "U", null, null, null,
                "bolus", "completed", null, units, null, null, null, null, null, null, null, null, null, null, null);
    }

    static Event longActing(Instant at) {
        var id = "uzun-" + at;
        return new Event("insulin", id, id, new Source("manual", "Elle giriş"), CareRules.iso(at), CareRules.iso(at), "verified", "U", null, null, null,
                "longActing", "completed", null, 14.0, null, null, null, null, null, null, null, null, null, null, true);
    }

    static CareRecord care(String record) {
        return JsonMapper.builder().build().readValue(record, CareRecord.class);
    }

    static DoseSettings settings(double grams, double factor) {
        return new DoseSettings(List.of(new Period("00:00", BigDecimal.valueOf(grams), BigDecimal.valueOf(factor))), 110, new BigDecimal(6), new BigDecimal("0.1"), BigDecimal.TEN, false);
    }

    /** Altı gün: kahvaltıda doz az gelir, gece düzeltmesi olağandır. */
    private static Child child() {
        var child = new Child();
        for (var day = 1; day <= 6; day++) {
            child.meal(day, "08:00", 40 + day, 4 + day * 0.1, 110 + day, RATIO);
            child.correction(day, "23:00", 2, 220 + day * 5, FACTOR);
        }
        return child;
    }

    private static Row row(DoseEstimate estimate, String id) {
        return estimate.rows().stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }

    private static void same(double expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "Beklenen " + expected + ", çıkan " + actual);
    }

    /** Aynı dozu iki kişi yazarsa insülin iki katı görünür ve oran yarıya inerdi. */
    @Test
    void doseWrittenTwiceDoesNotSuggestMoreInsulin() {
        var child = child();
        var written = new ArrayList<Event>();
        for (var e : child.events) {
            if (!"insulin".equals(e.type())) {
                written.add(e);
                continue;
            }
            for (var who : List.of("anne", "baba")) {
                written.add(new Event("insulin", who + e.id(), who + e.id(), new Source("manual", "Elle giriş"), e.effectiveAt(), e.effectiveAt(), "verified", "U", null, null, null,
                        "bolus", "completed", null, e.deliveredUnits(), null, null, null, null, null, null, null, null, null, null, true));
            }
        }
        child.events.clear();
        child.events.addAll(CareRules.reconcile(written));
        var estimate = child.estimate(settings(RATIO, FACTOR));
        assertTrue(estimate.rows().stream().allMatch(r -> r.offer() == null), estimate.rows().toString());
        assertNull(row(estimate, "carbs-06:00").value());
    }

    @Test
    void findsTheRatiosBehindTheRecords() {
        var estimate = child().estimate(null);
        var carbs = row(estimate, "carbs-06:00");
        assertEquals(RATIO, carbs.value().doubleValue(), 0.3);
        assertEquals(FACTOR, row(estimate, "correction-17:00").value().doubleValue(), 1.5);
        assertEquals(6, carbs.records().size());
        assertNull(carbs.offer(), "Ayar yokken uygulanacak değer değil, forma taşınacak değer vardır");
        assertEquals(4, estimate.draft().size());
        assertNotNull(estimate.draft().get(1).gramsPerUnit());
        assertNull(estimate.draft().get(2).gramsPerUnit(), "Kaydı olmayan saat boş kalır");
    }

    /** Kahvaltı ve düzeltmeyle aynı anda yapılan uzun etkili doz ne öğün dozu sayılır ne de o kayıtları eler. */
    @Test
    void longActingInsulinChangesNothing() {
        var child = child();
        var expected = child.estimate(settings(RATIO, FACTOR)).rows();
        for (var day = 1; day <= 6; day++) for (var time : List.of("08:00", "23:05")) child.events.add(longActing(at(day, time)));
        assertEquals(expected, child.estimate(settings(RATIO, FACTOR)).rows());
    }

    @Test
    void offersAtMostTenPercentAtOnce() {
        var estimate = child().estimate(settings(12, 40));
        var carbs = row(estimate, "carbs-06:00");
        same(11, carbs.offer());
        assertTrue(carbs.text().contains("doz artar") && carbs.text().contains("%10"), carbs.text());
        assertNull(row(estimate, "correction-17:00").offer(), "Ayar kayıtlarla uyumlu");
        assertTrue(row(estimate, "correction-17:00").text().contains("uyumlu"));
        // Daha az insülin yönünde de aynı sınır.
        same(5.5, row(child().estimate(settings(5, 40)), "carbs-06:00").offer());
        assertNull(row(child().estimate(settings(8, 40)), "carbs-06:00").offer());
    }

    @Test
    void neverOffersMoreInsulinWhereLowsHappened() {
        var child = child();
        for (var day = 7; day <= 8; day++) child.meal(day, "08:00", 40, 9, 110, RATIO);
        var stronger = row(child.estimate(settings(12, 40)), "carbs-06:00");
        assertNull(stronger.value());
        assertNull(stronger.offer());
        assertTrue(stronger.text().contains("70'in altına"), stronger.text());
        assertNull(row(child.estimate(null), "carbs-06:00").value());
        assertNotNull(row(child.estimate(settings(5, 40)), "carbs-06:00").offer(), "Daha az insülin yönü engellenmez");
    }

    @Test
    void lowCountsEvenWhenItsTreatmentIsWrittenAsMeal() {
        var child = child();
        for (var day = 7; day <= 8; day++) {
            child.meal(day, "08:00", 40, 9, 110, RATIO);
            child.events.add(eaten(at(day, "10:00"), 15.0));
        }
        assertNull(row(child.estimate(settings(12, 40)), "carbs-06:00").offer());
    }

    @Test
    void needsEnoughRecordsFromDifferentDays() {
        var child = new Child();
        for (var day = 1; day <= 4; day++) child.meal(day, "08:00", 40, 4, 110, RATIO);
        var carbs = row(child.estimate(settings(12, 40)), "carbs-06:00");
        assertNull(carbs.value());
        assertTrue(carbs.text().contains("şu an 4 var"), carbs.text());
        assertTrue(row(child.estimate(null), "carbs-06:00").text().contains("İDF gerekir"));

        var twoDays = new Child();
        for (var day = 1; day <= 2; day++) for (var time : List.of("00:30", "09:30", "14:00")) twoDays.correction(day, time, 2, 230, FACTOR);
        assertNull(row(twoDays.estimate(null), "correction-all").value());
    }

    @Test
    void usesWholeDayFactorWhenHoursHaveTooFewCorrections() {
        var child = new Child();
        for (var day = 1; day <= 3; day++) for (var time : List.of("02:00", "14:00")) child.correction(day, time, 2, 230, FACTOR);
        var estimate = child.estimate(settings(10, 60));
        var factor = row(estimate, "correction-all");
        same(54, factor.offer());
        var next = estimate.apply(new Changes(List.of(new Change("correction-all", new BigDecimal(60), new BigDecimal(54)))), settings(10, 60));
        assertEquals(1, next.periods().size(), "Bütün günün değeri değişince gün bölünmez");
        same(54, next.periods().getFirst().mgDlPerUnit());
    }

    @Test
    void refusesRecordsThatDisagree() {
        var child = new Child();
        for (var day = 1; day <= 6; day++) child.meal(day, "08:00", 40, 4, 110, day % 2 == 0 ? 5 : 14);
        var carbs = row(child.estimate(settings(8, 40)), "carbs-06:00");
        assertNull(carbs.value());
        assertTrue(carbs.text().contains("birbirinden çok farklı"), carbs.text());
    }

    @Test
    void skipsRecordsWhoseCauseIsUnclear() {
        assertEquals(6, row(child().estimate(null), "carbs-06:00").records().size());
        var spoiled = Stream.<java.util.function.Consumer<Child>>of(
                c -> c.events.add(eaten(at(1, "10:30"), 20.0)),
                c -> c.events.add(eaten(at(1, "06:30"), 20.0)),
                c -> c.events.add(eaten(at(1, "08:10"), null)),
                c -> c.events.add(bolus(at(1, "09:30"), 1.0, "Pompa")),
                c -> c.events.add(bolus(at(1, "06:00"), null, "Pompa")),
                c -> c.events.add(bolus(at(1, "05:00"), 0.1, "Loop")),
                c -> c.unrecorded.add(at(1, "07:00")),
                c -> c.care.add(care("{\"id\":\"e\",\"kind\":\"exercise\",\"at\":\"" + CareRules.iso(at(1, "09:00")) + "\",\"name\":\"Koşu\",\"minutes\":30}")),
                c -> c.care.add(care("{\"id\":\"k\",\"kind\":\"ketone\",\"at\":\"" + CareRules.iso(at(1, "12:00")) + "\",\"ketoneMmolL\":1.2}")),
                c -> c.care.add(care("{\"id\":\"h\",\"kind\":\"hypo\",\"at\":\"" + CareRules.iso(at(1, "10:00")) + "\"}")),
                c -> c.readings.removeIf(r -> r.at().isAfter(at(1, "09:00")) && r.at().isBefore(at(1, "10:00")))).toList();
        for (var i = 0; i < spoiled.size(); i++) {
            var child = child();
            spoiled.get(i).accept(child);
            assertEquals(5, row(child.estimate(null), "carbs-06:00").records().size(), "Durum " + i);
        }
    }

    @Test
    void foodsWrittenTogetherAreOneMeal() {
        var child = child();
        for (var day = 1; day <= 6; day++) child.events.add(eaten(at(day, "08:10"), 10.0));
        var records = row(child.estimate(null), "carbs-06:00").records();
        assertEquals(6, records.size());
        assertEquals(56, records.getLast().carbsG());
    }

    @Test
    void unexplainedRiseIsNotReadAsWeakInsulin() {
        var child = child();
        child.readings.replaceAll(r -> r.at().isAfter(at(2, "23:00").plus(Duration.ofHours(2))) && r.at().isBefore(at(1, "04:00")) ? new Reading(r.at(), r.mgDl() + 80, r.source()) : r);
        var estimate = child.estimate(null);
        assertEquals(5, row(estimate, "correction-17:00").records().size());
        assertTrue(estimate.skipped().stream().anyMatch(s -> s.text().contains("yazılmamış yemek")));
    }

    @Test
    void hiddenCareRecordsStillCountButAreNotNamed() {
        var child = child();
        child.care.add(care("{\"id\":\"e\",\"kind\":\"exercise\",\"at\":\"" + CareRules.iso(at(1, "09:00")) + "\",\"name\":\"Koşu\",\"minutes\":30}"));
        var estimate = DoseEstimate.of(NOW, child.readings, child.events, null, null, child.care, false, List.of(), List.of());
        assertEquals(5, row(estimate, "carbs-06:00").records().size());
        assertTrue(estimate.skipped().stream().noneMatch(s -> s.text().contains("Egzersiz")));
    }

    @Test
    void givesNothingForAutomaticSystems() {
        var old = settings(12, 40);
        var estimate = child().estimate(new DoseSettings(old.periods(), 110, old.actionHours(), old.stepUnits(), old.maxUnits(), true));
        assertNotNull(estimate.blocked());
        assertTrue(estimate.rows().isEmpty());
    }

    @Test
    void waitsThreeDaysAfterAChange() {
        var child = child();
        child.previous = new Previous(CareRules.iso(NOW.minus(Duration.ofDays(2))), settings(13, 40).periods());
        var carbs = row(child.estimate(settings(12, 40)), "carbs-06:00");
        assertNotNull(carbs.value());
        assertNull(carbs.offer());
        child.previous = new Previous(CareRules.iso(NOW.minus(Duration.ofDays(3))), settings(13, 40).periods());
        assertNotNull(row(child.estimate(settings(12, 40)), "carbs-06:00").offer());
    }

    @Test
    void appliesOnlyWhatWasChosenAndSeen() {
        var settings = settings(12, 40);
        var estimate = child().estimate(settings);
        var next = estimate.apply(new Changes(List.of(new Change("carbs-06:00", new BigDecimal(12), new BigDecimal(11)))), settings);
        assertEquals(List.of("00:00", "06:00", "11:00", "17:00"), next.periods().stream().map(Period::from).toList());
        assertEquals(List.of(12.0, 11.0, 12.0, 12.0), next.periods().stream().map(p -> p.gramsPerUnit().doubleValue()).toList());
        assertTrue(next.periods().stream().allMatch(p -> p.mgDlPerUnit().intValue() == 40));
        next.check();
        for (var stale : List.of(new Change("carbs-06:00", new BigDecimal(12), new BigDecimal(8)), new Change("carbs-06:00", new BigDecimal(13), new BigDecimal(11)),
                new Change("carbs-11:00", new BigDecimal(12), new BigDecimal(11)))) {
            assertThrows(ResponseStatusException.class, () -> estimate.apply(new Changes(List.of(stale)), settings));
        }
        assertThrows(ResponseStatusException.class, () -> estimate.apply(new Changes(List.of()), settings));
    }

    /** Pompanın o gün ne verdiği bilinmiyorsa o günün kayıtlarından insülin etkisi hesaplanmaz. */
    @Test
    void missingPumpRecordsAreNotReadAsNoInsulin() {
        var child = child();
        child.pumpGaps.add(new PumpGaps.Gap(at(3, "10:00"), at(1, "22:00")));
        var estimate = child.estimate(null);
        assertEquals(3, row(estimate, "correction-all").records().size(), "Boşluğa denk gelen gün ve hemen öncesi sayılmaz");
        assertTrue(estimate.skipped().stream().anyMatch(s -> s.text().startsWith("Pompa kayıtları eksik")), estimate.skipped().toString());
    }
}
