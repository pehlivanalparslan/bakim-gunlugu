package org.bakimgunlugu;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import org.bakimgunlugu.Glucose.Reading;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Şu anki duruma göre öneri ve doz hesabı ayarları. */
@RestController
class NowController {
    private final Diary diary;
    private final Glucose glucose;
    private final Settings settings;
    private final Care care;
    private final Tasks tasks;
    private final Clock clock;

    NowController(Diary diary, Glucose glucose, Settings settings, Care care, Tasks tasks, Clock clock) {
        this.diary = diary;
        this.glucose = glucose;
        this.settings = settings;
        this.care = care;
        this.tasks = tasks;
        this.clock = clock;
    }

    /** Hesap hiçbir yere kaydedilmez ve cihaza gönderilmez. */
    @PostMapping(path = "/api/v1/now", consumes = MediaType.APPLICATION_JSON_VALUE)
    NowAdvice now(@RequestBody NowAdvice.Question question) {
        question.check();
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var events = diary.events();
        var readings = new ArrayList<>(glucose.between(today.minusDays(1), today));
        for (var e : events) {
            if ("sensor".equals(e.type())) readings.add(new Reading(CareRules.instant(e.effectiveAt()), e.value(), e.source().name()));
        }
        var dose = settings.dose().orElse(null);
        return NowAdvice.of(now, readings, events, dose, care.view(now).ketone(), question, tasks.openInsulin(now, NowAdvice.action(dose)));
    }

    /** Ayar girilmediyse 204. */
    @GetMapping("/api/v1/dose-settings")
    ResponseEntity<DoseSettings> doseSettings() {
        return settings.dose().map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping(path = "/api/v1/dose-settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveDoseSettings(@RequestBody DoseSettings dose) {
        dose.check();
        settings.saveDose(dose);
    }
}
