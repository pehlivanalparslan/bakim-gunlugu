package org.bakimgunlugu;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import org.bakimgunlugu.Model.DayView;
import org.bakimgunlugu.Model.Event;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
public class DayController {
    /** Örnek verinin "şimdi" saati; sunucu saati kullanılmaz. */
    static final String NOW = "2026-12-23T14:00:00+03:00";

    private final List<Event> events;

    DayController(JsonMapper json) throws IOException {
        try (var in = new ClassPathResource("sample-events.json").getInputStream()) {
            events = CareRules.reconcile(Arrays.asList(json.readValue(in, Event[].class)));
        }
    }

    @GetMapping("/api/v1/days/{day}")
    DayView day(@PathVariable("day") String day) {
        var today = CareRules.day(NOW);
        LocalDate date;
        try {
            date = day.equals("today") ? today : LocalDate.parse(day);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Gün YYYY-MM-DD biçiminde olmalı");
        }
        var ofDay = events.stream().filter(e -> CareRules.day(e.effectiveAt()).equals(date)).toList();
        var summary = CareRules.summarize(ofDay, date, CareRules.instant(NOW));
        return new DayView(date.toString(), today.toString(), NOW, summary,
                ofDay.stream().map(e -> e.counted(CareRules.countedUnits(e))).toList());
    }
}
