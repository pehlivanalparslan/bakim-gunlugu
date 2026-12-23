package org.bakimgunlugu;

import static java.util.Comparator.comparing;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.DayView;
import org.bakimgunlugu.Model.Event;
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
    private final Diary diary;
    private final Glucose glucose;
    private final Clock clock;
    private final Mode mode;

    DayController(Diary diary, Glucose glucose, Clock clock, Mode mode) {
        this.diary = diary;
        this.glucose = glucose;
        this.clock = clock;
        this.mode = mode;
    }

    @GetMapping("/api/v1/days/{day}")
    DayView day(@PathVariable("day") String day) {
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        LocalDate date;
        try {
            date = day.equals("today") ? today : LocalDate.parse(day);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Gün YYYY-MM-DD biçiminde olmalı");
        }
        var ofDay = CareRules.eventsOf(diary.events(), date);
        var summary = CareRules.summarize(ofDay, date, now);
        var events = Stream.concat(ofDay.stream().map(e -> CareRules.inDay(e, date, now)), glucose.eventsOf(date).stream())
                .sorted(comparing((Event e) -> CareRules.instant(e.effectiveAt())).thenComparing(Event::id)).toList();
        return new DayView(date.toString(), today.toString(), CareRules.iso(now), summary, events);
    }

    /** Kimliği istemci üretir: yanıtı kaybolan istek yinelenince ikinci bir kayıt oluşmaz. */
    @PutMapping(path = "/api/v1/entries/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveEntry(@PathVariable("id") UUID id, @RequestBody EntryInput entry) {
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        entry.check(now);
        diary.saveEntry(id, entry, now);
    }

    @DeleteMapping("/api/v1/entries/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteEntry(@PathVariable("id") UUID id) {
        diary.deleteEntry(id);
    }

    /** Kaynağın [from, to) aralığındaki kayıtlarının yerine geçer. İstemci eksik okuduğu listeyi göndermemelidir. */
    @PutMapping(path = "/api/v1/pump-events", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void replacePumpEvents(@RequestBody PumpEvents.Batch batch) {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Pompa kayıtları yalnız kişisel günlüğe kaydedilir");
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        batch.check(now);
        diary.replacePumpEvents(batch, now);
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
