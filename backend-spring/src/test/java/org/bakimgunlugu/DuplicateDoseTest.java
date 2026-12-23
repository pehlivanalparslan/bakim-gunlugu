package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Gap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/** Kaynaklar arası olası kopyalar ve iptal edilene kadar verilen miktar. */
class DuplicateDoseTest {
    record Expected(Double total, Map<String, String> possibleDuplicates, List<String> gaps) {}

    record Case(String name, List<Event> events, Expected expected) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Case> cases() throws Exception {
        var text = Files.readString(Path.of("../contract/duplicate-dose-cases.json"));
        return Arrays.stream(JsonMapper.builder().build().readValue(text, Case[].class));
    }

    @ParameterizedTest
    @MethodSource("cases")
    void countsEachDoseOnce(Case c) {
        // Kayıtların geliş sırası sonucu değiştirmemelidir.
        for (var events : List.of(c.events(), c.events().reversed())) {
            var reconciled = CareRules.reconcile(events);
            var summary = CareRules.summarize(reconciled, LocalDate.parse("2026-12-23"), CareRules.instant("2026-12-24T00:00:00+03:00"));
            var duplicates = new HashMap<String, String>();
            for (var e : reconciled) {
                if (e.possibleDuplicateOf() != null) duplicates.put(e.id(), e.possibleDuplicateOf());
            }
            assertEquals(c.expected().possibleDuplicates(), duplicates);
            assertEquals(c.expected().total(), summary.total());
            assertEquals(c.expected().gaps(), summary.gaps().stream().map(Gap::code).toList());
        }
    }
}
