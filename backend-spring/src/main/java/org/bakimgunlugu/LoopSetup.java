package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Stream;
import org.bakimgunlugu.CareModel.Reminder;
import org.bakimgunlugu.CareModel.Todo;
import org.bakimgunlugu.LoopModel.Build;
import org.bakimgunlugu.LoopModel.Check;
import org.bakimgunlugu.LoopModel.Input;
import org.bakimgunlugu.LoopModel.LoopView;
import org.bakimgunlugu.LoopModel.Run;
import org.bakimgunlugu.LoopModel.Saved;
import org.bakimgunlugu.LoopModel.Step;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Loop/Trio kurulumunda nerede kalındığı ve derlemenin bitiş günü. Yalnız günlük sahibi görür (AccessRules'ta yazmaz). */
@Component
class LoopSetup {
    /** TestFlight derlemesi 90 gün sonra açılmaz: https://loopkit.github.io/loopdocs/browser/automatic/ */
    static final int LIFETIME_DAYS = 90;
    private static final int SOON_DAYS = 30;
    private static final int URGENT_DAYS = 7;
    private static final Duration BETWEEN_CHECKS = Duration.ofMinutes(1);
    private static final String ACCOUNT = "[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}";
    /** FASTLANE_ISSUER_ID bu biçimdedir ve yanlışlıkla hesap adı yerine yapıştırılabilir. */
    private static final String UUID_FORM = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";

    private final Settings settings;
    private final LoopBuilds builds;
    private final Mode mode;

    LoopSetup(Settings settings, LoopBuilds builds, Mode mode) {
        this.settings = settings;
        this.builds = builds;
        this.mode = mode;
    }

    LoopView view(Instant now) {
        return view(settings.loop().orElse(null), now);
    }

    void save(Input input, Instant now) {
        var old = settings.loop().orElse(null);
        var github = input.github() == null || input.github().isBlank() ? null : input.github().strip();
        CareInput.require(github == null || github.matches(ACCOUNT) && !github.matches(UUID_FORM),
                tr("GitHub adı yalnız harf, rakam ve tireden oluşur. Buraya şifre, anahtar veya jeton yazmayın."));
        var done = input.done() == null ? List.<String>of() : input.done();
        CareInput.require(LoopGuide.CODES.containsAll(done), tr("Listedeki madde geçersiz"));
        var accepted = Boolean.TRUE.equals(input.accepted());
        CareInput.require(accepted || input.app() == null && github == null && done.isEmpty() && input.builtOn() == null, tr("Önce uyarıyı okuyup onaylayın"));
        CareInput.require(input.builtOn() == null || !input.builtOn().isAfter(CareRules.day(CareRules.iso(now))) && input.builtOn().getYear() >= 2020, tr("Derleme günü gelecekte veya çok eski olamaz"));
        // Başka hesabın veya uygulamanın sonucu yenisininki gibi görünmesin.
        var same = old != null && old.app() == input.app() && github != null && github.equalsIgnoreCase(old.github());
        settings.saveLoop(new Saved(input.app(), github, done.stream().distinct().toList(), !accepted ? null : old != null && old.acceptedAt() != null ? old.acceptedAt() : CareRules.iso(now),
                input.builtOn(), same ? old.check() : null));
    }

    LoopView check(Instant now) {
        var saved = settings.loop().orElse(null);
        CareInput.require(saved != null && saved.app() != null && saved.github() != null, tr("Önce uygulamayı seçip GitHub adınızı yazın"));
        // Örnek kipte saat sabittir.
        if (mode.personal() && saved.check() != null && CareRules.instant(saved.check().at()).plus(BETWEEN_CHECKS).isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, tr("Az önce denetlendi. Bir dakika sonra yeniden deneyin."));
        }
        var check = builds.check(saved.app(), saved.github(), now);
        // GitHub eski çalışmaları siler; kopya yerindeyken bilinen son derleme günü kaybolmasın.
        if (check.builtAt() == null && check.fork().equals("ok") && saved.check() != null) {
            check = new Check(check.at(), check.fork(), check.validate(), check.identifiers(), check.build(), saved.check().builtAt());
        }
        var next = saved.checked(check);
        settings.saveLoop(next);
        return view(next, now);
    }

    void delete() {
        settings.deleteLoop();
    }

    static LoopView view(Saved saved, Instant now) {
        var accepted = saved != null && saved.acceptedAt() != null;
        var app = saved == null ? null : saved.app();
        return new LoopView(LoopGuide.warnings(), accepted, LoopGuide.apps(), LoopGuide.devices(), app, saved == null ? null : saved.github(), saved == null ? List.of() : saved.done(),
                accepted && app != null ? steps(saved) : List.of(), saved == null || saved.check() == null ? null : saved.check().at(),
                build(saved, now), saved == null ? null : saved.builtOn(), LoopGuide.note());
    }

    private static List<Step> steps(Saved saved) {
        var check = saved.check();
        var read = new HashSet<String>();
        if (check != null) {
            if (check.fork().equals("ok")) read.addAll(List.of("github", "fork"));
            if (check.validate() == Run.ok) read.addAll(List.of("secrets", "validate"));
            if (check.identifiers() == Run.ok) read.add("identifiers");
            if (check.builtAt() != null) read.addAll(LoopGuide.BEFORE_BUILD);
            if (check.builtAt() != null) read.add("build");
        }
        var steps = new ArrayList<Step>();
        var nextGiven = false;
        for (var text : LoopGuide.steps(saved.app())) {
            var result = check == null ? null : result(text.code(), saved, check);
            String status, by = null;
            if (result != null) status = result.status();
            else if (read.contains(text.code()) || saved.done().contains(text.code())) {
                status = "done";
                by = read.contains(text.code()) ? "github" : "self";
            } else status = nextGiven ? "open" : "next";
            if (!status.equals("done")) nextGiven = true;
            steps.add(new Step(text.code(), text.title(), text.lines(), text.links(), status, by, result == null ? null : result.message()));
        }
        return steps;
    }

    private record Result(String status, String message) {}

    /** Yalnız dikkat isteyen sonuç; başarılı veya hiç çalışmamış olan için null. */
    private static Result result(String code, Saved saved, Check check) {
        return switch (code) {
            case "fork" -> switch (check.fork()) {
                case "missing" -> new Result("failed", tr("{0}/{1} bulunamadı. Hesap adını kontrol edin; kopyanın adı değişmemiş ve herkese açık olmalı.", saved.github(), saved.app().repository));
                case "other" -> new Result("failed", tr("{0}/{1}, resmî {2} projesinin kopyası görünmüyor. Derlemeden önce nereden kopyaladığınızı kontrol edin.",
                        saved.github(), saved.app().repository, saved.app().official));
                default -> null;
            };
            case "validate" -> run(check.validate(), check.build(), tr("Son doğrulama başarısız. Değerlerden birinin adı veya kendisi yanlış olabilir; çalışmanın günlüğünü açıp resmî hata sayfasıyla karşılaştırın."));
            case "identifiers" -> run(check.identifiers(), check.build(), tr("Son çalışma başarısız. Önce değerlerin doğrulandığından emin olun, sonra çalışmanın günlüğüne bakın."));
            case "build" -> run(check.build(), Run.none, tr("Son derleme başarısız. Çalışmanın günlüğünü açıp resmî hata sayfasıyla karşılaştırın. Uygulama kaydını, kopyayı veya hesabı silmeyin."));
            default -> null;
        };
    }

    /** Sonradan derleme yeşil olduysa önceki adımın eski hatası gösterilmez. */
    private static Result run(Run run, Run later, String failed) {
        if (later == Run.ok) return null;
        return switch (run) {
            case failed -> new Result("failed", failed);
            case noMac -> new Result("failed", tr("GitHub işi başlatacak bilgisayar ayıramadı. Büyük olasılıkla sizin ayarlarınızda hata yok; değerleri ve sertifikaları değiştirmeden sonra yeniden çalıştırın."));
            case running -> new Result("running", tr("Çalışıyor. Bitince yeniden denetleyin."));
            case ok, none -> null;
        };
    }

    /** GitHub'da görülen ile kişinin yazdığı günün yenisi; ikisi de yoksa null. */
    private static Build build(Saved saved, Instant now) {
        if (saved == null) return null;
        var read = saved.check() == null || saved.check().builtAt() == null ? null : CareRules.day(saved.check().builtAt());
        var own = saved.builtOn();
        if (read == null && own == null) return null;
        var fromGitHub = own == null || read != null && !read.isBefore(own);
        var built = fromGitHub ? read : own;
        var expires = built.plusDays(LIFETIME_DAYS);
        var left = ChronoUnit.DAYS.between(CareRules.day(CareRules.iso(now)), expires);
        return new Build(built, expires, left, left <= 0 ? "expired" : left <= URGENT_DAYS ? "urgent" : left <= SOON_DAYS ? "soon" : "ok", fromGitHub ? "github" : "self");
    }

    /** Bakım bölümünün yapılacakları ve telefon bildirimleri. Derleme günü bilinmiyorsa boştur. */
    CareModel.CareView addTo(CareModel.CareView view, Instant now) {
        var saved = settings.loop().orElse(null);
        var build = build(saved, now);
        if (build == null || saved.app() == null) return view;
        return view.withTodos(todo(saved.app().title, build)).with(reminders(saved.app().title, build.expiresOn(), now));
    }

    private static List<Todo> todo(String name, Build build) {
        return switch (build.status()) {
            case "expired" -> List.of(new Todo("stop", tr("{0} derlemesinin 90 günü doldu; uygulama açılmayabilir. Yeniden derleyip kurun, o zamana kadar yedek planınızı kullanın", name)));
            case "urgent" -> List.of(new Todo("stop", tr("{0} derlemesinin süresi {1} gün sonra doluyor; bugün yeniden derleyin", name, build.daysLeft())));
            case "soon" -> List.of(new Todo("caution", tr("{0} derlemesinin süresi {1} gün sonra doluyor; yeniden derleyin", name, build.daysLeft())));
            default -> List.of();
        };
    }

    private static List<Reminder> reminders(String name, LocalDate expires, Instant now) {
        return Stream.of(SOON_DAYS, URGENT_DAYS, 1)
                .map(days -> new Reminder("loop-" + days, CareRules.iso(expires.minusDays(days).atTime(10, 0).toInstant(CareRules.TURKEY)), tr("{0} uygulamasını yeniden derleyin", name),
                        tr("Süresi {0} gün sonra doluyor; dolunca açılmaz. Derlediyseniz Bakım bölümünden yeniden denetleyin.", days)))
                .filter(r -> CareRules.instant(r.at()).isAfter(now)).toList();
    }
}
