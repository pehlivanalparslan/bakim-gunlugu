package org.bakimgunlugu;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.bakimgunlugu.Model.DayView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class DayController {
    /** Örnek verinin "şimdi" saati; sunucu saati kullanılmaz. */
    static final String NOW = "2026-12-23T14:00:00+03:00";

    private final Diary diary;

    DayController(Diary diary) {
        this.diary = diary;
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
        var ofDay = CareRules.eventsOf(diary.events(), date);
        var summary = CareRules.summarize(ofDay, date, CareRules.instant(NOW));
        return new DayView(date.toString(), today.toString(), NOW, summary,
                ofDay.stream().map(e -> CareRules.inDay(e, date, CareRules.instant(NOW))).toList());
    }

    /** Kimliği istemci üretir: yanıtı kaybolan istek yinelenince ikinci bir kayıt oluşmaz. */
    @PutMapping(path = "/api/v1/entries/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveEntry(@PathVariable("id") UUID id, @RequestBody EntryInput entry) {
        var now = CareRules.instant(NOW);
        entry.check(now);
        diary.saveEntry(id, entry, now);
    }

    @DeleteMapping("/api/v1/entries/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteEntry(@PathVariable("id") UUID id) {
        diary.deleteEntry(id);
    }

    @PutMapping("/api/v1/insulin/{id}/separate-from/{otherId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmSeparate(@PathVariable("id") String id, @PathVariable("otherId") String otherId) throws IOException {
        diary.confirmSeparate(id, otherId);
    }

    @DeleteMapping("/api/v1/insulin/{id}/separate-from/{otherId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdrawSeparate(@PathVariable("id") String id, @PathVariable("otherId") String otherId) throws IOException {
        diary.withdrawSeparate(id, otherId);
    }
}
