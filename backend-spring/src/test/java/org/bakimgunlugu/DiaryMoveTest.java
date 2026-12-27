package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bakimgunlugu.PeopleTest.Rules;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Uydurma bir ev günlüğü birden çok günlüklü sunucuya eklenir; sunucunun bütün günlükleri yedeklenip geri konur. */
class DiaryMoveTest {
    private static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String ENTRY = "entries/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";

    @TempDir
    Path folder;

    abstract class Moves {
        abstract PersonalServer shared();

        /** Komutlarda sunucunun yeri. */
        abstract String place();

        abstract void empty() throws Exception;

        Map<String, String> settings(String key) {
            return new HashMap<>(Map.of("DIARY_KEY", key));
        }

        @Test
        void homeDiaryJoinsTheSharedServer() throws Exception {
            var home = Files.createDirectories(folder.resolve("ev"));
            try (var server = new PersonalServer(home)) {
                var owner = server.owner();
                owner.ok("PUT", ENTRY, Rules.meal("Evdeki bulgur"));
                Rules.invite(owner, "Teyze", "\"meals\"");
            }
            var file = home.resolve("kisisel.db");
            var before = Files.readAllBytes(file);
            var move = settings(KEY);
            move.put("SOURCE_DIARY_KEY", Files.readString(home.resolve("gunluk.key")));
            String other;
            try (var server = shared()) {
                var operator = Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var can = Rules.family(server, operator, "can.baba", "Can'ın babası", "Can");
                can.ok("PUT", ENTRY, Rules.meal("Can pilav"));
                other = can.diary;
            }
            var wrong = settings(KEY);
            assertTrue(assertThrows(IllegalStateException.class, () -> new DiaryMove(wrong).add(file.toString(), place(), "Ece")).getMessage().contains("anahtarı değil"));
            move.put("DIARY_KEY", "A".repeat(43) + "=");
            assertThrows(IllegalStateException.class, () -> new DiaryMove(move).add(file.toString(), place(), "Ece"));
            move.put("DIARY_KEY", KEY);
            var lost = new DiaryMove(move).add(file.toString(), place(), "Ece");
            assertTrue(Arrays.equals(before, Files.readAllBytes(file)), "Kaynak değişmemeli");
            // Kod kaybolduysa yenisi verilir; günlük ikinci kez eklenmez, eski kod geçmez.
            var code = new DiaryMove(move).add(file.toString(), place(), "Ece");

            try (var server = shared()) {
                assertEquals(2, server.context.getBean(Diaries.class).all().size(), "Başarısız denemeler günlük bırakmamalı");
                assertEquals(403, server.phone().send("POST", "people/invite", "{\"code\":\"" + lost + "\"}").status());
                var mother = server.phone();
                var seen = mother.ok("POST", "people/invite", "{\"code\":\"" + code + "\"}").json();
                assertEquals("Ece", seen.get("person").asString());
                assertTrue(seen.get("owner").asBoolean());
                mother = Rules.join(server, code, "ece.anne");
                var diary = mother.get("account").get("diaries").get(0);
                assertTrue(diary.get("owner").asBoolean());
                assertEquals(List.of("Evdeki bulgur"), Rules.names(mother));
                assertEquals("Teyze", mother.get("members").at("/members/0/name").asString());
                assertEquals(403, server.phone().send("POST", "people/invite", "{\"code\":\"" + code + "\"}").status());
                // Taşınan günlüğe kayıt eklenir, üyesi yeniden davet edilir; öteki günlük yerindedir.
                mother.ok("PUT", "entries/" + UUID.randomUUID(), Rules.meal("Yeni çorba"));
                assertEquals(2, Rules.names(mother).size());
                var aunt = Rules.join(server, Rules.invite(mother, "Teyze", "\"meals\""), "teyze");
                assertEquals(2, Rules.names(aunt).size());
                mother.diary = other;
                assertEquals(403, mother.status("GET", "days/today"));
                mother.diary = null;
                assertTrue(mother.ok("POST", "account/diaries", "{\"name\":\"Kardeşi\"}").json().get("owner").asBoolean());
                var can = server.phone();
                can.ok("POST", "session", "{\"name\":\"can.baba\",\"password\":\"" + PersonalServer.PASSWORD + "\"}");
                assertEquals(List.of("Can pilav"), Rules.names(can));
            }
            assertTrue(assertThrows(IllegalStateException.class, () -> new DiaryMove(move).add(file.toString(), place(), "Ece")).getMessage().contains("zaten var"));
        }

