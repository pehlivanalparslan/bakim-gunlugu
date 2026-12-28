package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trOf;

import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.bakimgunlugu.Plan.Feature;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Kimin hangi pakette olduğu ve paketin izin verdikleri. Paket hesabındır; günlükte, katılan kişinin değil günlük sahibinin paketi geçer.
 * `plans.enabled` kapalıyken (varsayılan) ve tek günlüklü sunucuda her şey herkese açıktır.
 * Paket bitince yalnız yeni iş durur: eklenmiş kişi, günlük, belge ve kayıt görünür ve kullanılır kalır.
 */
@Component
class Plans {
    static final Duration TRIAL = Duration.ofDays(14);

    /** Bize her kullanımda maliyeti olan servisler. */
    enum Service {
        PHOTO(Feature.PHOTO), COMMENT(Feature.AI);

        final Feature feature;

        Service(Feature feature) {
            this.feature = feature;
        }
    }

    /** ends: bitiş; süresizse veya ücretsizse null. */
    record Current(Plan plan, boolean trial, Instant ends) {
        private static final Current FREE = new Current(Plan.FREE, false, null);
    }

    private record Row(Plan plan, boolean trial, Long ends, Long trialAt) {}

    private final boolean enabled;
    private final List<Integer> photos;
    private final List<Integer> comments;
    private final List<Integer> documentMegabytes;
    private final CurrentDiary current;
    private final People people;
    private final Clock clock;
    private final JdbcClient db;

    Plans(DataSource main, CurrentDiary current, People people, Clock clock, @Value("${plans.enabled}") boolean enabled, @Value("${plans.monthly-photos}") List<Integer> photos,
            @Value("${plans.monthly-comments}") List<Integer> comments, @Value("${plans.document-mb}") List<Integer> documentMegabytes) {
        if (enabled && !current.many()) throw new IllegalStateException("Paketler hesaba bağlıdır: plans.enabled=true yalnız diary.many=true ile kullanılır");
        for (var limits : List.of(photos, comments, documentMegabytes)) {
            if (limits.size() != Plan.values().length || limits.stream().anyMatch(l -> l < 0)) throw new IllegalStateException("Paket sınırları sırayla ücretsiz, bireysel ve aile için verilir: 0,30,60");
        }
        this.enabled = enabled;
        this.photos = photos;
        this.comments = comments;
        this.documentMegabytes = documentMegabytes;
        this.current = current;
        this.people = people;
        this.clock = clock;
        db = JdbcClient.create(main);
    }

    boolean enabled() {
        return enabled;
    }

    // Kimin paketi

    /** Sunucuyu yöneten kişiye paket sınırı yoktur. */
    Current of(String person) {
        if (people.isOperator(person)) return new Current(Plan.FAMILY, false, null);
        return row(person).filter(r -> r.plan() != Plan.FREE && (r.ends() == null || r.ends() > clock.millis()))
                .map(r -> new Current(r.plan(), r.trial(), r.ends() == null ? null : Instant.ofEpochMilli(r.ends()))).orElse(Current.FREE);
    }

    /** Açık günlüğün paketi: sahibininki. Sahibi henüz katılmamış günlük ücretsizdir. */
    Current here() {
        return owner().map(this::of).orElse(Current.FREE);
    }

    private Optional<String> owner() {
        return db.sql("SELECT person FROM server_membership WHERE diary = :diary AND member = :owner").param("diary", current.id()).param("owner", Person.OWNER).query(String.class).optional();
    }

    boolean trialAvailable(String person) {
        return of(person).plan() == Plan.FREE && row(person).map(Row::trialAt).isEmpty();
    }

