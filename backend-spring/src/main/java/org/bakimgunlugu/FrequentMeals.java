package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import org.bakimgunlugu.Model.Event;

/** Öğün formunu bir dokunuşla dolduran, son günlerde yinelenen öğünler. Kaydı yine kişi onaylar. */
final class FrequentMeals {
    private FrequentMeals() {}

    private static final Duration PERIOD = Duration.ofDays(30);
    private static final int OFTEN = 2, MOST = 6;

    /** carbsG: aynı adla en son yazılan miktar; hiç yazılmadıysa yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Meal(String name, Double carbsG, int times) {}

    static List<Meal> of(List<Event> events, Instant now) {
        var newestFirst = events.stream().filter(e -> "meal".equals(e.type()) && e.name() != null)
                .filter(e -> !at(e).isAfter(now) && at(e).isAfter(now.minus(PERIOD)))
                .sorted(comparing(FrequentMeals::at).reversed().thenComparing(Event::id)).toList();
        return newestFirst.stream().collect(groupingBy(e -> MealOutcomes.key(e.name()), LinkedHashMap::new, toList())).values().stream()
                .filter(same -> same.size() >= OFTEN)
                .map(same -> new Meal(same.getFirst().name(), same.stream().map(Event::consumedCarbsG).filter(Objects::nonNull).findFirst().orElse(null), same.size()))
                // Sıralama kararlıdır: eşit sayıda yenenlerden en yakın zamanda yenen önce gelir.
                .sorted(comparing(Meal::times).reversed()).limit(MOST).toList();
    }

    private static Instant at(Event e) {
        return CareRules.instant(e.effectiveAt());
    }
}
