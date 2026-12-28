package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;
import org.bakimgunlugu.Plan.Feature;
import org.bakimgunlugu.Plans.Service;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Açık günlükte nelerin açık olduğu ve kişinin kendi paketi. Ödeme burada alınmaz. */
@RestController
class PlanController {
    /** left: bu ay kalan; limit: aylık hak. */
    record Quota(int limit, int left) {}

    /** enabled false ise başka alan yoktur ve her şey açıktır. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DiaryPlan(boolean enabled, Plan plan, String name, List<Feature> features, Quota photos, Quota comments, Integer caregivers, Integer documentMb) {}

    record FeatureName(Feature code, String name) {}

    /** diaries, caregivers (null: sınırsız), photos ve comments (aylık), documentMb (günlük başına): sınırlar. Fiyat, satış açılınca mağazadan okunur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Offer(Plan plan, String name, List<FeatureName> features, int diaries, Integer caregivers, int photos, int comments, int documentMb) {}

    /** ends: bitiş; süresizse yoktur. trialDays: denemenin süresi. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AccountPlan(boolean enabled, Plan plan, String name, Boolean trial, String ends, Boolean trialAvailable, Long trialDays, List<Offer> offers) {}

    /** ends yoksa süresizdir. */
    record Grant(String login, Plan plan, OffsetDateTime ends) {}

    private final Plans plans;
    private final People people;

    PlanController(Plans plans, People people) {
        this.plans = plans;
        this.people = people;
    }

    /** Günlüğü gören herkes sorabilir; paketin ne zaman bittiği yalnız sahibinin hesabında yazar. */
    @GetMapping("/api/v1/plan")
    DiaryPlan here() {
        if (!plans.enabled()) return new DiaryPlan(false, null, null, null, null, null, null, null);
        var now = plans.here();
        return new DiaryPlan(true, now.plan(), trOf(now.plan().title), now.plan().features.stream().sorted().toList(), quota(Service.PHOTO, now), quota(Service.COMMENT, now),
                now.plan().caregivers, plans.documentMegabytes(now.plan()));
    }

    private Quota quota(Service service, Plans.Current now) {
        var limit = plans.monthly(service, now);
        return new Quota(limit, Math.max(0, limit - plans.usedHere(service)));
    }

    @GetMapping("/api/v1/account/plan")
    AccountPlan mine(People.Account person) {
        if (!plans.enabled() || person == null) return new AccountPlan(false, null, null, null, null, null, null, null);
        var now = plans.of(person.id());
        return new AccountPlan(true, now.plan(), trOf(now.plan().title), now.trial(), now.ends() == null ? null : CareRules.iso(now.ends()), plans.trialAvailable(person.id()), Plans.TRIAL.toDays(),
                Stream.of(Plan.values()).map(this::offer).toList());
    }

    private Offer offer(Plan plan) {
        var now = new Plans.Current(plan, false, null);
        return new Offer(plan, trOf(plan.title), plan.features.stream().sorted().map(f -> new FeatureName(f, trOf(f.title))).toList(), plan.diaries, plan.caregivers,
                plans.monthly(Service.PHOTO, now), plans.monthly(Service.COMMENT, now), plans.documentMegabytes(plan));
    }

    @PostMapping("/api/v1/account/plan/trial")
    AccountPlan startTrial(People.Account person) {
        plans.startTrial(person.id());
        return mine(person);
    }

    /** Mağaza bağlanana kadar paketi sunucuyu yöneten kişi verir; aileye ve denemeye katılanlara böyle açılır. */
    @PutMapping(path = "/api/v1/account/plans", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void grant(People.Account operator, @RequestBody Grant input) {
        if (!operator.operator()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, tr("Paketi yalnız sunucuyu yöneten kişi verebilir"));
        if (input.plan() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Paket seçilmeli"));
        var person = people.idOf(input.login()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Bu kullanıcı adıyla hesap yok")));
        plans.grant(person, input.plan(), input.ends() == null ? null : input.ends().toInstant());
    }
}
