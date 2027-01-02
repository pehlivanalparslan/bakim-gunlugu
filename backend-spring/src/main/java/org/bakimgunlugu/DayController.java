package org.bakimgunlugu;

import static java.util.Comparator.comparing;
import static org.bakimgunlugu.Texts.tr;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.bakimgunlugu.Model.DayView;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.Model.Summary;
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
    private final Settings settings;
    private final MealPhotos photos;
    private final FamilyFeed feed;

    DayController(Diary diary, Glucose glucose, Clock clock, Mode mode, Settings settings, MealPhotos photos, FamilyFeed feed) {
        this.diary = diary;
        this.glucose = glucose;
        this.clock = clock;
        this.mode = mode;
        this.settings = settings;
        this.photos = photos;
        this.feed = feed;
    }

    @GetMapping("/api/v1/days/{day}")
    DayView day(Person person, @PathVariable("day") String day) {
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var date = day.equals("today") ? today : date(day).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Gün YYYY-MM-DD biçiminde olmalı")));
        if (!date.equals(today)) person.require(Permission.HISTORY, tr("Geçmiş günler sizinle paylaşılmıyor"));
        var all = diary.events();
        var ofDay = CareRules.eventsOf(all, date);
        var insulin = person.may(Permission.INSULIN);
        var summary = insulin ? CareRules.summarize(ofDay, date, now, CareRules.hasLongActing(all, date)) : new Summary(null, null, null, null, null, null, null, List.of());
        var events = Stream.concat(ofDay.stream().map(e -> CareRules.inDay(e, date, now)), glucose.eventsOf(date).stream())
                .filter(e -> person.may(shows(e.type()))).map(Event::shown)
                .map(e -> "meal".equals(e.type()) && e.name() == null ? e.named(tr("adı yazılmamış")) : e)
                .sorted(comparing((Event e) -> CareRules.instant(e.effectiveAt())).thenComparing(Event::id)).toList();
        var hidden = Stream.of(Permission.GLUCOSE, Permission.INSULIN, Permission.MEALS).filter(p -> !person.may(p)).map(Permission::code).toList();
        return new DayView(date.toString(), today.toString(), CareRules.iso(now), summary, events, hidden.isEmpty() ? null : hidden,
                DayOverview.of(events, person, now), person.may(Permission.GLUCOSE) ? settings.ownTarget().orElse(null) : null);
    }

    @GetMapping("/api/v1/frequent-meals")
    List<FrequentMeals.Meal> frequentMeals() {
        return FrequentMeals.of(diary.events(), clock.instant());
    }

    /** Günün tarihi; yazımı yanlışsa boş. */
    static Optional<LocalDate> date(String day) {
        try {
            return Optional.of(LocalDate.parse(day));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    /** Kaydı görmek için gereken izin. */
    static Permission shows(String type) {
        return switch (type) {
            case "insulin" -> Permission.INSULIN;
            case "meal" -> Permission.MEALS;
            default -> Permission.GLUCOSE;
        };
    }

    /** Kişi göremediği türde kayıt ekleyemez, göremediği kaydın üstüne yazamaz ve onu silemez. */
    private void requireVisible(Person person, UUID id, String type) {
        var message = tr("Bu kayıt türü sizinle paylaşılmıyor");
        if (type != null) person.require(shows(type), message);
        diary.events().stream().filter(e -> e.id().equals(id.toString())).findFirst().ifPresent(e -> person.require(shows(e.type()), message));
    }

    /** Kimliği istemci üretir: yanıtı kaybolan istek yinelenince ikinci bir kayıt oluşmaz. */
    @PutMapping(path = "/api/v1/entries/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveEntry(Person person, @PathVariable("id") UUID id, @RequestBody EntryInput entry) {
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        entry.check(now);
        requireVisible(person, id, entry.type());
        var added = diary.events().stream().noneMatch(e -> e.id().equals(id.toString()));
        diary.saveEntry(id, entry, now, new TaskModel.Who(person.id(), person.name()));
        if (!"meal".equals(entry.type())) photos.deleteAll(id);
        if (added) feed.entryAdded(person, entry);
    }

    @DeleteMapping("/api/v1/entries/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteEntry(Person person, @PathVariable("id") UUID id) {
        requireVisible(person, id, null);
        diary.deleteEntry(id);
        photos.deleteAll(id);
    }

    /** Kaynağın [from, to) aralığındaki kayıtlarının yerine geçer. İstemci eksik okuduğu listeyi göndermemelidir. */
    @PutMapping(path = "/api/v1/pump-events", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void replacePumpEvents(@RequestBody PumpEvents.Batch batch) {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Pompa kayıtları yalnız kişisel günlüğe kaydedilir"));
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        batch.check(now);
        diary.replacePumpEvents(batch, now);
    }

    @PutMapping("/api/v1/insulin/{id}/separate-from/{otherId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmSeparate(@PathVariable("id") String id, @PathVariable("otherId") String otherId) {
        diary.confirmSeparate(id, otherId);
    }

    @DeleteMapping("/api/v1/insulin/{id}/separate-from/{otherId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdrawSeparate(@PathVariable("id") String id, @PathVariable("otherId") String otherId) {
        diary.withdrawSeparate(id, otherId);
    }
}
