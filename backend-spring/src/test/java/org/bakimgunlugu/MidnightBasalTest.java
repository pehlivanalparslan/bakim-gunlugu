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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/** Gece yarısını aşan bazal dilimler; .NET testleri de aynı dosyayı kullanır. */
class MidnightBasalTest {
    record Expected(String day, Double basal, Map<String, Double> counted, List<String> gaps) {}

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

    @ParameterizedTest
    @MethodSource("cases")
    void splitsByDay(Case c) {
        var events = CareRules.reconcile(c.events());
        for (var expected : c.expected()) {
            var day = LocalDate.parse(expected.day());
            var ofDay = CareRules.eventsOf(events, day);
            var summary = CareRules.summarize(ofDay, day, CareRules.instant("2026-12-25T00:00:00+03:00"));
            var counted = new LinkedHashMap<String, Double>();
            for (var e : ofDay) counted.put(e.id(), CareRules.countedUnits(e, day));

            assertEquals(expected.counted(), counted, expected.day());
            assertEquals(expected.basal(), summary.basal(), expected.day());
            assertEquals(expected.basal(), summary.total(), expected.day());
            assertEquals(expected.gaps(), summary.gaps().stream().map(Gap::code).toList(), expected.day());
        }
    }
}
