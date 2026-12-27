package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** Metrikler, izler ve günlük satırları toplayıcıya gider ama kaydın içeriğini, gününü veya giriş bilgisini taşımaz. */
@ExtendWith(OutputCaptureExtension.class)
class TelemetryTest {
    private static final String CODE = "GIZLI-KURULUM-KODU";
    private static final String PASSWORD = "gizli uzun bir sifre";
    private static final String ID = "0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";

    @TempDir
    Path folder;

    private final ByteArrayOutputStream received = new ByteArrayOutputStream();
    private String cookies = "";
    private String token = "";

    @Test
    void sendsTracesAndMetricsWithoutHealthData(CapturedOutput output) throws Exception {
        var collector = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        collector.createContext("/v1/", x -> {
            synchronized (received) {
                received.write(x.getRequestURI().getPath().getBytes(StandardCharsets.UTF_8));
                x.getRequestBody().transferTo(received);
            }
            x.sendResponseHeaders(200, -1);
            x.close();
        });
        collector.start();
        var at = CareRules.iso(Instant.now().minusSeconds(3600));
        var day = CareRules.day(at).toString();
        try (var server = start("http://127.0.0.1:" + collector.getAddress().getPort())) {
            assertEquals(200, send(server, "GET", "/livez", null));
            assertEquals(200, send(server, "GET", "/readyz", null));
            assertEquals(401, send(server, "GET", "/actuator/health", null));
            send(server, "GET", "/api/v1/session", null);
            assertEquals(204, send(server, "POST", "/api/v1/account", "{\"setupCode\":\"" + CODE + "\",\"password\":\"" + PASSWORD + "\"}"));
            assertEquals(204, send(server, "PUT", "/api/v1/entries/" + ID, "{\"type\":\"meal\",\"effectiveAt\":\"" + at + "\",\"mealName\":\"Gizli mercimek\"}"));
            assertEquals(200, send(server, "GET", "/api/v1/days/" + day, null));
            // Bozuk istek ve beklenmeyen hata, içeriği hata iletisine taşır.
            assertEquals(400, send(server, "PUT", "/api/v1/entries/" + ID, "{\"type\":\"meal\",\"effectiveAt\":\"Gizli zaman\"}"));
            assertEquals(400, send(server, "PUT", "/api/v1/glucose", "{\"source\":\"Gizli kaynak\",\"readings\":\"Gizli liste\"}"));
            assertEquals(404, send(server, "GET", "/api/v1/gizli-adres/" + ID, null));
            assertEquals(204, send(server, "DELETE", "/api/v1/glucose?source=Gizli%20kaynak", null));
            server.getBean(org.springframework.jdbc.core.simple.JdbcClient.class).sql("UPDATE sealed_entry SET id = 'gizli-kimlik'").update();
            server.getBean(SharedState.class).change("diary", previous -> null);
            assertEquals(500, send(server, "GET", "/api/v1/days/" + day, null));
            assertThrows(IllegalStateException.class, () -> Observation.createNotStarted("deneme", server.getBean(ObservationRegistry.class))
                    .observe((Runnable) () -> {
                        throw new IllegalStateException("Gizli hata");
                    }));
            LoggerFactory.getLogger("deneme").warn("Hata", new IllegalStateException("Gizli ileti", new RuntimeException("Gizli neden")));
            waitFor(() -> text().contains("/v1/traces") && text().contains("/v1/metrics") && text().contains("/api/v1/entries/{id}"));
        } finally {
            collector.stop(0);
        }
        var sent = text();
        assertTrue(sent.contains("/api/v1/days/{day}") && sent.contains("http.server.requests") && sent.contains("account.attempts"), "Kalıp ve sayaç gitmeli");
        assertTrue(sent.contains("bakim-gunlugu"));
        var lines = output.getAll().lines().filter(l -> l.startsWith("{\"@timestamp\"")).toList();
        var json = JsonMapper.builder().build();
        assertTrue(lines.stream().map(json::readTree).anyMatch(l -> l.path("severity").asString("").equals("WARNING")
                && l.at("/error/stack_trace").asString("").contains("Caused by: java.lang.RuntimeException\n\tat ")), String.join("\n", lines));
        assertTrue(lines.stream().map(json::readTree).anyMatch(l -> l.has("traceId") || l.at("/trace/id").isString()), "Satır isteğin izine bağlanmalı");
        for (var secret : List.of("izli ", "gizli", "GIZLI", ID, day + "T", "days/" + day, "XSRF-TOKEN=")) {
            assertFalse(sent.contains(secret), "Toplayıcıya gitti: " + secret);
            if (!secret.equals(day + "T")) lines.forEach(l -> assertFalse(l.contains(secret), secret + ": " + l));
        }
    }

    private String text() {
        synchronized (received) {
            return received.toString(StandardCharsets.UTF_8);
        }
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        for (var i = 0; i < 100 && !condition.getAsBoolean(); i++) Thread.sleep(100);
        assertTrue(condition.getAsBoolean());
    }

    /** Bulut profili, PostgreSQL yerine SQLite ile. */
    private ConfigurableApplicationContext start(String collector) {
        return new SpringApplicationBuilder(Application.class).run("--spring.profiles.active=bulut", "--server.port=0",
                "--DIARY_KEY=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=", "--DIARY_CONSENT=false", "--DIARY_SETUP_CODE=" + CODE, "--spring.datasource.url=",
                "--spring.datasource.username=", "--spring.datasource.password=", "--diary.database=" + folder.resolve("gunluk.db"),
                "--TELEMETRY=true", "--management.opentelemetry.otlp.endpoint=" + collector, "--management.otlp.metrics.export.step=1s",
                "--management.opentelemetry.tracing.export.otlp.compression=none");
    }

    private int send(ConfigurableApplicationContext server, String method, String path, String body) throws Exception {
        var address = URI.create("http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port") + path);
        var request = HttpRequest.newBuilder(address).header("Content-Type", "application/json").header("Cookie", cookies).header("X-XSRF-TOKEN", token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        // Küme içindeki sağlık denetimi HTTPS bildirmez.
        if (!path.endsWith("z")) request.header("X-Forwarded-Proto", "https");
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            for (var cookie : response.headers().allValues("Set-Cookie")) {
                var pair = cookie.substring(0, cookie.indexOf(';'));
                if (pair.endsWith("=")) continue;
                if (pair.startsWith("XSRF-TOKEN=")) token = pair.substring("XSRF-TOKEN=".length());
                var name = pair.substring(0, pair.indexOf('=') + 1);
                cookies = java.util.stream.Stream.concat(java.util.Arrays.stream(cookies.split("; ")).filter(c -> !c.isEmpty() && !c.startsWith(name)),
                        java.util.stream.Stream.of(pair)).collect(java.util.stream.Collectors.joining("; "));
            }
            return response.statusCode();
        }
    }
}
