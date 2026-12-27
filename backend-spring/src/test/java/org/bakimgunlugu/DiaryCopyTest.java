package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Uydurma bir ev günlüğü buluta, oradan yedeğe, yedekten boş bir buluta kopyalanır. Docker yoksa atlanır. */
@Testcontainers(disabledWithoutDocker = true)
class DiaryCopyTest {
    private static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

    @TempDir
    Path folder;

    /** Sunucu yönetici olmayan bir kullanıcıyla ve kendi şemasında çalışır; kılavuzdaki kurulumun aynısı. */
    @BeforeEach
    void emptyCloud() {
        var admin = JdbcClient.create(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
        admin.sql("DROP SCHEMA IF EXISTS gunluk CASCADE").update();
        admin.sql("DROP ROLE IF EXISTS gunluk").update();
        admin.sql("CREATE ROLE gunluk LOGIN PASSWORD 'deneme'").update();
        admin.sql("CREATE SCHEMA gunluk AUTHORIZATION gunluk").update();
        admin.sql("ALTER ROLE gunluk SET search_path = gunluk").update();
    }

    private static Map<String, String> settings(String key) {
        return Map.of("DATABASE_URL", DATABASE.getJdbcUrl(), "DATABASE_USER", "gunluk", "DATABASE_PASSWORD", "deneme", "DIARY_KEY", key);
    }

    private static JdbcClient cloud() {
        return JdbcClient.create(new DriverManagerDataSource(DATABASE.getJdbcUrl(), "gunluk", "deneme"));
    }

    private static String digest(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    @Test
    void movesHomeDiaryBacksUpAndRestores() throws Exception {
        var home = homeDiary();
        var before = digest(home);
        var copy = new DiaryCopy(settings(KEY));

        copy.copy(home.toString(), DiaryCopy.CLOUD);
        assertEquals(before, digest(home), "Kaynak değişmemeli");
        try (var server = cloudServer()) {
            assertDiary(server);
        }

        var backups = folder.resolve("yedek/ayse");
        // Yedek alan görev anahtarı bilmez.
        new DiaryCopy(settings("")).copy(DiaryCopy.CLOUD, backups + "/");
        final Path backup;
        try (var files = Files.list(backups)) {
            backup = files.findFirst().orElseThrow();
        }
        assertTrue(backup.getFileName().toString().matches("gunluk-\\d{4}-\\d{2}-\\d{2}-\\d{4}\\.db"));

        emptyCloud();
        copy.copy(backup.toString(), DiaryCopy.CLOUD);
        try (var server = cloudServer()) {
            assertDiary(server);
        }
        // Yedek evde de olduğu gibi açılır.
        try (var server = homeServer(backup)) {
            assertDiary(server);
        }
    }

    @Test
    void refusesWithoutTouchingTarget() throws Exception {
        var home = homeDiary();
        var wrong = new DiaryCopy(settings("A".repeat(43) + "="));
        assertTrue(assertThrows(IllegalStateException.class, () -> wrong.copy(home.toString(), DiaryCopy.CLOUD)).getMessage().contains("DIARY_KEY"));
        assertEquals(0, cloud().sql("SELECT COUNT(*) FROM sealed_document").query(Integer.class).single());

        var copy = new DiaryCopy(settings(KEY));
        copy.copy(home.toString(), DiaryCopy.CLOUD);
        assertTrue(assertThrows(IllegalStateException.class, () -> copy.copy(home.toString(), DiaryCopy.CLOUD)).getMessage().contains("hedefte kayıt var"));
        assertEquals(1, cloud().sql("SELECT COUNT(*) FROM sealed_document").query(Integer.class).single());

        assertThrows(IllegalStateException.class, () -> copy.copy(folder.resolve("yok.db").toString(), DiaryCopy.CLOUD));
        assertThrows(IllegalStateException.class, () -> copy.copy(DiaryCopy.CLOUD, home.toString()));
        JdbcClient.create(new DriverManagerDataSource("jdbc:sqlite:" + home)).sql("DELETE FROM flyway_schema_history WHERE version = '10'").update();
        assertTrue(assertThrows(IllegalStateException.class, () -> copy.copy(home.toString(), folder.resolve("yeni.db").toString())).getMessage().contains("sürüm"));
        assertFalse(Files.exists(folder.resolve("yeni.db")));
    }

    private Path homeDiary() throws Exception {
        var file = folder.resolve("ev.db");
        try (var server = homeServer(file)) {
            var db = server.getBean(JdbcClient.class);
            var seal = server.getBean(Seal.class);
            db.sql("INSERT INTO account (id, password_hash) VALUES (1, 'uydurma')").update();
            for (var i = 0; i < 25; i++) {
                var id = seal.id("deneme/" + i);
                db.sql("INSERT INTO sealed_access (id, expires, payload) VALUES (:id, 9999999999999, :payload)").param("id", id).param("payload", seal.close(id, ("kayıt " + i).getBytes())).update();
            }
            db.sql("INSERT INTO sealed_document (id, payload) VALUES ('belge', :payload)").param("payload", seal.close("belge", new byte[3_000_000])).update();
            db.sql("INSERT INTO sealed_member (id, login, payload) VALUES ('kisi', NULL, :payload)").param("payload", seal.close("kisi", new byte[] {1})).update();
            db.sql("UPDATE shared_state SET revision = 5000000000 WHERE subject = 'diary'").update();
        }
        return file;
    }

    private static void assertDiary(ConfigurableApplicationContext server) {
        var db = server.getBean(JdbcClient.class);
        var seal = server.getBean(Seal.class);
        for (var i = 0; i < 25; i++) {
            var id = seal.id("deneme/" + i);
            assertEquals("kayıt " + i, new String(seal.open(id, db.sql("SELECT payload FROM sealed_access WHERE id = :id").param("id", id).query((r, n) -> r.getBytes(1)).single())));
        }
        assertEquals(3_000_000, seal.open("belge", db.sql("SELECT payload FROM sealed_document").query((r, n) -> r.getBytes(1)).single()).length);
        assertEquals(5_000_000_000L, server.getBean(SharedState.class).current("diary"));
        assertEquals(1, db.sql("SELECT COUNT(*) FROM sealed_member WHERE login IS NULL").query(Integer.class).single());
    }

    private ConfigurableApplicationContext homeServer(Path file) {
        return start("--spring.profiles.active=kisisel", "--diary.database=" + file, "--diary.key=" + KEY, "--news.service=none",
                "--separate-doses.file=");
    }

    private ConfigurableApplicationContext cloudServer() {
        return start("--spring.profiles.active=bulut", "--DIARY_KEY=" + KEY, "--DIARY_SETUP_CODE=KURULUM-KODU-2026", "--news.service=none",
                "--DATABASE_URL=" + DATABASE.getJdbcUrl(), "--DATABASE_USER=gunluk", "--DATABASE_PASSWORD=deneme", "--DATABASE_POOL=3", "--DIARY_CONSENT=false");
    }

    private ConfigurableApplicationContext start(String... args) {
        var all = new java.util.ArrayList<>(java.util.List.of(args));
        all.add("--server.port=0");
        all.add("--user.home=" + folder);
        return new SpringApplicationBuilder(Application.class).run(all.toArray(String[]::new));
    }
}
