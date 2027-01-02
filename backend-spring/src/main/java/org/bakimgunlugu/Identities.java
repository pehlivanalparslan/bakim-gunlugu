package org.bakimgunlugu;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hesaba bağlı giriş yolları (Google, Apple, doğrulanmış e-posta) ve şifresiz girilen telefonların anahtarları.
 * Kişi yalnız sağlayıcının verdiği değişmez kimlikle tanınır; iki hesap, e-postaları aynı diye birleşmez.
 */
@Component
class Identities {
    static final String GOOGLE = "google";
    static final String APPLE = "apple";
    static final String EMAIL = "email";
    static final Set<String> PROVIDERS = Set.of(GOOGLE, APPLE);

    private static final String DEVICE = "cihaz:";
    private static final int DEVICE_KEY = 40;
    private static final Duration DEVICE_UNUSED = Duration.ofDays(90);

    /** secret: hesap silinince Apple'a geri verilen yenileme anahtarı. */
    private record Stored(String email, String addedAt, String secret) {}

    /** email: kişinin kendi listesinde hangi hesap olduğunu tanıması için. */
    record Way(String provider, String email, String addedAt) {}

    record Device(String id, String person, int epoch) {}

    private final Diaries diaries;
    private final JsonMapper json;
    private final Clock clock;
    private final JdbcClient db;

    Identities(DataSource main, Diaries diaries, JsonMapper json, Clock clock) {
        this.diaries = diaries;
        this.json = json;
        this.clock = clock;
        db = JdbcClient.create(main);
    }

    Optional<String> person(String provider, String subject) {
        return db.sql("SELECT person FROM server_identity WHERE provider = :provider AND subject = :subject")
                .param("provider", provider).param("subject", subjectId(provider, subject)).query(String.class).optional();
    }

    Optional<String> byEmail(String address) {
        return address == null ? Optional.empty() : person(EMAIL, normalEmail(address));
    }

    List<Way> of(String person) {
        return db.sql("SELECT provider, payload FROM server_identity WHERE person = :person ORDER BY provider").param("person", person).query((row, n) -> {
            var stored = open(person, row.getString("provider"), row.getBytes("payload"));
            return new Way(row.getString("provider"), stored.email(), stored.addedAt());
        }).list();
    }

    /** Kimlik başka bir hesaba bağlıysa veya kişinin aynı sağlayıcıdan hesabı varsa eklemez. */
    boolean add(String person, Proofs.Proven proven) {
        var stored = new Stored(proven.email(), CareRules.iso(clock.instant()), proven.secret());
        return db.sql("INSERT INTO server_identity (provider, subject, person, payload) VALUES (:provider, :subject, :person, :payload) ON CONFLICT DO NOTHING")
                .param("provider", proven.provider()).param("subject", subjectId(proven.provider(), proven.subject())).param("person", person)
                .param("payload", diaries.seal().close(name(person, proven.provider()), json.writeValueAsBytes(stored))).update() == 1;
    }

    /** Apple'a geri verilecek anahtar. */
    Optional<String> secret(String person, String provider) {
        return db.sql("SELECT payload FROM server_identity WHERE person = :person AND provider = :provider").param("person", person).param("provider", provider)
                .query((row, n) -> Optional.ofNullable(open(person, provider, row.getBytes("payload")).secret())).optional().flatMap(s -> s);
    }

    void remove(String person, String provider) {
        db.sql("DELETE FROM server_identity WHERE person = :person AND provider = :provider").param("person", person).param("provider", provider).update();
    }

    void removeAll(String person) {
        db.sql("DELETE FROM server_identity WHERE person = :person").param("person", person).update();
        forgetDevices(person);
    }

    // Telefonlar

    static boolean isDeviceKey(String password) {
        return password != null && password.startsWith(DEVICE);
    }

    /** Oturum kısa sürer; telefon bu anahtarı şifre yerine saklar ve aynı yoldan yeniden girer. Şifre sorulan başka hiçbir yerde geçmez. */
    String newDevice(String person, int epoch) {
        var key = DEVICE + SignInGuard.newCode(DEVICE_KEY);
        db.sql("DELETE FROM server_device WHERE used_at < :old").param("old", clock.instant().minus(DEVICE_UNUSED).toEpochMilli()).update();
        db.sql("INSERT INTO server_device (id, person, epoch, used_at) VALUES (:id, :person, :epoch, :now)")
                .param("id", deviceId(key)).param("person", person).param("epoch", epoch).param("now", clock.millis()).update();
        return key;
    }

    Optional<Device> useDevice(String key) {
        var found = db.sql("SELECT id, person, epoch FROM server_device WHERE id = :id AND used_at >= :old").param("id", deviceId(key))
                .param("old", clock.instant().minus(DEVICE_UNUSED).toEpochMilli())
                .query((row, n) -> new Device(row.getString("id"), row.getString("person"), row.getInt("epoch"))).optional();
        found.ifPresent(d -> db.sql("UPDATE server_device SET used_at = :now WHERE id = :id").param("now", clock.millis()).param("id", d.id()).update());
        return found;
    }

    String deviceId(String key) {
        return diaries.seal().id("device/" + key);
    }

    void forgetDevice(String id) {
        db.sql("DELETE FROM server_device WHERE id = :id").param("id", id).update();
    }

    void forgetDevices(String person) {
        db.sql("DELETE FROM server_device WHERE person = :person").param("person", person).update();
    }

    static String normalEmail(String address) {
        return address.strip().toLowerCase(Locale.ROOT);
    }

    private String subjectId(String provider, String subject) {
        return diaries.seal().id("identity/" + provider + "/" + subject);
    }

    private static String name(String person, String provider) {
        return "identity/" + person + "/" + provider;
    }

    private Stored open(String person, String provider, byte[] payload) {
        return json.readValue(diaries.seal().open(name(person, provider), payload), Stored.class);
    }
}
