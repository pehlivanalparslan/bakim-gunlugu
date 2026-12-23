package org.bakimgunlugu;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sensörden uzaktaki iPhone için: kaynağı 5 dakikada bir okur ve her yeni ölçümü Apple üzerinden kilit ekranına yollar.
 * Kaynağın girişi yalnız kullanıcı telefonda açarsa buraya gelir ve şifreli saklanır.
 */
@RestController
@RequestMapping("/api/v1/live-push")
class LivePush {
    record Request(LiveSource.Login login, String person, String startToken) {}

    record Reply(String channel) {}

    /** `ready`: Apple anahtarı ayarlı. `problem`: güncelleme durduysa nedeni. */
    record Status(boolean ready, boolean on, String problem) {}

    /** Şifreli saklanan içerik. */
    record Saved(LiveSource.Login login, String person, String startToken, String channel, long startedAt) {}

    private static final Logger LOG = LoggerFactory.getLogger(LivePush.class);
    private static final String ID = "live-push";
    private static final Duration PERIOD = Duration.ofSeconds(5 * 60 + 15);
    /** iOS etkinliği 8 saatte bitirir; yenisi biraz önce başlatılır. */
    private static final Duration RENEW = Duration.ofMinutes(7 * 60 + 45);

    private final Mode mode;
    private final JdbcClient db;
    private final Seal seal;
    private final JsonMapper json;
    private final ApplePush apple;
    private final String sourceUrl;
    private final Duration retry;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("canli-seker").factory());
    private Saved saved;
    private LiveSource source;
    private Instant lastSent = Instant.MIN;
    private int failures;
    private String problem;
    /** Kayıt değişince artar; önceki ayarla süren okuma sonucunu kullanmaz. */
    private int version;

    LivePush(Mode mode, JdbcClient db, Seal seal, JsonMapper json, ApplePush apple, @Value("${push.source-url}") String sourceUrl,
            @Value("${push.retry}") Duration retry) {
        this.mode = mode;
        this.db = db;
        this.seal = seal;
        this.json = json;
        this.apple = apple;
        this.sourceUrl = sourceUrl.isEmpty() ? null : sourceUrl;
        this.retry = retry;
    }

    @EventListener(ApplicationReadyEvent.class)
    synchronized void resume() {
        if (!mode.personal() || !apple.ready()) return;
        try {
            db.sql("SELECT payload FROM live_push").query((row, n) -> row.getBytes("payload")).optional()
                    .ifPresent(sealed -> use(json.readValue(seal.open(ID, sealed), Saved.class)));
        } catch (RuntimeException e) {
            LOG.warn("Kilit ekranı güncellemesi açılamadı; telefondan yeniden açın");
        }
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
        http.shutdownNow();
    }

    @GetMapping
    synchronized Status status() {
        return new Status(apple.ready(), saved != null, problem);
    }

    /** Telefon, etkinliği başlattığında veya giriş değiştiğinde çağırır. */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    synchronized Reply turnOn(@RequestBody Request input) {
        if (!mode.personal()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Örnek kipte yoktur");
        if (!apple.ready()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Sunucuda Apple bildirim anahtarı ayarlı değil");
        if (input.login() == null || !input.login().valid()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Kaynak girişi eksik");
        if (input.startToken() != null && !input.startToken().matches("[0-9a-f]{32,400}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Telefon anahtarı geçersiz");
        }
        String channel;
        try {
            // Kaynak değişince eski kanaldaki telefon yeni kişinin değerini almasın.
            channel = saved != null && saved.login().equals(input.login()) ? saved.channel() : apple.createChannel();
        } catch (IOException e) {
            LOG.warn("Apple kanalı açılamadı: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Apple bildirim hizmetine ulaşılamadı");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Sunucu kapanıyor");
        }
        var next = new Saved(input.login(), input.person(), input.startToken(), channel, Instant.now().getEpochSecond());
        store(next);
        use(next);
        return new Reply(channel);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    synchronized void turnOff() {
        db.sql("DELETE FROM live_push").update();
        saved = null;
        source = null;
        problem = null;
        version++;
    }

    private void store(Saved next) {
        db.sql("INSERT INTO live_push (id, payload) VALUES (1, :payload) ON CONFLICT (id) DO UPDATE SET payload = excluded.payload")
                .param("payload", seal.close(ID, json.writeValueAsBytes(next))).update();
    }

    private void use(Saved next) {
        saved = next;
        source = new LiveSource(http, json, next.login(), sourceUrl);
        lastSent = Instant.MIN;
        failures = 0;
        problem = null;
        var current = ++version;
        timer.execute(() -> tick(current));
    }

    private void tick(int current) {
        LiveSource from;
        synchronized (this) {
            if (current != version) return;
            from = source;
        }
        var wait = retry;
        try {
            var readings = from.read();
            synchronized (this) {
                if (current != version) return;
                if (!readings.isEmpty()) {
                    var last = readings.getLast().time();
                    push(readings);
                    var next = Duration.between(Instant.now(), last.plus(PERIOD));
                    if (next.isPositive()) wait = next.compareTo(PERIOD) < 0 ? next : PERIOD;
                }
                failures = 0;
                problem = null;
            }
        } catch (LiveSource.Failure e) {
            synchronized (this) {
                if (current != version) return;
                problem = e.getMessage();
                if (e.needsSignIn) {
                    LOG.warn("Kilit ekranı güncellemesi durdu: {}", problem);
                    return;
                }
            }
            wait = backoff();
        } catch (IOException e) {
            LOG.warn("Kilit ekranı güncellenemedi: {}", e.getMessage());
            synchronized (this) {
                problem = "Apple bildirim hizmeti güncellemeyi almadı";
            }
            wait = backoff();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (RuntimeException e) {
            LOG.error("Kilit ekranı güncellemesinde beklenmeyen hata", e);
            wait = backoff();
        }
        if (!timer.isShutdown()) timer.schedule(() -> tick(current), wait.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Hata sürdükçe seyrekleşir, en çok 5 dakikada bir denenir. */
    private synchronized Duration backoff() {
        var wait = retry.multipliedBy(1L << Math.min(failures++, 4));
        return wait.compareTo(Duration.ofMinutes(5)) < 0 ? wait : Duration.ofMinutes(5);
    }

    private void push(List<LiveReading> readings) throws IOException, InterruptedException {
        var last = readings.getLast().time();
        var state = LiveReading.State.of(readings);
        var now = Instant.now();
        // Eski değerle yeni etkinlik başlatılmaz.
        var fresh = last.plus(LiveReading.STALE).isAfter(now);
        if (saved.startToken() != null && fresh && Instant.ofEpochSecond(saved.startedAt()).plus(RENEW).isBefore(now)) {
            apple.end(saved.channel(), state);
            try {
                apple.start(saved.startToken(), saved.channel(), saved.person(), state);
                saved = new Saved(saved.login(), saved.person(), saved.startToken(), saved.channel(), now.getEpochSecond());
            } catch (ApplePush.Rejected e) {
                if (e.status != 400 && e.status != 410) throw e;
                // Uygulama silinmiş veya anahtar değişmiş; uygulama açılınca yenisini yollar.
                LOG.warn("Telefon anahtarı artık geçerli değil: {}", e.getMessage());
                saved = new Saved(saved.login(), saved.person(), null, saved.channel(), saved.startedAt());
            }
            store(saved);
        } else if (fresh && last.isAfter(lastSent)) {
            apple.update(saved.channel(), state);
        }
        lastSent = last;
    }
}
