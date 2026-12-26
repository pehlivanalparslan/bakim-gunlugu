package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.junit.jupiter.api.Test;

/** Rapor hesapları ve önerilerin ne zaman çıktığı. Veri sentetiktir. */
class ReportTest {
    /** Son gün de tam olsun diye gece yarısından hemen önce. */
    private static final Instant NOW = CareRules.instant("2026-12-23T23:59:59+03:00");

    /** Son günlerin her 5 dakikası; değer günün dakikasına göredir. */
    private static List<Reading> days(int count, IntUnaryOperator valueAtMinute) {
        return days(count, 5, valueAtMinute);
    }

    private static List<Reading> days(int count, int step, IntUnaryOperator valueAtMinute) {
        var result = new ArrayList<Reading>();
        var start = CareRules.instant("2026-12-24T00:00:00+03:00").minus(Duration.ofDays(count));
        for (var minute = 0; minute < count * 1440; minute += step) {
            result.add(new Reading(start.plus(Duration.ofMinutes(minute)), valueAtMinute.applyAsInt(minute % 1440), "Sensör"));
        }
        return result;
    }

    private static Report report(int days, List<Reading> readings) {
        return Report.of(days, NOW, Target.GENERAL, readings, List.of());
    }

    private static Report.Band band(Report report, String code) {
        return report.bands().stream().filter(b -> b.code().equals(code)).findFirst().orElseThrow();
    }

    private static Advice.Item advice(Report report, String kind) {
        return report.advice().stream().filter(a -> a.kind().equals(kind)).findFirst().orElse(null);
    }

    @Test
    void sharesTimeBetweenBands() {
        // Günde 6 saat yüksek (200), 18 saat aralıkta.
        var report = report(14, days(14, m -> m < 360 ? 200 : 100));
        assertEquals(100, report.coveragePercent(), .1);
        assertEquals(14, report.daysWithData());
        assertEquals(75, band(report, "IN_RANGE").percent(), .1);
        assertEquals(25, band(report, "HIGH").percent(), .1);
        assertEquals(14 * 360, band(report, "HIGH").minutes(), 3);
        assertEquals(125, report.averageMgDl(), .1);
        assertEquals(3.31 + .02392 * 125, report.estimatedA1cPercent(), .06);
        assertEquals(24, report.hours().size());
        assertEquals(200, report.hours().getFirst().median());
        assertEquals(100, report.hours().getLast().median());
        assertEquals(14, report.daily().size());
    }

    @Test
    void countsEpisodes() {
        // Her gün: 20 dakika düşük, 10 dakika aralıkta, 20 dakika düşük = tek dönem; öğleden sonra ayrı bir dönem; akşam 10 dakikalık düşük sayılmaz.
        IntUnaryOperator day = m -> m >= 120 && m < 140 || m >= 150 && m < 170 || m >= 800 && m < 830 || m >= 1200 && m < 1210 ? 60 : m >= 600 && m < 700 ? 220 : 100;
        var report = report(7, days(7, day));
        assertEquals(14, report.lowEpisodes());
        assertEquals(7, report.highEpisodes());
        assertEquals(50, report(14, days(14, m -> m < 720 ? 50 : 150)).deviationMgDl(), .1);
        assertNull(report(7, List.of()).lowEpisodes());
        // Uzun boşluğun iki yanı aynı dönem sayılmaz.
        var gap = days(1, m -> 60).stream().filter(r -> r.at().atOffset(CareRules.TURKEY).getHour() != 5).toList();
        assertEquals(2, report(1, gap).lowEpisodes());
    }

    @Test
    void limitsBelongToRange() {
        assertEquals(100, band(report(7, days(7, m -> m < 720 ? 70 : 180)), "IN_RANGE").percent());
        var edges = report(7, days(7, m -> m < 360 ? 53 : m < 720 ? 54 : m < 1080 ? 250 : 251));
        for (var code : List.of("VERY_LOW", "LOW", "HIGH", "VERY_HIGH")) assertEquals(25, band(edges, code).percent(), .1);
    }

    @Test
    void personalTargetMovesBands() {
        var report = Report.of(7, NOW, new Target(80, 140, 50), days(7, m -> m < 720 ? 75 : 150), List.of());
        assertEquals(0, band(report, "IN_RANGE").percent());
        assertEquals(50, band(report, "LOW").percent(), .1);
        assertEquals(79, band(report, "LOW").toMgDl());
        assertEquals(141, band(report, "HIGH").fromMgDl());
    }

    @Test
    void missingTimeIsNotCounted() {
        // Her günün yalnız ilk yarısı ölçülmüş.
        var half = days(14, m -> 100).stream().filter(r -> r.at().atOffset(CareRules.TURKEY).getHour() < 12).toList();
        var report = report(14, half);
        assertEquals(50, report.coveragePercent(), .3);
        assertEquals(100, band(report, "IN_RANGE").percent());
        assertEquals(14 * 720, report.measuredMinutes(), 40);
        assertNull(report.estimatedA1cPercent(), "Az veriyle A1c tahmini verilmez");
        assertEquals(12, report.hours().size());
        assertNotNull(advice(report, "DATA"));
        assertNull(advice(report, "GOAL"));
    }

    @Test
    void emptyReportHasNoZeros() {
        var report = report(30, List.of());
        assertEquals(0, report.measuredMinutes());
        assertTrue(report.bands().isEmpty());
        assertNull(report.averageMgDl());
        assertNull(report.daily().getFirst().inRangePercent());
        assertEquals("DATA", report.advice().getFirst().kind());
        assertEquals(1, report.advice().size());
    }

