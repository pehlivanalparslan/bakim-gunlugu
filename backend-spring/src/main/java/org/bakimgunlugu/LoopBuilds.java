package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.stream.StreamSupport;
import org.bakimgunlugu.LoopModel.App;
import org.bakimgunlugu.LoopModel.Check;
import org.bakimgunlugu.LoopModel.Run;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kişinin Loop/Trio kopyasındaki çalışmaların sonucu. Kopya herkese açık olduğu için GitHub'ın girişsiz adresinden okunur; şifre veya jeton
 * gönderilmez, hiçbir çalışma başlatılmaz. Girişsiz sınır, sunucu adresi başına saatte 60 istektir; bir denetim en çok 8 istek yapar.
 */
@Component
class LoopBuilds {
    private static final Duration LIMIT = Duration.ofSeconds(15);
    /** Zamanlanmış çalışma, derlenecek bir şey yokken de yeşil bitebilir. Gerçek derleme 15-30 dakika sürer; kısa çalışma yüklenmiş sayılmaz. */
    private static final Duration SHORTEST_BUILD = Duration.ofMinutes(5);
    /** Son gerçek derleme bu kadar yeşil çalışmanın içinde aranır. */
    private static final int LOOK_BACK = 5;

    private final JsonMapper json;
    private final String url;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(LIMIT).followRedirects(HttpClient.Redirect.NORMAL).build();

    LoopBuilds(JsonMapper json, @Value("${loop.github-url}") String url) {
        this.json = json;
        this.url = url;
    }

    /** account, LoopSetup'ta denetlenmiş GitHub adıdır. */
    Check check(App app, String account, Instant now) {
        var at = CareRules.iso(now);
        var path = "/repos/" + account + "/" + app.repository;
        var copy = get(path);
        if (copy == null) return new Check(at, "missing", Run.none, Run.none, Run.none, null);
        if (!isCopyOf(copy, app)) return new Check(at, "other", Run.none, Run.none, Run.none, null);
        var reply = get(path + "/actions/runs?per_page=100");
        var runs = reply == null ? List.<JsonNode>of() : StreamSupport.stream(reply.path("workflow_runs").spliterator(), false).toList();
        var builds = named(runs, "build " + app.title);
        return new Check(at, "ok", last(path, named(runs, "validate secrets")), last(path, named(runs, "add identifiers")), last(path, builds), builtAt(path, builds));
    }

    private static boolean isCopyOf(JsonNode copy, App app) {
        return List.of("parent", "source").stream().anyMatch(key -> copy.path(key).path("full_name").asString("").equalsIgnoreCase(app.official));
    }

    /** GitHub en yenisini başa yazar. Adlar belgelerdeki "1. Validate Secrets" gibidir; numarası değişebilir. */
    private static List<JsonNode> named(List<JsonNode> runs, String name) {
        return runs.stream().filter(r -> r.path("name").asString("").toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))).toList();
    }

    /** İptal edilen veya atlanan çalışma sonuç değildir; ondan önceki geçerlidir. */
    private Run last(String path, List<JsonNode> runs) {
        for (var run : runs) {
            if (!run.path("status").asString("").equals("completed")) return Run.running;
            switch (run.path("conclusion").asString("")) {
                case "success" -> { return Run.ok; }
                case "failure", "timed_out", "startup_failure" -> { return noMac(path, run) ? Run.noMac : Run.failed; }
                default -> { }
            }
        }
        return Run.none;
    }

    /** Bilgisayar atanmadan düşen işin hiç adımı yoktur. */
    private boolean noMac(String path, JsonNode run) {
        return jobs(path, run).stream().filter(j -> j.path("conclusion").asString("").equals("failure")).anyMatch(j -> j.path("steps").isEmpty());
    }

    private String builtAt(String path, List<JsonNode> builds) {
        return builds.stream().filter(r -> r.path("conclusion").asString("").equals("success")).limit(LOOK_BACK)
                .flatMap(r -> jobs(path, r).stream()).filter(LoopBuilds::isBuild).findFirst().map(j -> CareRules.iso(Instant.parse(j.path("completed_at").asString()))).orElse(null);
    }

    private static boolean isBuild(JsonNode job) {
        if (!job.path("conclusion").asString("").equals("success") || !job.path("started_at").isString() || !job.path("completed_at").isString()) return false;
        return Duration.between(Instant.parse(job.path("started_at").asString()), Instant.parse(job.path("completed_at").asString())).compareTo(SHORTEST_BUILD) >= 0;
    }

    private List<JsonNode> jobs(String path, JsonNode run) {
        var reply = get(path + "/actions/runs/" + run.path("id").asLong() + "/jobs?per_page=50");
        return reply == null ? List.of() : StreamSupport.stream(reply.path("jobs").spliterator(), false).toList();
    }

    /** Bulunamayan veya gizli olan için null. */
    private JsonNode get(String path) {
        try {
            var request = HttpRequest.newBuilder(URI.create(url + path)).timeout(LIMIT).header("Accept", "application/vnd.github+json").header("User-Agent", "T1DSetupGuide/1.0").build();
            var reply = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            return switch (reply.statusCode()) {
                case 200 -> json.readTree(reply.body());
                case 404 -> null;
                case 403, 429 -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, tr("GitHub şu an bu sunucudan daha çok soru kabul etmiyor. Bir saat sonra yeniden deneyin."));
                default -> throw new IOException("Durum " + reply.statusCode());
            };
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, tr("GitHub'a ulaşılamadı. Biraz sonra yeniden deneyin."), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, tr("GitHub'a ulaşılamadı. Biraz sonra yeniden deneyin."), e);
        }
    }
}
