package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Şu anki duruma göre öneri ve doz hesabı ayarları. */
@RestController
class NowController {
    private final Diary diary;
    private final Glucose glucose;
    private final Settings settings;
    private final Care care;
    private final Tasks tasks;
    private final Plans plans;
    private final Clock clock;

    NowController(Diary diary, Glucose glucose, Settings settings, Care care, Tasks tasks, Plans plans, Clock clock) {
        this.diary = diary;
        this.glucose = glucose;
        this.settings = settings;
        this.care = care;
        this.tasks = tasks;
        this.plans = plans;
        this.clock = clock;
    }

    /** Hesap hiçbir yere kaydedilmez ve cihaza gönderilmez. */
    @PostMapping(path = "/api/v1/now", consumes = MediaType.APPLICATION_JSON_VALUE)
    NowAdvice now(@RequestBody NowAdvice.Question question) {
        question.check();
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var events = diary.events();
        var readings = readings(1, today, events);
        var dose = settings.dose().orElse(null);
        var hypos = care.records().stream().filter(r -> r.kind().equals("hypo")).map(r -> CareRules.instant(r.at())).toList();
        var unsure = new ArrayList<>(tasks.openInsulin(now, NowAdvice.action(dose)));
        unsure.addAll(diary.latePumps(now));
        return NowAdvice.of(now, readings, events, dose, care.view(now).ketone(), question, unsure, hypos);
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
        settings.saveDose(dose, clock.instant().truncatedTo(ChronoUnit.SECONDS));
    }

    /** Oranların kayıtlardan tahmini. Yalnız gösterir, ayarı değiştirmez. */
    @GetMapping("/api/v1/dose-estimate")
    DoseEstimate doseEstimate(Person person) {
        plans.require(Plan.Feature.RATIO_ESTIMATE);
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var events = diary.events();
        return DoseEstimate.of(now, readings(DoseEstimate.DAYS, today, events), events, settings.dose().orElse(null), settings.previousDose().orElse(null),
                care.records(), person.may(Permission.CARE), tasks.unrecordedInsulin(), diary.pumpGaps(now));
    }

    /** İnsülin duyarlılığının saatlere, haftalara ve bakım kayıtlarına göre değişimi. Yalnız gösterir. */
    @GetMapping("/api/v1/insulin-sensitivity")
    Sensitivity sensitivity(Person person) {
        plans.require(Plan.Feature.RATIO_ESTIMATE);
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var events = diary.events();
        return Sensitivity.of(now, readings(Sensitivity.DAYS, today, events), events, settings.dose().orElse(null), care.records(), person.may(Permission.CARE),
                tasks.unrecordedInsulin(), diary.pumpGaps(now));
    }

    /** Kişinin seçtiği değerleri doz ayarlarına yazar. */
    @PutMapping(path = "/api/v1/dose-estimate/applied", consumes = MediaType.APPLICATION_JSON_VALUE)
    DoseSettings applyEstimate(@RequestBody DoseEstimate.Changes changes, Person person) {
        var next = doseEstimate(person).apply(changes, settings.dose().orElse(null));
        saveDoseSettings(next);
        return next;
    }

    /** Oranları son değişiklikten öncekine döndürür; öteki ayarlar kalır. */
    @DeleteMapping("/api/v1/dose-estimate/applied")
    DoseSettings restorePrevious() {
        var previous = settings.previousDose().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Önceki değer yok")));
        var next = settings.dose().orElseThrow().with(previous.periods());
        saveDoseSettings(next);
        return next;
    }

    List<Reading> readings(int days, LocalDate today, List<Event> events) {
        var readings = new ArrayList<>(glucose.between(today.minusDays(days), today));
        for (var e : events) {
            if ("sensor".equals(e.type())) readings.add(new Reading(CareRules.instant(e.effectiveAt()), e.value(), e.source().name()));
        }
        return readings;
    }
}
