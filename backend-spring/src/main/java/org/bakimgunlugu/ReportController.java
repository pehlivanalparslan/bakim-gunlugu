package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.Model.Event;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Sensör ölçümlerinin alınması, hedef aralık, dönem raporu ve öğün sonuçları. */
@RestController
class ReportController {
    private static final List<Integer> PERIODS = List.of(7, 14, 30, 90);
    /** Daha uzunu pakete bağlıdır. */
    private static final int FREE_DAYS = 14;

    private final Diary diary;
    private final Glucose glucose;
    private final Settings settings;
    private final Care care;
    private final Mode mode;
    private final Plans plans;
    private final Clock clock;

    ReportController(Diary diary, Glucose glucose, Settings settings, Care care, Mode mode, Plans plans, Clock clock) {
        this.diary = diary;
        this.glucose = glucose;
        this.settings = settings;
        this.care = care;
        this.mode = mode;
        this.plans = plans;
        this.clock = clock;
    }

    @GetMapping("/api/v1/reports/{days}")
    Report report(@PathVariable("days") int days) {
        checkPeriod(days);
        return reportOf(days, clock.instant().truncatedTo(ChronoUnit.SECONDS));
    }

    private Report reportOf(int days, Instant now) {
        var events = diary.events();
        // Karşılaştırma için bir önceki dönem de okunur.
        return Report.of(days, now, settings.target(), readings(2 * days, now, events), events);
    }

    @GetMapping("/api/v1/meals/{days}")
    MealOutcomes meals(@PathVariable("days") int days, Person person) {
        checkPeriod(days);
        return mealsOf(days, clock.instant().truncatedTo(ChronoUnit.SECONDS), person);
    }

    private MealOutcomes mealsOf(int days, Instant now, Person person) {
        var events = diary.events();
        // Egzersiz ve hastalık notu bakım kaydıdır; izni olmayana öğün raporundan da sızmaz.
        return MealOutcomes.of(days, now, settings.target(), readings(days, now, events), events, person.may(Permission.CARE) ? care.records() : List.of());
    }

    /** Takvim günü yerine kişinin uykusuna göre dağılım. */
    @GetMapping("/api/v1/sleep-report/{days}")
    SleepReport sleep(@PathVariable("days") int days) {
        checkPeriod(days);
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        return SleepReport.of(days, now, settings.target(), settings.sleepHours().orElse(null), care.records(), readings(days, now, diary.events()));
    }

    @PutMapping(path = "/api/v1/sleep-hours", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveSleepHours(@RequestBody SleepHours hours) {
        hours.check();
        settings.saveSleepHours(hours);
    }

    /** Randevu özeti; hiçbir yere gönderilmez, kişi kendisi yazdırır veya paylaşır. */
    @GetMapping("/api/v1/visit-summary/{days}")
    VisitSummary visit(@PathVariable("days") int days, Person person) {
        plans.require(Plan.Feature.VISIT_SUMMARY);
        checkPeriod(days);
        return summary(days, person);
    }

    /** Paket denetlenmez: alınmış randevuda paylaşılan özet, paket bitince de açılır. */
    VisitSummary summary(int days, Person person) {
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        return VisitSummary.of(reportOf(days, now), mealsOf(days, now, person), care.view(now));
    }

    private void checkPeriod(int days) {
        if (!PERIODS.contains(days)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Rapor 7, 14, 30 veya 90 günlük olabilir"));
        if (days > FREE_DAYS) plans.require(Plan.Feature.LONG_REPORTS);
    }

    List<Reading> readings(int days, Instant now, List<Event> events) {
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var readings = new ArrayList<>(glucose.between(today.minusDays(days), today));
        for (var e : events) {
            if ("sensor".equals(e.type())) readings.add(new Reading(CareRules.instant(e.effectiveAt()), e.value(), e.source().name()));
        }
        return readings;
    }

    @PutMapping(path = "/api/v1/target", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveTarget(@RequestBody Target target) {
        target.check();
        settings.saveTarget(target);
    }

    @PutMapping(path = "/api/v1/glucose", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveGlucose(@RequestBody GlucoseInput input) {
        requirePersonal();
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        input.check(now);
        glucose.add(input, now);
    }

    @DeleteMapping("/api/v1/glucose")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteGlucose(@RequestParam("source") String source) {
        requirePersonal();
        glucose.deleteSource(source);
    }

    /** Örnek kip giriş istemez; gerçek ölçüm oraya yazılmamalıdır. */
    private void requirePersonal() {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Ölçümler yalnız kişisel günlüğe kaydedilir"));
    }
}
