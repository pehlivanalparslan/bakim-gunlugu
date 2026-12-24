package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Source;
import org.junit.jupiter.api.Test;

class DayOverviewTest {
    private static final Instant NOW = CareRules.instant("2026-12-23T14:00:00+03:00");

    /** Bilinmeyen karbonhidrat sıfır sayılmaz: toplama girmez ve kaç öğün olduğu söylenir. */
    @Test
    void unknownCarbsAreCountedApart() {
        assertEquals(new DayOverview(0, null, null, null, 3, 45.3, 1), of(meal("08:00", "Kahvaltı", 45.1), meal("12:00", "Elma", null), meal("13:00", "Süt", 0.2)));
        assertEquals(new DayOverview(0, null, null, null, 1, null, 1), of(meal("12:00", "Elma", null)));
        assertEquals(new DayOverview(0, null, null, null, 0, null, 0), of());
    }

    /** Sık ölçülen yarım saat, seyrek ölçülen yarım saatten ağır basmaz; parmak ucu ve gelecekteki ölçüm katılmaz. */
    @Test
    void averageIsWeightedByTime() {
        var overview = of(sensor("sensor", "10:00", 100), sensor("sensor", "10:10", 100), sensor("sensor", "10:20", 200), sensor("sensor", "10:22", 200),
                sensor("sensor", "10:24", 200), sensor("fingerstick", "10:30", 400), sensor("sensor", "14:01", 300));
        assertEquals(5, overview.readings());
        assertEquals(100, overview.lowestMgDl());
        assertEquals(200, overview.highestMgDl());
        assertEquals(true, overview.averageMgDl() < 160, () -> "Ortalama " + overview.averageMgDl());
    }

    @Test
    void frequentMealsUseTheLatestKnownCarbs() {
        var events = List.of(meal("08:00", "Yulaf  ezmesi", 40.0), meal("09:00", "yulaf ezmesi", 35.0), meal("10:00", "Yulaf ezmesi", null), meal("11:00", "Elma", 15.0),
                meal("12:00", "Ayran", null), meal("13:00", "Ayran", null), meal("14:01", "Elma", 15.0));
        assertEquals(List.of(new FrequentMeals.Meal("Yulaf ezmesi", 35.0, 3), new FrequentMeals.Meal("Ayran", null, 2)), FrequentMeals.of(events, NOW));
        assertEquals(List.of(), FrequentMeals.of(events, NOW.plusSeconds(31 * 86400L)));
    }

    private static DayOverview of(Event... events) {
        return DayOverview.of(Stream.of(events).toList(), Person.owner("Deneme"), NOW);
    }

    private static Event meal(String time, String name, Double carbs) {
        return event("meal", time, null, name, carbs);
    }

    private static Event sensor(String type, String time, int value) {
        return event(type, time, value, null, null);
    }

    private static Event event(String type, String time, Integer value, String name, Double carbs) {
        var at = "2026-12-23T" + time + ":00+03:00";
        return new Event(type, type + time, type + time, new Source("manual", "Deneme"), at, at, "verified", null, value, name, carbs, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
    }
}
