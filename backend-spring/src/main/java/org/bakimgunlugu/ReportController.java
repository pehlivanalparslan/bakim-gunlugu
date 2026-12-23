package org.bakimgunlugu;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.bakimgunlugu.Glucose.Reading;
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

/** Sensör ölçümlerinin alınması, hedef aralık ve dönem raporu. */
@RestController
class ReportController {
    private static final List<Integer> PERIODS = List.of(7, 14, 30, 90);

    private final Diary diary;
    private final Glucose glucose;
    private final Settings settings;
    private final Mode mode;
    private final Clock clock;

    ReportController(Diary diary, Glucose glucose, Settings settings, Mode mode, Clock clock) {
        this.diary = diary;
        this.glucose = glucose;
        this.settings = settings;
        this.mode = mode;
        this.clock = clock;
    }

    @GetMapping("/api/v1/reports/{days}")
    Report report(@PathVariable("days") int days) {
        if (!PERIODS.contains(days)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rapor 7, 14, 30 veya 90 günlük olabilir");
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var today = now.atOffset(CareRules.TURKEY).toLocalDate();
        var events = diary.events();
        // Karşılaştırma için bir önceki dönem de okunur.
        var readings = new ArrayList<>(glucose.between(today.minusDays(2L * days), today));
        for (var e : events) {
            if ("sensor".equals(e.type())) readings.add(new Reading(CareRules.instant(e.effectiveAt()), e.value(), e.source().name()));
        }
        return Report.of(days, now, settings.target(), readings, events);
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
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Ölçümler yalnız kişisel günlüğe kaydedilir");
    }
}
