package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** İsteğe bağlı yapay zeka yorumu. İstemciler uygulamanın kendi sonucunu bunu beklemeden gösterir. */
@RestController
class AiController {
    private static final int DAYS = 14;

    private final Ai ai;
    private final NowController now;
    private final Diary diary;
    private final Settings settings;

    AiController(Ai ai, NowController now, Diary diary, Settings settings) {
        this.ai = ai;
        this.now = now;
        this.diary = diary;
        this.settings = settings;
    }

    @GetMapping("/api/v1/ai")
    AiAnswer.View view(Person person) {
        return ai.view(person);
    }

    /** Sağlık verisinin dışarı gitmesine yalnız günlük sahibi karar verir (AccessRules). */
    @PutMapping(path = "/api/v1/ai", consumes = MediaType.APPLICATION_JSON_VALUE)
    AiAnswer.View choose(@RequestBody AiAnswer.Choice choice, Person person) {
        if (choice.on() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Açık veya kapalı seçin"));
        ai.choose(choice.on());
        return ai.view(person);
    }

    @PostMapping("/api/v1/now/ai")
    AiAnswer now(@RequestParam(defaultValue = "false") boolean again, Person person) {
        var advice = now.now(new NowAdvice.Question(null, null, null));
        var events = diary.events();
        var at = CareRules.instant(advice.now());
        return ai.now(advice, now.readings(1, CareRules.day(advice.now()), events), events, settings.dose().orElse(null), person.may(Permission.HISTORY) ? hours(at, events) : List.of(), again);
    }

    @PostMapping("/api/v1/dose-estimate/ai")
    AiAnswer estimate(@RequestParam(defaultValue = "false") boolean again, Person person) {
        var estimate = now.doseEstimate(person);
        return ai.estimate(estimate, hours(CareRules.instant(estimate.now()), diary.events()), again);
    }

    private List<Report.Hour> hours(java.time.Instant at, List<Model.Event> events) {
        return Report.of(DAYS, at, settings.target(), now.readings(DAYS, at.atOffset(CareRules.TURKEY).toLocalDate(), events), events).hours();
    }
}
