package org.bakimgunlugu;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;

/** Örnek kipte raporların denenebilmesi için sentetik geçmiş. Aynı gün her zaman aynı ölçümleri verir. */
final class SampleGlucose {
    private SampleGlucose() {}

    /** Sonraki günlerin ölçümleri örnek kayıtlardadır (contract/sample-events.json). */
    private static final LocalDate LAST = LocalDate.parse("2026-12-19");
    private static final LocalDate FIRST = LAST.minusDays(170);

    static Glucose.Day day(LocalDate date) {
        var sources = new TreeMap<String, List<Glucose.Stored>>();
        if (!date.isBefore(FIRST) && !date.isAfter(LAST)) sources.put("Örnek sensör", readings(date));
        return new Glucose.Day(date.toString(), sources);
    }

    /**
     * Aynı günlerin öğünleri ve bolusları; ölçümlerdeki yükselişlere denk gelir. Çok yükselen öğünün bolusu geç yapılmıştır,
     * böylece öğün sonuçları denenebilir.
     */
    static List<Event> meals() {
        var result = new ArrayList<Event>();
        for (var date = LAST.minusDays(MEAL_DAYS - 1L); !date.isAfter(LAST); date = date.plusDays(1)) {
            // readings ile aynı sıra: yükseklikler tutsun.
            var random = new Random(date.toEpochDay() * 7919);
            int[] heights = {random.nextInt(50), random.nextInt(50), random.nextInt(80) * 5 / 8};
            for (var i = 0; i < 3; i++) {
                var menu = MENUS[i][(int) (date.toEpochDay() % MENUS[i].length)];
                var at = date.atTime(HOURS[i], 0).toInstant(CareRules.TURKEY);
                var id = "ornek-" + date + "-" + HOURS[i];
                var before = 18 - heights[i] / 2;
                result.add(new Event("meal", id, id, new Source("manual", "Elle giriş (örnek)"), CareRules.iso(at), CareRules.iso(at.plusSeconds(300)), "verified", "g",
                        null, menu.name(), (double) menu.carbs(), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
                var dose = CareRules.iso(at.minusSeconds(before * 60L));
                result.add(new Event("insulin", id + "-bolus", id + "-bolus", new Source("pump", "Örnek pompa"), dose, dose, "verified", "U",
                        null, null, null, "bolus", "completed", null, menu.carbs() / 10.0, null, null, null, null, null, null, null, null, null, null, null));
            }
        }
        return result;
    }

    private record Menu(String name, int carbs) {}

    private static final int MEAL_DAYS = 89;
    private static final int[] HOURS = {8, 13, 19};
    private static final Menu[][] MENUS = {
        {new Menu("Peynirli tost ve süt", 38), new Menu("Yulaf ezmesi", 42), new Menu("Yumurta, ekmek, domates", 30)},
        {new Menu("Okul yemeği: makarna ve yoğurt", 55), new Menu("Okul yemeği: köfte ve pilav", 58)},
        {new Menu("Mercimek çorbası ve pilav", 62), new Menu("Tavuk, bulgur, salata", 48), new Menu("Lahmacun ve ayran", 60), new Menu("Kuru fasulye, pilav, cacık", 60)},
    };

    private static List<Glucose.Stored> readings(LocalDate date) {
        var random = new Random(date.toEpochDay() * 7919);
        var breakfast = 45 + random.nextInt(50);
        var lunch = 35 + random.nextInt(50);
        var dinner = 80 + random.nextInt(80);
        var nightLow = random.nextInt(4) == 0 ? 55 + random.nextInt(15) : 0;
        // Bazı günlerde sensör değişimi: veri boşluğu.
        var gapStart = random.nextInt(9) == 0 ? 9 + random.nextInt(8) : 99;
        var midnight = date.atStartOfDay().toEpochSecond(CareRules.TURKEY);
        var result = new ArrayList<Glucose.Stored>();
        for (var minute = 0; minute < 1440; minute += 5) {
            var hour = minute / 60.0;
            if (hour >= gapStart && hour < gapStart + 3) continue;
            var value = 118 + hill(hour, 9, breakfast) + hill(hour, 14, lunch) + hill(hour, 20.5, dinner) - hill(hour, 3.5, nightLow)
                    + 5 * Math.sin(minute / 47.0) + random.nextInt(5) - 2;
            var at = midnight + minute * 60L;
            result.add(new Glucose.Stored(at, (int) Math.clamp(Math.round(value), 40L, 400L), at + 120));
        }
        return result;
    }

    private static double hill(double hour, double peak, double height) {
        return height * Math.exp(-Math.pow((hour - peak) / 1.4, 2));
    }
}
