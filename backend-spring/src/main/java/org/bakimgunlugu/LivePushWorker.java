package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.trKey;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.bakimgunlugu.LivePushStore.Saved;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kaynağı 5 dakikada bir okur ve her yeni ölçümü Apple üzerinden kilit ekranına yollar. Sürekli çalışması gereken tek
 * parçadır; bulutta API'den ayrı, tek kopyalı bir süreç olarak çalıştırılır (`push.worker`). Ayarı veritabanından izler.
 * İstek yokken işlemcisi duran bir ortamda `push.tick-code` verilir: zamanlayıcı yerine dışarıdan dakikada bir uyandırılır (PushTick).
 */
@Component
@ConditionalOnBooleanProperty("push.worker")
class LivePushWorker {
    private static final Logger LOG = LoggerFactory.getLogger(LivePushWorker.class);
    private static final Duration PERIOD = Duration.ofSeconds(5 * 60 + 15);
    /** iOS etkinliği 8 saatte bitirir; yenisi biraz önce başlatılır. */
    private static final Duration RENEW = Duration.ofMinutes(7 * 60 + 45);
    private static final long UNKNOWN = -1;

    private final Mode mode;
    private final JsonMapper json;
    private final ApplePush apple;
    private final ObservationRegistry observations;
    private final LivePushStore store;
    private final PhoneAlerts alerts;
    private final String sourceUrl;
    private final Duration retry;
    private final Duration poll;
    private final boolean woken;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("canli-seker").factory());

    // Aşağıdakilere yalnız zamanlayıcının tek iş parçacığı dokunur.
    private long revision = UNKNOWN;
    private Saved saved;
    /** Null ise yapılacak iş yoktur: ayar kapalı ya da kaynak girişi reddetti. */
    private LiveSource source;
    private Instant due = Instant.MIN;
    private volatile Instant lastSent = Instant.MIN;
    private int failures;

    LivePushWorker(Mode mode, CurrentDiary current, JsonMapper json, ApplePush apple, LivePushStore store, PhoneAlerts alerts, @Value("${push.source-url}") String sourceUrl,
            @Value("${push.retry}") Duration retry, @Value("${push.poll}") Duration poll, @Value("${push.tick-code}") String tickCode,
            ObservationRegistry observations, MeterRegistry meters) {
        // Görev tek günlüğün ayarını izler; birden çoğunda kimin ölçümünü kime yollayacağı belirsizdir.
        if (current.many()) throw new IllegalStateException("Birden çok günlükte push.worker=false olmalı");
        this.mode = mode;
        this.json = json;
        this.apple = apple;
        this.store = store;
        this.alerts = alerts;
        this.sourceUrl = sourceUrl.isEmpty() ? null : sourceUrl;
        this.retry = retry;
        this.poll = poll;
        this.woken = !tickCode.isBlank();
        this.observations = observations;
        // Güncelleme sessizce durursa uyarı kurulabilsin; ölçümün değeri yazılmaz, yalnız yaşı.
        Gauge.builder("live.push.reading.age", this, LivePushWorker::age).baseUnit("seconds").strongReference(true).register(meters);
    }

    /** Uzaktan güncelleme kapalıyken veya henüz ölçüm yokken değer bildirilmez. */
    private double age() {
        return lastSent.equals(Instant.MIN) ? Double.NaN : Duration.between(lastSent, Instant.now()).toSeconds();
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (ready() && !woken) timer.scheduleWithFixedDelay(this::tick, 0, poll.toMillis(), TimeUnit.MILLISECONDS);
    }

    private boolean ready() {
        return mode.personal() && apple.ready();
    }

    /** Sırası gelen işi yapar ve bitmesini bekler; yanıt verildikten sonra işlemci durabilir. */
    void wake() throws InterruptedException {
        if (!ready()) return;
        try {
            timer.submit(this::tick).get(50, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            LOG.warn("Uyandırılan güncelleme bitmedi: {}", e.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
        http.shutdownNow();
    }

    /** Hata dışarı çıkarsa zamanlayıcı durur; bu yüzden her hata burada karşılanır. */
    private void tick() {
        try {
            var current = store.revision();
            if (current != revision) use(current);
            if (source != null && !Instant.now().isBefore(due)) due = Instant.now().plus(update());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            if (timer.isShutdown()) return;
            LOG.error("Kilit ekranı güncellemesinde beklenmeyen hata", e);
            due = Instant.now().plus(backoff());
        }
    }

    private void use(long current) {
        source = null;
        due = Instant.MIN;
        lastSent = Instant.MIN;
        failures = 0;
        try {
            saved = store.load().orElse(null);
            if (saved != null) source = new LiveSource(http, json, saved.login(), sourceUrl);
        } catch (IllegalStateException e) {
            LOG.warn("Kilit ekranı güncellemesi açılamadı; telefondan yeniden açın");
        }
        revision = current;
    }

    /** Bir sonraki okumaya kadar beklenecek süreyi verir. Her okuma bir iz ve bir süre ölçümüdür. */
    private Duration update() throws InterruptedException {
        var observation = Observation.createNotStarted("live.push.update", observations);
        return observation.observeChecked(() -> update(observation));
    }

    private Duration update(Observation observation) throws InterruptedException {
        observation.lowCardinalityKeyValue("outcome", "ok");
        try {
            var readings = source.read();
            // Okuma sürerken kullanıcı ayarı değiştirdiyse sonuç kullanılmaz; sonraki turda yeni ayar alınır.
            if (store.revision() != revision) return Duration.ZERO;
            var wait = retry;
            if (!readings.isEmpty()) {
                // Uyarı kilit ekranını beklemez.
                alerts.glucose(readings);
                push(readings);
                var next = Duration.between(Instant.now(), readings.getLast().time().plus(PERIOD));
                if (next.isPositive()) wait = next.compareTo(PERIOD) < 0 ? next : PERIOD;
            }
            failures = 0;
            store.problem(null);
            return wait;
        } catch (LiveSource.Failure e) {
            observation.lowCardinalityKeyValue("outcome", e.needsSignIn ? "sign-in-needed" : "source-failed");
            store.problem(e.getMessage());
            if (e.needsSignIn) {
                LOG.warn("Kilit ekranı güncellemesi durdu: {}", e.getMessage());
                source = null;
            }
        } catch (IOException e) {
            LOG.warn("Kilit ekranı güncellenemedi: {}", e.getMessage());
            observation.lowCardinalityKeyValue("outcome", "push-failed");
            store.problem(trKey("Apple bildirim hizmeti güncellemeyi almadı"));
        }
        return backoff();
    }

    /** Hata sürdükçe seyrekleşir, en çok 5 dakikada bir denenir. */
    private Duration backoff() {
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
                Texts.use(saved.language());
                apple.start(saved.startToken(), saved.channel(), saved.person(), state);
                renew(new Saved(saved.login(), saved.person(), saved.startToken(), saved.channel(), now.getEpochSecond(), saved.language()));
            } catch (ApplePush.Rejected e) {
                if (e.status != 400 && e.status != 410) throw e;
                // Uygulama silinmiş veya anahtar değişmiş; uygulama açılınca yenisini yollar.
                LOG.warn("Telefon anahtarı artık geçerli değil: {}", e.getMessage());
                renew(new Saved(saved.login(), saved.person(), null, saved.channel(), saved.startedAt(), saved.language()));
            }
        } else if (fresh && last.isAfter(lastSent)) {
            apple.update(saved.channel(), state);
        }
        lastSent = last;
    }

    private void renew(Saved next) {
        saved = next;
        // Kullanıcı araya girdiyse sayaç eşleşmez ve sonraki turda onun ayarı alınır.
        revision = store.renew(revision, next).orElse(UNKNOWN);
    }
}
