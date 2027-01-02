package org.bakimgunlugu;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sunucudaki günlükler. Bir günlük, diyabeti olan bir kişinindir. Her birinin kayıtları ayrı yerde (DiaryDataSource) ve kendi
 * anahtarıyla durur; anahtar burada, sunucunun anahtarından türetilen başka bir anahtarla şifreli saklanır. Anahtarı silinen günlük açılamaz.
 */
@Component
@DependsOnDatabaseInitialization
class Diaries {
    private static final String LETTERS = "abcdefghijkmnpqrstuvwxyz23456789";
    private static final int ID = 16;
    static final String HISTORY = "sunucu_schema_history";

    private final CurrentDiary current;
    private final DiaryDataSource source;
    private final DiaryScope scope;
    private final ObjectProvider<Seal> seals;
    private final Clock clock;
    private final JdbcClient db;
    /** Bu süreçte tabloları güncel olduğu bilinen günlükler. */
    private final Set<String> prepared = ConcurrentHashMap.newKeySet();
    private volatile Seal seal;

    Diaries(DataSource main, CurrentDiary current, DiaryDataSource.Holder source, DiaryScope scope, ObjectProvider<Seal> seals, Clock clock) {
        this.current = current;
        this.source = source.source();
        this.scope = scope;
        this.seals = seals;
        this.clock = clock;
        db = JdbcClient.create(main);
        if (!current.many()) return;
        prepareServer(main);
    }

    /** Sunucunun ortak tabloları. Günlüklerin tablolarından ayrı numaralanır; her günlüğün içinde yinelenmesin. */
    static void prepareServer(DataSource main) {
        var flyway = Flyway.configure().dataSource(main).locations("classpath:db/sunucu").table(HISTORY).baselineOnMigrate(true).baselineVersion("0");
        flyway.placeholders(Map.of("blob", Database.isPostgres(main) ? "BYTEA" : "BLOB"));
        Database.oneCopyAtATime(main).migrate(flyway.load());
    }

    static String checked(String id) {
        // Şema ve dosya adına girer.
        if (id == null || !id.matches("[a-z2-9]{" + ID + "}")) throw new IllegalArgumentException("Günlük kimliği geçersiz");
        return id;
    }

    /** Boş bir günlük açar. */
    String create() {
        requireMany();
        var id = newId();
        try {
            source.prepare(id);
            register(db, seal(), id, Seal.newKey(), clock.instant());
        } catch (RuntimeException e) {
            source.drop(id);
            throw e;
        }
        prepared.add(id);
        return id;
    }

    /** Tabloları hazır günlüğü listeye ekler. */
    static void register(JdbcClient db, Seal seal, String id, String key, Instant now) {
        db.sql("INSERT INTO server_diary (id, created, sealed_key) VALUES (:id, :created, :key)").param("id", id).param("created", now.toEpochMilli())
                .param("key", seal.close(keyName(id), key.getBytes(StandardCharsets.US_ASCII))).update();
    }

    static String newId() {
        return new SecureRandom().ints(ID, 0, LETTERS.length()).collect(StringBuilder::new, (text, i) -> text.append(LETTERS.charAt(i)), StringBuilder::append).toString();
    }

    /** Önce anahtar silinir: silme yarıda kalırsa geriye açılamayan satırlar kalır. */
    void delete(String id) {
        requireMany();
        db.sql("DELETE FROM server_diary WHERE id = :id").param("id", checked(id)).update();
        db.sql("DELETE FROM server_membership WHERE diary = :id").param("id", id).update();
        db.sql("DELETE FROM server_invite WHERE diary = :id").param("id", id).update();
        db.sql("DELETE FROM server_screen_code WHERE diary = :id").param("id", id).update();
        db.sql("DELETE FROM server_slot WHERE diary = :id").param("id", id).update();
        forget(id);
        source.drop(id);
    }

    List<String> all() {
        requireMany();
        return db.sql("SELECT id FROM server_diary ORDER BY created, id").query(String.class).list();
    }

    /** Dışarıdan gelen, biçimi denetlenmemiş kimlik de sorulabilir. */
    boolean exists(String id) {
        return db.sql("SELECT COUNT(*) FROM server_diary WHERE id = :id").param("id", id).query(Integer.class).single() == 1;
    }

    /** `work`, bu günlüğün içinde yapılır. Olmayan veya silinmiş günlük açılmaz. */
    <T> T in(String id, Supplier<T> work) {
        if (!id.equals(CurrentDiary.MAIN)) {
            requireMany();
            if (!exists(checked(id))) {
                // Başka bir kopyada silindi.
                forget(id);
                throw new IllegalStateException("Günlük yok");
            }
            // Günlüğün anahtarı kurulurken açılırsa iki Seal birbirini beklerdi.
            seal();
            if (!prepared.contains(id)) {
                source.prepare(id);
                prepared.add(id);
            }
        }
        return current.in(id, work);
    }

    void run(String id, Runnable work) {
        in(id, () -> {
            work.run();
            return null;
        });
    }

    String key(String id) {
        return key(db, seal(), id);
    }

    static String key(JdbcClient db, Seal seal, String id) {
        return db.sql("SELECT sealed_key FROM server_diary WHERE id = :id").param("id", checked(id))
                .query((row, n) -> new String(seal.open(keyName(id), row.getBytes("sealed_key")), StandardCharsets.US_ASCII)).optional()
                .orElseThrow(() -> new IllegalStateException("Günlük yok"));
    }

    private void forget(String id) {
        prepared.remove(id);
        scope.forget(id);
    }

    /** Günlüğün kime ait olduğu; verilmediyse boş. */
    String name(String id) {
        return db.sql("SELECT sealed_name FROM server_diary WHERE id = :id").param("id", checked(id)).query((row, n) -> row.getBytes("sealed_name")).optional()
                .map(name -> new String(seal().open(nameOf(id), name), StandardCharsets.UTF_8)).orElse("");
    }

    void rename(String id, String name) {
        rename(db, seal(), id, name);
    }

    static void rename(JdbcClient db, Seal seal, String id, String name) {
        db.sql("UPDATE server_diary SET sealed_name = :name WHERE id = :id").param("name", seal.close(nameOf(id), name.getBytes(StandardCharsets.UTF_8))).param("id", checked(id)).update();
    }

    /** Sunucunun ortak tablolarını şifreler; hiçbir günlüğün kaydını açmaz. */
    Seal seal() {
        // Sunucunun anahtarının doğru olduğunu kendi günlüğü denetler.
        if (seal == null) seal = current.in(CurrentDiary.MAIN, () -> serverSeal(seals.getObject()));
        return seal;
    }

    /** main: sunucunun kendi anahtarıyla kurulan mühür. */
    static Seal serverSeal(Seal main) {
        return main.derived("gunluk-anahtarlari");
    }

    private static String keyName(String id) {
        return "diary-key/" + id;
    }

    private static String nameOf(String id) {
        return "diary-name/" + id;
    }

    private void requireMany() {
        if (!current.many()) throw new IllegalStateException("Bu sunucuda tek günlük var (diary.many)");
    }
}
