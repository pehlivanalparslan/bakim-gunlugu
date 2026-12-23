package org.bakimgunlugu;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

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
