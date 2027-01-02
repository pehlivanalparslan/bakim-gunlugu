package org.bakimgunlugu;

import static org.bakimgunlugu.Permission.*;
import static org.bakimgunlugu.Texts.trKey;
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

    private static final String DIARY = trKey("Günlük"), CARE_AREA = trKey("Bakım"), HEALTH_AREA = trKey("Belgeler ve sağlık verileri"), SHARING_AREA = trKey("Paylaşım"),
            APPOINTMENT_AREA = trKey("Uzman görüşmesi"), FEED_AREA = trKey("Aile akışı");

    private static final List<Rule> RULES = List.of(
            any(GET, "/api/v1/days/*", DIARY, GLUCOSE, INSULIN, MEALS),
            all(PUT, "/api/v1/entries/*", DIARY, WRITE),
            all(DELETE, "/api/v1/entries/*", DIARY, WRITE),
            all(GET, "/api/v1/entries/*/photos", null, MEALS),
            all(GET, "/api/v1/entries/*/photos/*", null, MEALS),
            all(PUT, "/api/v1/entries/*/photos/*", DIARY, MEALS, WRITE),
            all(DELETE, "/api/v1/entries/*/photos/*", DIARY, MEALS, WRITE),
            // Akıştaki kayıtları FamilyFeed türüne göre ayrıca süzer. Mesaj yazmak kayıt eklemek değildir.
            all(GET, "/api/v1/feed", FEED_AREA, FEED),
            all(GET, "/api/v1/feed/news", null, FEED),
            all(GET, "/api/v1/feed/choice", null, FEED),
            all(PUT, "/api/v1/feed/choice", null, FEED),
            all(PUT, "/api/v1/feed/messages/*", FEED_AREA, FEED),
            all(DELETE, "/api/v1/feed/messages/*", FEED_AREA, FEED),
            all(PUT, "/api/v1/insulin/*/separate-from/*", DIARY, INSULIN, WRITE),
            all(DELETE, "/api/v1/insulin/*/separate-from/*", DIARY, INSULIN, WRITE),
            all(PUT, "/api/v1/glucose", trKey("Sensör ölçümleri"), GLUCOSE, WRITE),
            all(DELETE, "/api/v1/glucose", trKey("Sensör ölçümleri"), GLUCOSE, HISTORY, WRITE),
            // Haber vermek kayıt eklemek değildir; şekeri gören herkes ilgilendiğini yazabilir.
            all(GET, "/api/v1/attention", null, GLUCOSE),
            all(PUT, "/api/v1/attention", trKey("Uyarıyla ilgilenme"), GLUCOSE),
            all(DELETE, "/api/v1/attention", trKey("Uyarıyla ilgilenme"), GLUCOSE),
            // Kişinin kendi telefonunun ayarıdır; neyin gönderileceğini PhoneAlerts izinlere göre ayrıca süzer.
            any(PUT, "/api/v1/phone-alerts", null, GLUCOSE, FEED),
            // Dosya her türden geçmiş kayıt taşır; hepsini göremeyen kişi aktaramaz.
            all(GET, "/api/v1/imports", null, GLUCOSE, INSULIN, MEALS, HISTORY, WRITE),
            all(POST, "/api/v1/imports/preview", null, GLUCOSE, INSULIN, MEALS, HISTORY, WRITE),
            all(PUT, "/api/v1/imports", trKey("Dosyadan aktarma"), GLUCOSE, INSULIN, MEALS, HISTORY, WRITE),
            all(DELETE, "/api/v1/imports", trKey("Dosyadan aktarma"), GLUCOSE, INSULIN, MEALS, HISTORY, WRITE),
            all(PUT, "/api/v1/pump-events", trKey("Pompa kayıtları"), INSULIN, WRITE),
            all(GET, "/api/v1/reports/**", trKey("Rapor"), GLUCOSE, INSULIN, MEALS, HISTORY),
            all(GET, "/api/v1/meals/**", trKey("Rapor"), GLUCOSE, INSULIN, MEALS, HISTORY),
            all(GET, "/api/v1/frequent-meals", null, MEALS, HISTORY),
            all(PUT, "/api/v1/target", trKey("Hedef aralık"), SETTINGS),
            all(POST, "/api/v1/now", trKey("Doz hesabı"), DOSE),
            all(GET, "/api/v1/dose-settings", trKey("Doz ayarları"), DOSE),
            all(PUT, "/api/v1/dose-settings", trKey("Doz ayarları"), SETTINGS),
            all(GET, "/api/v1/dose-estimate", trKey("Doz ayarları"), DOSE, HISTORY),
            all(PUT, "/api/v1/dose-estimate/applied", trKey("Doz ayarları"), SETTINGS, HISTORY),
            all(DELETE, "/api/v1/dose-estimate/applied", trKey("Doz ayarları"), SETTINGS),
            // Açıp kapatmak (PUT) burada yoktur: yalnız günlük sahibi yapabilir.
            all(GET, "/api/v1/ai", null, DOSE),
            all(POST, "/api/v1/now/ai", null, DOSE),
            all(POST, "/api/v1/dose-estimate/ai", null, DOSE, HISTORY),
            all(GET, "/api/v1/plan", null),
            all(GET, "/api/v1/foods", null),
            all(PUT, "/api/v1/foods/*", DIARY, MEALS, WRITE),
            all(DELETE, "/api/v1/foods/*", DIARY, MEALS, WRITE),
            all(GET, "/api/v1/news", null),
            // Acil durumda herkes arayabilir; günlükten bir şey göstermez.
            all(POST, "/api/v1/places", null),
            all(POST, "/api/v1/meal-photo", null, MEALS, WRITE),
            any(GET, "/api/v1/care", CARE_AREA, CARD, CARE, HEALTH),
            all(PUT, "/api/v1/care/card", trKey("Okul ve acil durum kartı"), CARD, WRITE),
            all(PUT, "/api/v1/care/records/*", CARE_AREA, CARE, WRITE),
            all(DELETE, "/api/v1/care/records/*", CARE_AREA, CARE, WRITE),
            all(POST, "/api/v1/care/supplies/*/move", CARE_AREA, CARE, WRITE),
            all(POST, "/api/v1/care/exercise-check", null),
            all(GET, "/api/v1/health/**", HEALTH_AREA, HEALTH),
            all(PUT, "/api/v1/health/**", HEALTH_AREA, HEALTH, WRITE),
            all(DELETE, "/api/v1/health/**", HEALTH_AREA, HEALTH, WRITE),
            any(GET, "/api/v1/appointments", APPOINTMENT_AREA, HEALTH, SHARING),
            any(GET, "/api/v1/appointments/professionals", null, HEALTH, SHARING),
            any(POST, "/api/v1/appointments/*/join", APPOINTMENT_AREA, HEALTH, SHARING),
            // Randevu almak, kayıtları başkasına göstermeye karar vermektir.
            all(POST, "/api/v1/appointments/preview", null, SHARING),
            all(GET, "/api/v1/appointments/*/shared", null, SHARING),
            all(PUT, "/api/v1/appointments/**", APPOINTMENT_AREA, SHARING),
            all(DELETE, "/api/v1/appointments/**", APPOINTMENT_AREA, SHARING),
            all(GET, "/api/v1/tasks", trKey("Bakım görevleri"), TASKS),
            all(PUT, "/api/v1/tasks/**", trKey("Bakım görevleri"), TASKS),
            // Yapılan her değişikliği Members kendi satırıyla yazar.
            all(GET, "/api/v1/members", SHARING_AREA, SHARING),
            all(GET, "/api/v1/members/log", null, SHARING),
            all(POST, "/api/v1/members/preview", null, SHARING),
            all(PUT, "/api/v1/members/{id:[0-9a-fA-F-]{36}}", null, SHARING),
            all(POST, "/api/v1/members/*/invite", null, SHARING),
            all(DELETE, "/api/v1/members/*", null, SHARING));

    /** İstekte bu ad altında durur; reddin nedeni "paylaşılmıyor" değil, onayın eksik olmasıdır. */
    static final String NO_CONSENT = "no-consent";
    private static final PathPatternRequestMatcher CONSENT = PathPatternRequestMatcher.withDefaults().matcher("/api/v1/consent");

    private final AccessLog log;
    private final Consent consent;

    AccessRules(AccessLog log, Consent consent) {
        this.log = log;
        this.consent = consent;
    }

    private static Rule all(HttpMethod method, String path, String area, Permission... needed) {
        return new Rule(PathPatternRequestMatcher.withDefaults().matcher(path), method, p -> p.may(needed), area);
    }

    private static Rule any(HttpMethod method, String path, String area, Permission... enough) {
        return new Rule(PathPatternRequestMatcher.withDefaults().matcher(path), method, p -> List.of(enough).stream().anyMatch(p::may), area);
    }

    /** Oturum istemeyen ekran adresi de buna bakar. */
    boolean allowedByConsent(RequestAuthorizationContext context) {
        if (CONSENT.matches(context.getRequest()) || !consent.missing()) return true;
        context.getRequest().setAttribute(NO_CONSENT, true);
        return false;
    }

    @Override
    public AuthorizationResult authorize(Supplier<? extends Authentication> user, RequestAuthorizationContext context) {
        var request = context.getRequest();
        var person = (Person) request.getAttribute(PersonFilter.PERSON);
        if (person == null) return new AuthorizationDecision(false);
        if (!allowedByConsent(context)) return new AuthorizationDecision(false);
        var rule = RULES.stream().filter(r -> r.method().name().equals(request.getMethod()) && r.path().matches(request)).findFirst().orElse(null);
        if (!person.isOwner() && (rule == null || !rule.allowed().test(person))) return new AuthorizationDecision(false);
        if (rule != null && rule.area() != null) log.visited(person, rule.area(), rule.method() != GET && rule.method() != POST);
        return new AuthorizationDecision(true);
    }
}
