package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.IntSummaryStatistics;
import java.util.List;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;

/**
 * Günün sensör ve öğün özeti. Yalnız olanı sayar, yorumlamaz. Kişiyle paylaşılmayan bölümün alanları yoktur; sıfır ise kayıt olmadığını söyler.
 * carbsG yalnız miktarı bilinen öğünlerin toplamıdır, mealsWithoutCarbs kaç öğünün katılmadığını söyler.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DayOverview(Integer readings, Integer averageMgDl, Integer lowestMgDl, Integer highestMgDl, Integer meals, Double carbsG, Integer mealsWithoutCarbs) {

    static DayOverview of(List<Event> events, Person person, Instant now) {
        var sensor = events.stream().filter(e -> e.type().equals("sensor") && e.value() != null)
                .map(e -> new Reading(CareRules.instant(e.effectiveAt()), e.value(), e.source().name())).filter(r -> !r.at().isAfter(now)).toList();
        var values = sensor.stream().mapToInt(Reading::mgDl).summaryStatistics();
        var meals = events.stream().filter(e -> e.type().equals("meal")).toList();
        var carbs = meals.stream().map(Event::consumedCarbsG).filter(c -> c != null).map(BigDecimal::valueOf).toList();
        var glucose = person.may(Permission.GLUCOSE);
        var food = person.may(Permission.MEALS);
        return new DayOverview(glucose ? sensor.size() : null, average(sensor, now), measured(values, values.getMin()), measured(values, values.getMax()),
                food ? meals.size() : null, carbs.isEmpty() ? null : carbs.stream().reduce(BigDecimal.ZERO, BigDecimal::add).doubleValue(),
                food ? meals.size() - carbs.size() : null);
    }

    private static Integer measured(IntSummaryStatistics values, int value) {
        return values.getCount() == 0 ? null : value;
    }

    /** Rapordaki gibi süreye göre: sık ölçülen saatler ağır basmaz. */
    private static Integer average(List<Reading> sensor, Instant now) {
        var spans = Report.spans(sensor, now);
        var minutes = spans.stream().mapToDouble(Report.Span::minutes).sum();
        return minutes <= 0 ? null : (int) Math.round(spans.stream().mapToDouble(s -> s.mgDl() * s.minutes()).sum() / minutes);
    }
}
