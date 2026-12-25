package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Gap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/** Gece yarısını aşan bazal dilimler. */
class MidnightBasalTest {
    record Expected(String day, Double basal, Map<String, Double> counted, List<String> gaps, Boolean estimated) {}

    record Case(String name, List<Event> events, List<Expected> expected) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Case> cases() throws Exception {
        var text = Files.readString(Path.of("../contract/midnight-basal-cases.json"));
        return Arrays.stream(JsonMapper.builder().build().readValue(text, Case[].class));
    }

    /** Bazalı kalemle alan kişide pompa dilimi yoktur; bu eksik sayılmaz. Dün akşamki doz bu sabahı da kapsar, iki gün önceki kapsamaz. */
    @Test
    void longActingInsulinIsNotABasalHole() {
        var day = LocalDate.parse("2026-12-24");
        var now = CareRules.instant("2026-12-24T14:00:00+03:00");
        var bolus = dose("bolus", "2026-12-24T08:00:00+03:00");
        for (var at : List.of("2026-12-24T07:00:00+03:00", "2026-12-23T22:00:00+03:00")) {
            assertEquals(List.of(), codes(List.of(dose(CareRules.LONG_ACTING, at), bolus), day, now), at);
        }
        assertEquals(List.of("BASAL_HOLE"), codes(List.of(dose(CareRules.LONG_ACTING, "2026-12-22T22:00:00+03:00"), bolus), day, now));
    }

    private static List<String> codes(List<Event> events, LocalDate day, java.time.Instant now) {
        return CareRules.summarize(CareRules.eventsOf(events, day), day, now, CareRules.hasLongActing(events, day)).gaps().stream().map(Gap::code).toList();
    }

    private static Event dose(String delivery, String at) {
        return new Event("insulin", at, at, new Model.Source("manual", "Elle giriş"), at, at, "verified", "U", null, null, null,
                delivery, "completed", null, 5.0, null, null, null, null, null, null, null, null, null, null, true);
    }

    @ParameterizedTest
    @MethodSource("cases")
    void splitsByDay(Case c) {
        var events = CareRules.reconcile(c.events());
        var now = CareRules.instant("2026-12-25T00:00:00+03:00");
        for (var expected : c.expected()) {
            var day = LocalDate.parse(expected.day());
            var ofDay = CareRules.eventsOf(events, day);
            var summary = CareRules.summarize(ofDay, day, now);
            var counted = new LinkedHashMap<String, Double>();
            for (var e : ofDay) counted.put(e.id(), CareRules.countedUnits(e, day, now));

            assertEquals(expected.counted(), counted, expected.day());
            assertEquals(expected.estimated(), summary.estimated(), expected.day());
            for (var e : ofDay) {
                var carried = CareRules.inDay(e, day, now).carriedOver();
                assertEquals(CareRules.day(e.effectiveAt()).isBefore(day) ? true : null, carried, expected.day());
            }
            assertEquals(expected.basal(), summary.basal(), expected.day());
            assertEquals(expected.basal(), summary.total(), expected.day());
            assertEquals(expected.gaps(), summary.gaps().stream().map(Gap::code).toList(), expected.day());
        }
    }
}