    /** Aile paketini bir kez, ödeme bilgisi istemeden dener; süre bitince kendiliğinden ücretsize döner. */
    void startTrial(String person) {
        requireEnabled();
        var now = clock.instant();
        // Ücretli paketi süren kişinin paketi denemeyle ezilmesin; iki istekten yalnız biri başlatır.
        var started = trialAvailable(person) ? db.sql("INSERT INTO server_plan (person, plan, trial, ends, trial_at) VALUES (:person, :plan, 1, :ends, :now) ON CONFLICT (person) DO UPDATE "
                + "SET plan = excluded.plan, trial = 1, ends = excluded.ends, trial_at = excluded.trial_at WHERE server_plan.trial_at IS NULL")
                .param("person", person).param("plan", Plan.FAMILY.name()).param("ends", now.plus(TRIAL).toEpochMilli()).param("now", now.toEpochMilli()).update() : 0;
        if (started == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Deneme süresi bir kez kullanılabilir"));
    }

    /** Paketi belirleyen tek yer. Mağaza ödemesi bağlanınca doğrulanan satın alma da buraya yazılır. ends null ise süresizdir. */
    void grant(String person, Plan plan, Instant ends) {
        requireEnabled();
        db.sql("INSERT INTO server_plan (person, plan, trial, ends, trial_at) VALUES (:person, :plan, 0, :ends, NULL) ON CONFLICT (person) DO UPDATE SET plan = excluded.plan, trial = 0, ends = excluded.ends")
                .param("person", person).param("plan", plan.name()).param("ends", ends == null ? null : ends.toEpochMilli(), Types.BIGINT).update();
    }

    private Optional<Row> row(String person) {
        return db.sql("SELECT plan, trial, ends, trial_at FROM server_plan WHERE person = :person").param("person", person).query((r, n) -> {
            // SQLite sürücüsü BIGINT'i küçük sayılarda Integer döndürür.
            var ends = (Number) r.getObject("ends");
            var trialAt = (Number) r.getObject("trial_at");
            return new Row(Plan.valueOf(r.getString("plan")), r.getInt("trial") == 1, ends == null ? null : ends.longValue(), trialAt == null ? null : trialAt.longValue());
        }).optional();
    }

    private void requireEnabled() {
        if (!enabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Bu sunucuda paket yok"));
    }

    // Açık günlükte neye izin var

    void require(Feature feature) {
        if (lacks(feature)) throw needs(feature);
    }

    boolean lacks(Feature feature) {
        return enabled && !here().plan().features.contains(feature);
    }

    /** Açık günlüğe eklenebilecek kişi sayısı; sınır yoksa null. Günlüğün kaydı kilitlenmeden önce sorulmalıdır. */
    Integer caregivers() {
        return enabled ? here().plan().caregivers : null;
    }

    /** Açık günlükteki belge dosyalarının toplam sınırı (bayt); sınır yoksa null. */
    Long documentBytes() {
        return enabled ? documentMegabytes(here().plan()) * 1_000_000L : null;
    }

    static ResponseStatusException tooManyCaregivers(int limit) {
        return refused(Plan.FAMILY, tr("Bu günlüğün paketinde aynı anda en çok {0} bakım veren olabilir. Eklenmiş kişilerin erişimi sürer; daha fazlası {1} paketindedir", limit, trOf(Plan.FAMILY.title)));
    }

    ResponseStatusException documentsFull(long limit) {
        return refused(here().plan() == Plan.FREE ? Plan.INDIVIDUAL : null, tr("Bu günlüğün belge alanı ({0} MB) doldu. Eklenmiş belgeler durur; yer açmak için gerekmeyen dosyaları silin", limit / 1_000_000));
    }

    void requireDiary(String person, int owned) {
        if (enabled && owned >= of(person).plan().diaries) throw refused(Plan.FAMILY, tr("Birden çok günlük {0} paketindedir", trOf(Plan.FAMILY.title)));
    }

    // Aylık haklar

    int monthly(Service service, Current plan) {
        // Denemede ödeme yoktur; servis maliyeti küçük paketinki kadar olsun.
        return (service == Service.PHOTO ? photos : comments).get((plan.trial() ? Plan.INDIVIDUAL : plan.plan()).ordinal());
    }

    private int used(Service service, String person) {
        return db.sql("SELECT used FROM server_usage WHERE person = :person AND service = :service AND used_month = :month").param("person", person).param("service", service.name())
                .param("month", month()).query(Integer.class).optional().orElse(0);
    }

    int usedHere(Service service) {
        return owner().map(person -> used(service, person)).orElse(0);
    }

    /** Bir hakkı servise gitmeden önce düşer. Dönen iş, sonuç alınamazsa hakkı geri verir. */
    Runnable take(Service service) {
        if (!enabled) return () -> {};
        var plan = here();
        if (!plan.plan().features.contains(service.feature)) throw needs(service.feature);
        var person = owner().orElseThrow();
        var limit = monthly(service, plan);
        var month = month();
        // Aynı anda gelen istekler sınırı aşamaz.
        var taken = limit == 0 ? 0 : db.sql("INSERT INTO server_usage (person, service, used_month, used) VALUES (:person, :service, :month, 1) ON CONFLICT (person, service, used_month) DO UPDATE "
                + "SET used = server_usage.used + 1 WHERE server_usage.used < :limit").param("person", person).param("service", service.name()).param("month", month).param("limit", limit).update();
        if (taken == 0) {
            throw refused(plan.plan() == Plan.FAMILY ? null : Plan.FAMILY, service == Service.PHOTO ? tr("Bu ayki fotoğraf hakkı ({0}) doldu. Yiyecekleri listeden seçebilirsiniz; hak ayın birinde yenilenir", limit)
                    : tr("Bu ayki yapay zeka yorumu hakkı ({0}) doldu. Ekrandaki sonuç uygulamanın kendi hesabıdır; hak ayın birinde yenilenir", limit));
        }
        return () -> db.sql("UPDATE server_usage SET used = used - 1 WHERE person = :person AND service = :service AND used_month = :month AND used > 0")
                .param("person", person).param("service", service.name()).param("month", month).update();
    }

    int documentMegabytes(Plan plan) {
        return documentMegabytes.get(plan.ordinal());
    }

    private String month() {
        return YearMonth.from(clock.instant().atOffset(CareRules.TURKEY)).toString();
    }

    private static ResponseStatusException needs(Feature feature) {
        var plan = Plan.with(feature);
        return refused(plan, tr("{0} {1} paketindedir. Bugüne kadarki kayıtlarınız durur", trOf(feature.title), trOf(plan.title)));
    }

    /** plan: işi açacak paket; istemci bu alanı görünce paket ekranını önerir. Hiçbir paket açmıyorsa null. */
    private static ResponseStatusException refused(Plan plan, String detail) {
        var problem = new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, detail);
        if (plan != null) problem.getBody().setProperty("plan", plan.code());
        return problem;
    }
}