        @Test
        void allDiariesAreBackedUpAndRestored() throws Exception {
            try (var server = shared()) {
                var operator = Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                Rules.family(server, operator, "ece.anne", "Ece'nin annesi", "Ece").ok("PUT", ENTRY, Rules.meal("Ece bulgur"));
                Rules.family(server, operator, "can.baba", "Can'ın babası", "Can").ok("PUT", ENTRY, Rules.meal("Can pilav"));
            }
            var backups = folder.resolve("yedek");
            // Yedek alan görev anahtarı bilmez.
            new DiaryCopy(settings("")).copy(place(), backups + "/");
            final Path backup;
            try (var files = Files.list(backups)) {
                backup = files.findFirst().orElseThrow().resolve("gunluk.db");
            }
            try (var files = Files.list(backup.resolveSibling("gunlukler"))) {
                assertEquals(2, files.count());
            }
            assertTrue(assertThrows(IllegalStateException.class, () -> new DiaryCopy(settings(KEY)).copy(backup.toString(), place())).getMessage().contains("hedef"));
            empty();
            new DiaryCopy(settings(KEY)).copy(backup.toString(), place());
            try (var server = shared()) {
                for (var family : List.of(List.of("ece.anne", "Ece bulgur"), List.of("can.baba", "Can pilav"))) {
                    var phone = server.phone();
                    phone.ok("POST", "session", "{\"name\":\"" + family.get(0) + "\",\"password\":\"" + PersonalServer.PASSWORD + "\"}");
                    assertEquals(List.of(family.get(1)), Rules.names(phone));
                }
            }
            // Bozuk yedek geri konurken hedefte bir şey kalmaz.
            empty();
            try (var files = Files.list(backup.resolveSibling("gunlukler"))) {
                Files.delete(files.sorted().toList().getLast());
            }
            assertThrows(IllegalStateException.class, () -> new DiaryCopy(settings(KEY)).copy(backup.toString(), place()));
            try (var server = shared()) {
                assertEquals(List.of(), server.context.getBean(Diaries.class).all());
                assertFalse(server.phone().send("POST", "session", "{\"name\":\"ece.anne\",\"password\":\"" + PersonalServer.PASSWORD + "\"}").status() == 204);
            }
        }
    }

    @Nested
    class AtHome extends Moves {
        @Override
        PersonalServer shared() {
            return new PersonalServer(folder, "--diary.many=true", "--diary.key=" + KEY);
        }

        @Override
        String place() {
            return folder.resolve("kisisel.db").toString();
        }

        @Override
        void empty() throws Exception {
            Files.deleteIfExists(folder.resolve("kisisel.db"));
            org.springframework.util.FileSystemUtils.deleteRecursively(folder.resolve("gunlukler"));
        }

        /** Evdeki tek günlüklü sunucu sonradan birden çok günlüklü açılınca kendi eski günlüğü de böyle eklenir. */
        @Test
        void ownOldDiaryIsTakenOver() throws Exception {
            try (var server = new PersonalServer(folder, "--diary.key=" + KEY)) {
                server.owner().ok("PUT", ENTRY, Rules.meal("Eski bulgur"));
            }
            assertTrue(assertThrows(IllegalStateException.class, () -> new DiaryMove(settings(KEY)).add(place(), place(), "Ece")).getMessage().contains("diary.many"));
            try (var server = shared()) {
                Rules.signUp(server, PersonalServer.CODE, "anne", "Anne");
            }
            var code = new DiaryMove(settings(KEY)).add(place(), place(), "Ece");
            try (var server = shared()) {
                var mother = server.phone();
                mother.ok("POST", "session", "{\"name\":\"anne\",\"password\":\"" + PersonalServer.PASSWORD + "\"}");
                mother.ok("POST", "account/join", "{\"code\":\"" + code + "\"}");
                assertEquals(List.of("Eski bulgur"), Rules.names(mother));
            }
        }
    }

    /** Kılavuzdaki gibi: yönetici olmayan kullanıcı, kendi şeması, şema açma yetkisi. */
    @Nested
    @Testcontainers(disabledWithoutDocker = true)
    class OnPostgres extends Moves {
        @Container
        private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

        @BeforeEach
        @Override
        void empty() {
            var admin = JdbcClient.create(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
            admin.sql("SELECT nspname FROM pg_namespace WHERE nspname LIKE 'gunluk%'").query(String.class).list().forEach(s -> admin.sql("DROP SCHEMA \"" + s + "\" CASCADE").update());
            if (admin.sql("SELECT COUNT(*) FROM pg_roles WHERE rolname = 'gunluk'").query(Integer.class).single() == 0) admin.sql("CREATE ROLE gunluk LOGIN PASSWORD 'deneme'").update();
            admin.sql("GRANT CREATE ON DATABASE \"" + DATABASE.getDatabaseName() + "\" TO gunluk").update();
            admin.sql("CREATE SCHEMA gunluk AUTHORIZATION gunluk").update();
            admin.sql("ALTER ROLE gunluk SET search_path = gunluk").update();
        }

        @Override
        PersonalServer shared() {
            return new PersonalServer(folder, "--diary.many=true", "--diary.key=" + KEY, "--spring.datasource.url=" + DATABASE.getJdbcUrl(), "--spring.datasource.username=gunluk",
                    "--spring.datasource.password=deneme", "--spring.datasource.hikari.maximum-pool-size=3");
        }

        @Override
        String place() {
            return DiaryCopy.CLOUD;
        }

        @Override
        Map<String, String> settings(String key) {
            var all = super.settings(key);
            all.putAll(Map.of("DATABASE_URL", DATABASE.getJdbcUrl(), "DATABASE_USER", "gunluk", "DATABASE_PASSWORD", "deneme"));
            return all;
        }
    }
}
