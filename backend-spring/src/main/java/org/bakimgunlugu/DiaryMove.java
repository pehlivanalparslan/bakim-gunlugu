package org.bakimgunlugu;

import ch.qos.logback.classic.Level;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Tek günlüklü sunucunun günlüğünü birden çok günlüklü sunucuya ekler. Oradaki günlüklere dokunmaz, kaynağı değiştirmez.
 * <pre>java -jar backend-spring-0.1.0.jar gunluk-ekle KAYNAK HEDEF "Günlüğün kime ait olduğu"</pre>
 * Kaynak ve hedef DiaryCopy'deki gibidir; hedef, sunucunun kendi eski günlüğünü de alabilir (ikisi aynı olabilir). DIARY_KEY hedefin,
 * SOURCE_DIARY_KEY kaynağın anahtarıdır; verilmezse aynı sayılır. Kayıtlar yeniden şifrelenmez: günlük eski anahtarını yanında getirir.
 * Sonunda günlüğün sahibinin kullanacağı kodu yazar. Kod kaybolursa komut yeniden çalıştırılır, yenisi verilir.
 */
final class DiaryMove {
    static final String COMMAND = "gunluk-ekle";
    /** Tek günlüklü sunucunun şifresi; sahibi artık sunucudaki hesabıyla girer. */
    private static final Set<String> LEFT = Set.of("account", "account_attempts");

    private final Map<String, String> settings;
    private final DiaryCopy places;

    DiaryMove(Map<String, String> settings) {
        this.settings = settings;
        places = new DiaryCopy(settings);
    }

    static int run(String... input) {
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger("ROOT")).setLevel(Level.WARN);
        if (input.length != 3) {
            System.err.println("Kullanım: gunluk-ekle KAYNAK HEDEF \"Günlüğün kime ait olduğu\". İlk ikisi \"bulut\" veya bir dosya olabilir.");
            return 2;
        }
        try {
            var code = new DiaryMove(System.getenv()).add(input[0], input[1], input[2]);
            System.out.println("Günlük eklendi ve karşılaştırıldı. Sahibinin kodu (7 gün, bir kez): " + code);
            return 0;
        } catch (IllegalStateException e) {
            System.err.println("Eklenmedi: " + e.getMessage());
        } catch (SQLException e) {
            // İleti kayıttan parça içerebilir; yalnız kodu yazılır.
            System.err.println("Eklenmedi: veritabanı hatası " + e.getSQLState());
        } catch (IOException | RuntimeException e) {
            System.err.println("Eklenmedi: " + e.getClass().getSimpleName());
        }
        return 1;
    }

    /** Sahibinin kodunu döndürür. */
    String add(String from, String to, String name) throws SQLException, IOException {
        if (name.isBlank() || name.strip().length() > 40) throw new IllegalStateException("ad 1 ile 40 karakter arasında olmalı");
        for (var place : new String[] {from, to}) {
            if (!place.equals(DiaryCopy.CLOUD) && !Files.isRegularFile(Path.of(place))) throw new IllegalStateException("dosya yok: " + place);
        }
        var target = places.database(to, false);
        try (var main = DiaryCopy.connect(target, to)) {
            if (!DiaryCopy.tables(main).contains("server_diary")) throw new IllegalStateException("hedef tek günlüklü. Sunucuyu önce diary.many=true ile bir kez açın");
            var db = JdbcClient.create(new SingleConnectionDataSource(main, true));
            var seal = Diaries.serverSeal(seal(db, "DIARY_KEY"));
            var key = key(from.equals(to) || settings.getOrDefault("SOURCE_DIARY_KEY", "").isBlank() ? "DIARY_KEY" : "SOURCE_DIARY_KEY");
            for (var known : db.sql("SELECT id FROM server_diary").query(String.class).list()) {
                if (!Diaries.key(db, seal, known).equals(key)) continue;
                // Daha önce eklendi. Sahibi henüz katılmadıysa yalnız kodu yenilenir.
                if (db.sql("SELECT COUNT(*) FROM server_membership WHERE diary = :diary AND member = 'owner'").param("diary", known).query(Integer.class).single() > 0) {
                    throw new IllegalStateException("bu günlük hedefte zaten var ve sahibi katılmış");
                }
                return People.inviteOwner(db, seal, known, Instant.now());
            }
            var id = Diaries.newId();
            var current = new CurrentDiary(true);
            var diaries = DiaryDataSource.of(target, current, Path.of(to.equals(DiaryCopy.CLOUD) ? "." : to));
            diaries.prepare(id);
            try {
                try (var source = DiaryCopy.connect(places.database(from, true), from); var out = DiaryCopy.target(current, id, diaries)) {
                    copy(source, out, from);
                }
                // Liste ve kod en son yazılır; o ana kadar günlük kimseye görünmez.
                main.setAutoCommit(false);
                Diaries.register(db, seal, id, key, Instant.now());
                Diaries.rename(db, seal, id, name.strip());
                var code = People.inviteOwner(db, seal, id, Instant.now());
                main.commit();
                return code;
            } catch (SQLException | RuntimeException e) {
                if (!main.getAutoCommit()) main.rollback();
                diaries.drop(id);
                throw e;
            }
        }
    }

    private void copy(Connection source, Connection out, String from) throws SQLException, IOException {
        source.setAutoCommit(false);
        if (from.equals(DiaryCopy.CLOUD)) {
            source.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            source.setReadOnly(true);
        }
        try {
            var tables = DiaryCopy.tables(source);
            tables.removeIf(t -> t.startsWith("server_"));
            if (!tables.contains("account") || DiaryCopy.count(source, "account") == 0) throw new IllegalStateException("kaynakta kurulmuş bir günlük yok");
            if (!tables.equals(DiaryCopy.tables(out)) || !DiaryCopy.versions(source, "flyway_schema_history").equals(DiaryCopy.versions(out, "flyway_schema_history"))) {
                throw new IllegalStateException("kaynağın tabloları bu sürümle aynı değil. Kaynaktaki sunucuyu bu sürümle bir kez açıp kapatın");
            }
            tables.removeAll(LEFT);
            out.setAutoCommit(false);
            for (var table : tables) DiaryCopy.copyTable(source, out, table);
            seal(JdbcClient.create(new SingleConnectionDataSource(out, true)), settings.getOrDefault("SOURCE_DIARY_KEY", "").isBlank() ? "DIARY_KEY" : "SOURCE_DIARY_KEY");
            out.commit();
        } finally {
            source.rollback();
        }
    }

    private String key(String name) {
        var key = settings.getOrDefault(name, "").strip();
        if (key.isBlank()) throw new IllegalStateException(name + " verilmedi");
        return key;
    }

    /** Anahtar bu kayıtların değilse durur. */
    private Seal seal(JdbcClient db, String name) throws IOException {
        try {
            return new Seal(db, new KeySources.Given(key(name)));
        } catch (IllegalStateException e) {
            throw new IllegalStateException(settings.getOrDefault(name, "").isBlank() ? e.getMessage() : name + " bu kayıtların anahtarı değil");
        }
    }
}