    @Test
    void denseOrDoubledReadingsDoNotWeighMore() {
        // İlk 12 saat dakikada bir 100, sonra 15 dakikada bir 200: süreler eşittir.
        var mixed = new ArrayList<>(days(14, 1, m -> 100).stream().filter(r -> r.at().atOffset(CareRules.TURKEY).getHour() < 12).toList());
        mixed.addAll(days(14, 15, m -> 200).stream().filter(r -> r.at().atOffset(CareRules.TURKEY).getHour() >= 12).toList());
        assertEquals(50, band(report(14, mixed), "IN_RANGE").percent(), 1);
        assertTrue(report(14, mixed).coveragePercent() > 98);
        // Aynı sensör iki kaynaktan gelirse süre iki kez sayılmaz.
        var twice = new ArrayList<>(days(7, m -> m < 720 ? 100 : 200));
        for (var r : List.copyOf(twice)) twice.add(new Reading(r.at().plusSeconds(20), r.mgDl(), "Nightscout"));
        var report = report(7, twice);
        assertEquals(7 * 1440, report.measuredMinutes(), 5);
        assertEquals(50, band(report, "IN_RANGE").percent(), .2);
        assertEquals(2, report.sources().size());
    }

    @Test
    void comparesOnlyWithWellMeasuredPeriod() {
        assertNull(report(7, days(7, m -> 100)).previous());
        var readings = new ArrayList<>(days(7, m -> 100));
        days(14, m -> 200).stream().filter(r -> r.at().isBefore(NOW.minus(Duration.ofDays(7)))).forEach(readings::add);
        assertEquals(0, report(7, readings).previous().inRangePercent());
    }

    @Test
    void lowsComeBeforeHighsInAdvice() {
        var report = report(14, days(14, m -> m >= 180 && m < 240 ? 60 : m >= 1140 && m < 1380 ? 230 : 110));
        assertEquals("LOW", report.advice().getFirst().kind());
        assertTrue(report.advice().getFirst().title().startsWith("Gece"));
        assertTrue(report.advice().getFirst().finding().contains("14 günden 14"));
        assertTrue(report.advice().getFirst().action().contains("azaltma"));
        var high = advice(report, "HIGH");
        assertTrue(high.title().startsWith("Akşam"));
        assertTrue(high.action().startsWith("Önce yukarıdaki düşükleri çözün."));
    }

    /** Aynı dilimde hem düşük hem yüksek varsa insülini artırma yönünde öneri verilmez. */
    @Test
    void neverSuggestsMoreInsulinWhereLowsHappen() {
        var report = report(14, days(14, m -> m >= 1080 && m < 1110 ? 60 : m >= 1140 ? 230 : 110));
        assertNotNull(advice(report, "LOW"));
        assertNull(advice(report, "HIGH"));
    }

    @Test
    void tellsRisingNightFromHighEvening() {
        var rising = advice(report(14, days(14, m -> m < 360 ? 120 + m / 3 : 120)), "HIGH");
        assertTrue(rising.action().startsWith("Bazal bu saatlere az"), rising.action());
        var alreadyHigh = advice(report(14, days(14, m -> m < 360 ? 230 : 120)), "HIGH");
        assertTrue(alreadyHigh.action().startsWith("Bazalı değiştirmeden önce"), alreadyHigh.action());
    }

    @Test
    void fewDaysMakeNoPattern() {
        var report = report(14, days(4, m -> m < 360 ? 60 : 230));
        assertNull(advice(report, "HIGH"));
        assertNull(advice(report, "LOW"));
        assertNotNull(advice(report, "DATA"));
    }

    @Test
    void adviceUsesOnlyLastTwoWeeks() {
        var readings = new ArrayList<>(days(14, m -> 110));
        days(90, m -> 230).stream().filter(r -> r.at().isBefore(NOW.minus(Duration.ofDays(14)))).forEach(readings::add);
        var report = report(90, readings);
        assertEquals(14, report.adviceDays());
        assertNull(advice(report, "HIGH"));
        assertEquals("Hedefe ulaşıldı", advice(report, "GOAL").title());
    }

    @Test
    void countsMealsThatPassLimit() {
        var meals = new ArrayList<Event>();
        for (var day = 10; day <= 23; day++) {
            meals.add(new Event("meal", "m" + day, "m" + day, new Source("manual", "Elle giriş"), "2026-12-" + day + "T19:00:00+03:00",
                    "2026-12-" + day + "T19:00:00+03:00", "verified", "g", null, "Yemek", 50.0, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, true));
        }
        var report = Report.of(14, NOW, Target.GENERAL, days(14, m -> m >= 1170 ? 230 : 110), meals);
        assertTrue(advice(report, "HIGH").finding().contains("14 öğünden 14"), advice(report, "HIGH").finding());
    }

    @Test
    void goalSaysHowMuchIsMissing() {
        // 12 saat aralıkta: %50; %70 için günde 4 saat 48 dakika gerekir.
        var goal = advice(report(14, days(14, m -> m < 720 ? 110 : 230)), "GOAL");
        assertEquals("Hedefe günde 4 saat 48 dakika kaldı", goal.title());
        assertFalse(goal.finding().contains("null"));
    }

    @Test
    void textsReadWell() {
        report(14, days(14, m -> m >= 180 && m < 240 ? 60 : m >= 1140 && m < 1380 ? 230 : 110)).advice()
                .forEach(a -> assertFalse((a.title() + a.finding() + a.action()).matches(".*(%s|%d|%%|null|NaN).*"), a.toString()));
    }
}
