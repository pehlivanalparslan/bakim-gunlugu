package org.bakimgunlugu;

import static org.bakimgunlugu.Permission.*;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.stereotype.Component;

/**
 * Hangi adres hangi izni ister. Burada yazmayan adresi yalnız günlük sahibi kullanabilir; yeni bir adres unutulursa açık değil kapalı kalır.
 * Kaydın türüne veya gününe bağlı ayrım denetleyicidedir (DayController, CareController).
 */
@Component
class AccessRules implements AuthorizationManager<RequestAuthorizationContext> {
    /** area: erişim geçmişindeki adı; null ise geçmişe yazılmaz. */
    private record Rule(PathPatternRequestMatcher path, HttpMethod method, Predicate<Person> allowed, String area) {}

    private static final String DIARY = "Günlük", CARE_AREA = "Bakım", HEALTH_AREA = "Belgeler ve sağlık verileri", SHARING_AREA = "Paylaşım";

    private static final List<Rule> RULES = List.of(
            any(GET, "/api/v1/days/*", DIARY, GLUCOSE, INSULIN, MEALS),
            all(PUT, "/api/v1/entries/*", DIARY, WRITE),
            all(DELETE, "/api/v1/entries/*", DIARY, WRITE),
            all(PUT, "/api/v1/insulin/*/separate-from/*", DIARY, INSULIN, WRITE),
            all(DELETE, "/api/v1/insulin/*/separate-from/*", DIARY, INSULIN, WRITE),
            all(PUT, "/api/v1/glucose", "Sensör ölçümleri", GLUCOSE, WRITE),
            all(DELETE, "/api/v1/glucose", "Sensör ölçümleri", GLUCOSE, HISTORY, WRITE),
            all(PUT, "/api/v1/pump-events", "Pompa kayıtları", INSULIN, WRITE),
            all(GET, "/api/v1/reports/**", "Rapor", GLUCOSE, INSULIN, MEALS, HISTORY),
            all(GET, "/api/v1/meals/**", "Rapor", GLUCOSE, INSULIN, MEALS, HISTORY),
            all(GET, "/api/v1/frequent-meals", null, MEALS, HISTORY),
            all(PUT, "/api/v1/target", "Hedef aralık", SETTINGS),
            all(POST, "/api/v1/now", "Doz hesabı", DOSE),
            all(GET, "/api/v1/dose-settings", "Doz ayarları", DOSE),
            all(PUT, "/api/v1/dose-settings", "Doz ayarları", SETTINGS),
            all(GET, "/api/v1/dose-estimate", "Doz ayarları", DOSE, HISTORY),
            all(PUT, "/api/v1/dose-estimate/applied", "Doz ayarları", SETTINGS, HISTORY),
            all(DELETE, "/api/v1/dose-estimate/applied", "Doz ayarları", SETTINGS),
            all(GET, "/api/v1/foods", null),
            all(GET, "/api/v1/news", null),
            all(POST, "/api/v1/meal-photo", null, MEALS, WRITE),
            any(GET, "/api/v1/care", CARE_AREA, CARD, CARE, HEALTH),
            all(PUT, "/api/v1/care/card", "Okul ve acil durum kartı", CARD, WRITE),
            all(PUT, "/api/v1/care/records/*", CARE_AREA, CARE, WRITE),
            all(DELETE, "/api/v1/care/records/*", CARE_AREA, CARE, WRITE),
            all(POST, "/api/v1/care/supplies/*/move", CARE_AREA, CARE, WRITE),
            all(POST, "/api/v1/care/exercise-check", null),
            all(GET, "/api/v1/health/**", HEALTH_AREA, HEALTH),
            all(PUT, "/api/v1/health/**", HEALTH_AREA, HEALTH, WRITE),
            all(DELETE, "/api/v1/health/**", HEALTH_AREA, HEALTH, WRITE),
            all(GET, "/api/v1/tasks", "Bakım görevleri", TASKS),
            all(PUT, "/api/v1/tasks/**", "Bakım görevleri", TASKS),
            // Yapılan her değişikliği Members kendi satırıyla yazar.
            all(GET, "/api/v1/members", SHARING_AREA, SHARING),
            all(GET, "/api/v1/members/log", null, SHARING),
            all(POST, "/api/v1/members/preview", null, SHARING),
            all(PUT, "/api/v1/members/{id:[0-9a-fA-F-]{36}}", null, SHARING),
            all(POST, "/api/v1/members/*/invite", null, SHARING),
            all(DELETE, "/api/v1/members/*", null, SHARING));

    private final AccessLog log;

    AccessRules(AccessLog log) {
        this.log = log;
    }

    private static Rule all(HttpMethod method, String path, String area, Permission... needed) {
        return new Rule(PathPatternRequestMatcher.withDefaults().matcher(path), method, p -> p.may(needed), area);
    }

    private static Rule any(HttpMethod method, String path, String area, Permission... enough) {
        return new Rule(PathPatternRequestMatcher.withDefaults().matcher(path), method, p -> List.of(enough).stream().anyMatch(p::may), area);
    }

    @Override
    public AuthorizationResult authorize(Supplier<? extends Authentication> user, RequestAuthorizationContext context) {
        var request = context.getRequest();
        var person = (Person) request.getAttribute(PersonFilter.PERSON);
        if (person == null) return new AuthorizationDecision(false);
        var rule = RULES.stream().filter(r -> r.method().name().equals(request.getMethod()) && r.path().matches(request)).findFirst().orElse(null);
        if (!person.isOwner() && (rule == null || !rule.allowed().test(person))) return new AuthorizationDecision(false);
        if (rule != null && rule.area() != null) log.visited(person, rule.area(), rule.method() != GET && rule.method() != POST);
        return new AuthorizationDecision(true);
    }
}
