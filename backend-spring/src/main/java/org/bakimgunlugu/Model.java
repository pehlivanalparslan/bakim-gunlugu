package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** API sözleşmesindeki tipler (contract/openapi.yaml). Boş alanlar yazılmaz; eksik veri sıfır olmaz. */
public final class Model {
    private Model() {}

    public record Source(String kind, String name) {}

    public record PumpEvent(String pumpId, int sequence) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MergedRecord(Source source, String sourceEventId, String receivedAt, String status, Double deliveredUnits) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Event(
            String type, String id, String sourceEventId, Source source, String effectiveAt, String receivedAt,
            String verification, String unit, Integer value, String name, Double consumedCarbsG, String delivery,
            String status, Double requestedUnits, Double deliveredUnits, Double countedUnits,
            Double rateUnitsPerHour, String endsAt, PumpEvent pumpEvent, List<MergedRecord> mergedFrom,
            Boolean carriedOver, Boolean splitEstimate, String possibleDuplicateOf) {

        Event merged(String newVerification, Double delivered, List<MergedRecord> others) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, newVerification, unit, value,
                    name, consumedCarbsG, delivery, status, requestedUnits, delivered, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, others, carriedOver, splitEstimate, possibleDuplicateOf);
        }

        Event inDay(Double units, Boolean carried, Boolean estimate) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value,
                    name, consumedCarbsG, delivery, status, requestedUnits, deliveredUnits, units,
                    rateUnitsPerHour, endsAt, pumpEvent, mergedFrom, carried, estimate, possibleDuplicateOf);
        }

        Event withStatus(String newStatus) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value,
                    name, consumedCarbsG, delivery, newStatus, requestedUnits, deliveredUnits, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, mergedFrom, carriedOver, splitEstimate, possibleDuplicateOf);
        }

        Event duplicateOf(String otherId) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value,
                    name, consumedCarbsG, delivery, status, requestedUnits, deliveredUnits, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, mergedFrom, carriedOver, splitEstimate, otherId);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Gap(String code, Integer count) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Summary(
            Double total, Double bolus, Double microbolus, Double basal, String lastBolusId, Boolean estimated, List<Gap> gaps) {}

    public record DayView(String day, String today, String now, Summary summary, List<Event> events) {}
}
