package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.bakimgunlugu.Glucose.Reading;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Gece ve televizyon ekranı: son 3 saatin sensör ölçümleri. Yanında yalnız kişinin hedef aralığı gider; insülin, öğün, ad veya başka kayıt vermez. */
@RestController
class ScreenController {
    static final String COOKIE = "EKRAN";
    private static final Duration HISTORY = Duration.ofHours(3);
    private static final Duration TREND = Duration.ofMinutes(20);

    record Name(String name) {}

    record Pairing(String code) {}

    record Dot(String at, int mgDl) {}

    /** trend: LiveReading'deki yön adları; hesaplanamıyorsa yoktur. target: kişinin belirlediği aralık; belirlenmemişse yoktur. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String now, List<Dot> readings, String trend, Target target) {
        static View of(Instant now, List<Reading> all, Target target) {
            var recent = all.stream().filter(r -> !r.at().isAfter(now) && r.at().isAfter(now.minus(HISTORY))).toList();
            // İki kaynak birden yazıyorsa çizgi ikisi arasında zıplamasın; en yeni ölçümü veren gösterilir.
            var source = recent.isEmpty() ? null : recent.getLast().source();
            var shown = recent.stream().filter(r -> r.source().equals(source)).toList();
            return new View(CareRules.iso(now), shown.stream().map(r -> new Dot(CareRules.iso(r.at()), r.mgDl())).toList(), trend(shown), target);
        }

        /** Son 20 dakikadaki en az üç ölçümün eğimi. Sınırlar Dexcom'un oklarıyla aynıdır: dakikada 1, 2 ve 3 mg/dL. */
        private static String trend(List<Reading> readings) {
            if (readings.isEmpty()) return null;
            var last = readings.getLast();
            var recent = readings.stream().filter(r -> r.at().isAfter(last.at().minus(TREND))).toList();
            var minutes = Duration.between(recent.getFirst().at(), last.at()).toSeconds() / 60.0;
            if (recent.size() < 3 || minutes < 9) return null;
            var slope = (last.mgDl() - recent.getFirst().mgDl()) / minutes;
            var speed = Math.abs(slope);
            if (speed < 1) return "flat";
            var up = slope > 0;
            if (speed < 2) return up ? "slightUp" : "slightDown";
            if (speed < 3) return up ? "up" : "down";
            return up ? "doubleUp" : "doubleDown";
        }
    }

    private final Screens screens;
    private final ScreenDiaries diaries;
    private final Consent consent;
    private final Glucose glucose;
    private final Mode mode;
    private final Clock clock;
    private final Settings settings;

    ScreenController(Screens screens, ScreenDiaries diaries, Consent consent, Glucose glucose, Mode mode, Clock clock, Settings settings) {
        this.screens = screens;
        this.diaries = diaries;
        this.consent = consent;
        this.glucose = glucose;
        this.mode = mode;
        this.clock = clock;
        this.settings = settings;
    }

    // Yönetim: AccessRules'ta yazmadığı için yalnız günlük sahibi.

    @GetMapping("/api/v1/screens")
    List<Screens.View> list() {
        requirePersonal();
        return screens.list();
    }

    @PostMapping(path = "/api/v1/screens", consumes = MediaType.APPLICATION_JSON_VALUE)
    Screens.Code add(Person person, @RequestBody Name input) {
        requirePersonal();
        var code = screens.add(person, input.name());
        diaries.remember(code);
        return code;
    }

    @DeleteMapping("/api/v1/screens/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(Person person, @PathVariable("id") UUID id) {
        requirePersonal();
        screens.remove(person, id);
    }

    // Ekranın kendisi: oturum istemez, çerezdeki anahtara bakar.

    @GetMapping("/api/v1/screen")
    ResponseEntity<View> view(@CookieValue(name = COOKIE, required = false) String token) {
        requirePersonal();
        var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var first = now.minus(HISTORY).atOffset(CareRules.TURKEY).toLocalDate();
        var view = diaries.in(token, key -> {
            if (!screens.known(key)) return null;
            // Onay günlüğe aittir; günlük ancak burada bellidir.
            if (consent.missing()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, Security.noConsent());
            return View.of(now, glucose.between(first, now.atOffset(CareRules.TURKEY).toLocalDate()), settings.ownTarget().orElse(null));
        }).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, tr("Bu ekranın bağlantısı kaldırıldı veya süresi doldu")));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(view);
    }

    @PostMapping(path = "/api/v1/screen", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> pair(@RequestBody Pairing input, HttpServletRequest request) {
        requirePersonal();
        return answer(request, diaries.pair(input.code(), screens::pair), Screens.LIFE);
    }

    @DeleteMapping("/api/v1/screen")
    ResponseEntity<Void> leave(@CookieValue(name = COOKIE, required = false) String token, HttpServletRequest request) {
        requirePersonal();
        diaries.in(token, key -> {
            screens.leave(key);
            return null;
        });
        return answer(request, "", Duration.ZERO);
    }

    private static ResponseEntity<Void> answer(HttpServletRequest request, String token, Duration life) {
        var cookie = ResponseCookie.from(COOKIE, token).path("/api/v1").httpOnly(true).secure(request.isSecure()).sameSite("Strict").maxAge(life).build();
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
    }

    private void requirePersonal() {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Örnek kipte ekran eşlenmez"));
    }
}
