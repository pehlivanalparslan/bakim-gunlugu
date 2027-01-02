package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** API sözleşmesindeki tipler (contract/openapi.yaml). Boş alanlar yazılmaz; eksik veri sıfır olmaz. */
public final class Model {
    private Model() {}

    public record Source(String kind, String name) {
        /** Elle girilen kaydın kaynağı isteğin dilinde; cihaz ve dosya adları olduğu gibi. */
        Source shown() {
            return "manual".equals(kind) ? new Source(kind, Texts.trOf(name)) : this;
        }
    }

    public record PumpEvent(String pumpId, int sequence) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MergedRecord(Source source, String sourceEventId, String receivedAt, String status, Double deliveredUnits) {}

    /**
     * arrivedAt: kaydın günlüğe ilk ulaştığı an; receivedAt pompada son okuma olabilir. addedBy: elle ekleyen kişi.
     * İkisi de bilinmiyorsa null'dır, günlük yanıtında yazılmaz; aile akışı kullanır.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Event(
            String type, String id, String sourceEventId, Source source, String effectiveAt, String receivedAt,
            String verification, String unit, Integer value, String name, Double consumedCarbsG, String delivery,
            String status, Double requestedUnits, Double deliveredUnits, Double countedUnits,
            Double rateUnitsPerHour, String endsAt, PumpEvent pumpEvent, List<MergedRecord> mergedFrom,
            Boolean carriedOver, Boolean splitEstimate, String possibleDuplicateOf,
            Boolean separateConfirmable, String separateFrom, Boolean editable,
            @JsonIgnore String arrivedAt, @JsonIgnore TaskModel.Who addedBy) {

        public Event(
                String type, String id, String sourceEventId, Source source, String effectiveAt, String receivedAt,
                String verification, String unit, Integer value, String name, Double consumedCarbsG, String delivery,
                String status, Double requestedUnits, Double deliveredUnits, Double countedUnits,
                Double rateUnitsPerHour, String endsAt, PumpEvent pumpEvent, List<MergedRecord> mergedFrom,
                Boolean carriedOver, Boolean splitEstimate, String possibleDuplicateOf,
                Boolean separateConfirmable, String separateFrom, Boolean editable) {
            this(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value, name, consumedCarbsG, delivery,
                    status, requestedUnits, deliveredUnits, countedUnits, rateUnitsPerHour, endsAt, pumpEvent, mergedFrom,
                    carriedOver, splitEstimate, possibleDuplicateOf, separateConfirmable, separateFrom, editable, null, null);
        }

        Event merged(String newVerification, Double delivered, List<MergedRecord> others) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, newVerification, unit, value,
                    name, consumedCarbsG, delivery, status, requestedUnits, delivered, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, others, carriedOver, splitEstimate, possibleDuplicateOf,
                    separateConfirmable, separateFrom, editable, arrivedAt, addedBy);
        }

        Event inDay(Double units, Boolean carried, Boolean estimate) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value,
                    name, consumedCarbsG, delivery, status, requestedUnits, deliveredUnits, units,
                    rateUnitsPerHour, endsAt, pumpEvent, mergedFrom, carried, estimate, possibleDuplicateOf,
                    separateConfirmable, separateFrom, editable, arrivedAt, addedBy);
        }

        /** Yanıtta gösterilecek biçimi. */
        Event shown() {
            var others = mergedFrom == null ? null : mergedFrom.stream()
                    .map(m -> new MergedRecord(m.source().shown(), m.sourceEventId(), m.receivedAt(), m.status(), m.deliveredUnits())).toList();
            return new Event(type, id, sourceEventId, source.shown(), effectiveAt, receivedAt, verification, unit, value,
                    name, consumedCarbsG, delivery, status, requestedUnits, deliveredUnits, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, others, carriedOver, splitEstimate, possibleDuplicateOf,
                    separateConfirmable, separateFrom, editable, arrivedAt, addedBy);
        }

        Event named(String newName) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value,
                    newName, consumedCarbsG, delivery, status, requestedUnits, deliveredUnits, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, mergedFrom, carriedOver, splitEstimate, possibleDuplicateOf,
                    separateConfirmable, separateFrom, editable, arrivedAt, addedBy);
        }

        Event withStatus(String newStatus) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value,
                    name, consumedCarbsG, delivery, newStatus, requestedUnits, deliveredUnits, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, mergedFrom, carriedOver, splitEstimate, possibleDuplicateOf,
                    separateConfirmable, separateFrom, editable, arrivedAt, addedBy);
        }

        Event duplicateOf(String otherId, Boolean confirmable) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value,
                    name, consumedCarbsG, delivery, status, requestedUnits, deliveredUnits, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, mergedFrom, carriedOver, splitEstimate, otherId,
                    confirmable, separateFrom, editable, arrivedAt, addedBy);
        }

        Event separateFrom(String otherId) {
            return new Event(type, id, sourceEventId, source, effectiveAt, receivedAt, verification, unit, value,
                    name, consumedCarbsG, delivery, status, requestedUnits, deliveredUnits, countedUnits,
                    rateUnitsPerHour, endsAt, pumpEvent, mergedFrom, carriedOver, splitEstimate, possibleDuplicateOf,
                    separateConfirmable, otherId, editable, arrivedAt, addedBy);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Gap(String code, Integer count) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Summary(
            Double total, Double bolus, Double microbolus, Double basal, Double longActing, String lastBolusId, Boolean estimated, List<Gap> gaps) {}

    /**
     * hidden: isteği yapanla paylaşılmayan türler (glucose, insulin, meals); hepsi paylaşılıyorsa yoktur.
     * target: kişinin belirlediği aralık; belirlenmemişse veya şeker paylaşılmıyorsa yoktur.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DayView(String day, String today, String now, Summary summary, List<Event> events, List<String> hidden, DayOverview overview, Target target) {}
}
