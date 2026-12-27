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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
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
    private static final int AT_ONCE = 32;

    private final Mode mode;
    private final CurrentDiary current;
    private final Diaries diaries;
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
    private final ExecutorService work = Executors.newVirtualThreadPerTaskExecutor();
    /** Bütün günlükler birden bağlantı havuzunu tüketmesin; istekler de aynı havuzdan alır. */
    private final Semaphore slots = new Semaphore(AT_ONCE);
    /** Her günlüğün kendi izleyicisi; değerler birbirine karışmaz. */
    private final Map<String, Follower> followers = new ConcurrentHashMap<>();

    LivePushWorker(Mode mode, CurrentDiary current, Diaries diaries, JsonMapper json, ApplePush apple, LivePushStore store, PhoneAlerts alerts, @Value("${push.source-url}") String sourceUrl,
            @Value("${push.retry}") Duration retry, @Value("${push.poll}") Duration poll, @Value("${push.tick-code}") String tickCode,
            ObservationRegistry observations, MeterRegistry meters) {
        this.mode = mode;
        this.current = current;
        this.diaries = diaries;
        this.json = json;
        this.apple = apple;
        this.store = store;
        this.alerts = alerts;
        this.sourceUrl = sourceUrl.isEmpty() ? null : sourceUrl;
        this.retry = retry;
        this.poll = poll;
        this.woken = !tickCode.isBlank();
        this.observations = observations;
        // Güncelleme sessizce durursa uyarı kurulabilsin; ölçümün değeri ve günlüğün kimliği yazılmaz, yalnız en eskisinin yaşı.
        Gauge.builder("live.push.reading.age", this, LivePushWorker::age).baseUnit("seconds").strongReference(true).register(meters);
    }

    /** Uzaktan güncelleme kapalıyken veya henüz ölçüm yokken değer bildirilmez. */
    private double age() {
        return followers.values().stream().map(f -> f.lastSent).filter(sent -> !sent.equals(Instant.MIN)).mapToDouble(sent -> Duration.between(sent, Instant.now()).toSeconds()).max().orElse(Double.NaN);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (ready() && !woken) timer.scheduleWithFixedDelay(this::round, 0, poll.toMillis(), TimeUnit.MILLISECONDS);
    }

    private boolean ready() {
        return mode.personal() && apple.ready();
    }

    /** Sırası gelen işi yapar ve bitmesini bekler; yanıt verildikten sonra işlemci durabilir. */
    void wake() throws InterruptedException {
        if (!ready()) return;
        var until = Instant.now().plusSeconds(50);
        try {
            for (var one : round()) one.get(Math.max(0, Duration.between(Instant.now(), until).toMillis()), TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            LOG.warn("Uyandırılan güncelleme bitmedi: {}", e.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
        work.shutdownNow();
        http.shutdownNow();
    }

    /** Her günlüğe ayrı iş parçacığında bakar; birinin yavaş veya bozuk kaynağı ötekileri bekletmez. Hata dışarı çıkarsa zamanlayıcı durur. */
    private List<Future<?>> round() {
        try {
            var all = current.many() ? diaries.all() : List.of(CurrentDiary.MAIN);
            followers.keySet().retainAll(Set.copyOf(all));
            var started = new ArrayList<Future<?>>();
            for (var diary : all) started.add(work.submit(() -> follow(diary)));
            return started;
        } catch (RuntimeException e) {
            if (!timer.isShutdown()) LOG.error("Kilit ekranı güncellemesi başlatılamadı", e);
            return List.of();
        }
    }

    private void follow(String diary) {
        var follower = followers.computeIfAbsent(diary, id -> new Follower());
        // Yavaş bir kaynağın önceki turu sürüyorsa beklenmez; turlar da birikmez.
        if (!follower.busy.tryLock()) return;
        try {
            slots.acquire();
            try {
                diaries.run(diary, follower::tick);
            } finally {
                slots.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // Günlük bu sırada silinmiş olabilir; ötekiler sürer.
            if (!timer.isShutdown()) LOG.warn("Bir günlüğün kilit ekranı güncellenemedi: {}", e.getClass().getSimpleName());
        } finally {
            follower.busy.unlock();
        }
    }

    /** Bir günlüğün kaynağını izler. */
    private class Follower {
        private final ReentrantLock busy = new ReentrantLock();
        // Aşağıdakilere yalnız kilidi alan dokunur.
        private long revision = UNKNOWN;
        private Saved saved;
        /** Null ise yapılacak iş yoktur: ayar kapalı ya da kaynak girişi reddetti. */
        private LiveSource source;
        private Instant due = Instant.MIN;
        private volatile Instant lastSent = Instant.MIN;
        private int failures;

        void tick() {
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
}
