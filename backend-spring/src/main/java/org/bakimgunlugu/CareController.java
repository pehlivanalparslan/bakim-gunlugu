package org.bakimgunlugu;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.bakimgunlugu.CareInput.ExerciseCheck;
import org.bakimgunlugu.CareModel.Advice;
import org.bakimgunlugu.CareModel.Card;
import org.bakimgunlugu.CareModel.CareView;
import org.bakimgunlugu.CareSupplies.Move;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/care")
class CareController {
    private final Care care;
    private final Appointments appointments;
    private final Clock clock;

    CareController(Care care, Appointments appointments, Clock clock) {
        this.care = care;
        this.appointments = appointments;
        this.clock = clock;
    }

    @GetMapping
    CareView view(Person person) {
        var now = now();
        return care.view(now, person).with(appointments.reminders(person, now));
    }

    /** Kimliği istemci üretir: yanıtı kaybolan istek yinelenince ikinci bir kayıt oluşmaz. */
    @PutMapping(path = "/records/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(@PathVariable("id") UUID id, @RequestBody CareInput input, Person person) {
        var now = now();
        input.check(now);
        care.requireAccess(person, id, input.kind());
        care.save(id, input, now);
    }

    @DeleteMapping("/records/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable("id") UUID id, Person person) {
        care.requireAccess(person, id, "");
        care.delete(id);
    }

    /** Bir kutunun bir bölümünü başka yere taşır. Aynı istek yinelenirse ikinci kez taşınmaz. */
    @PostMapping(path = "/supplies/{id}/move", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void move(@PathVariable("id") UUID id, @RequestBody Move move) {
        care.move(id, move, now());
    }

    @PutMapping(path = "/card", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveCard(@RequestBody Card card) {
        var now = now();
        CareInput.check(card, now.atOffset(CareRules.TURKEY).toLocalDate());
        care.saveCard(card, now);
    }

    /** Seyahat formundaki ülkeler; Türkiye yoktur. */
    @GetMapping("/countries")
    List<TravelZones.Country> countries() {
        return TravelZones.countries();
    }

    /** Hiçbir şey saklamaz. Değerler adreste görünmesin diye POST'tur. */
    @PostMapping(path = "/exercise-check", consumes = MediaType.APPLICATION_JSON_VALUE)
    Advice exercise(@RequestBody ExerciseCheck check) {
        check.check();
        return CareAdvice.exercise(check);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
