package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ClassUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Aynı sunucudaki günlükler birbirinin kaydını okuyamaz, yazamaz ve silemez. Bütün kayıtlar uydurmadır. */
class ManyDiariesTest {
    private static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @TempDir
    Path folder;

    /** Evdeki SQLite ve buluttaki PostgreSQL aynı sınamalardan geçer. */
    abstract static class Rules {
        abstract ConfigurableApplicationContext start();

        @Test
        void entriesStayInTheirOwnDiary() {
            try (var server = start()) {
                var diaries = server.getBean(Diaries.class);
                var diary = server.getBean(Diary.class);
                var ali = diaries.create();
                var ece = diaries.create();
                var same = UUID.randomUUID();
                diaries.run(ali, () -> diary.saveEntry(same, meal("Ali mercimek"), Instant.now()));
                diaries.run(ece, () -> diary.saveEntry(same, meal("Ece bulgur"), Instant.now()));
                assertEquals(List.of("Ali mercimek"), names(diaries, ali, diary));
                assertEquals(List.of("Ece bulgur"), names(diaries, ece, diary));
                assertEquals(List.of(), names(diaries, CurrentDiary.MAIN, diary));
                // Aynı kimlikli kayıt bile yalnız kendi günlüğünden silinir.
                diaries.run(ali, () -> diary.deleteEntry(same));
                assertEquals(List.of(), names(diaries, ali, diary));
                assertEquals(List.of("Ece bulgur"), names(diaries, ece, diary));
            }
            // Yeniden açılınca da öyledir.
            try (var server = start()) {
                var diaries = server.getBean(Diaries.class);
                var found = diaries.all().stream().map(id -> names(diaries, id, server.getBean(Diary.class))).toList();
                assertEquals(List.of(List.of(), List.of("Ece bulgur")), found);
            }
        }

        @Test
        void nothingOpensWithoutChoosingDiary() {
            try (var server = start()) {
                var diaries = server.getBean(Diaries.class);
                var ali = diaries.create();
                var db = server.getBean(JdbcClient.class);
                assertThrows(RuntimeException.class, () -> db.sql("SELECT COUNT(*) FROM sealed_entry").query(Integer.class).single());
                assertThrows(RuntimeException.class, () -> server.getBean(Diary.class).events());
                assertThrows(IllegalArgumentException.class, () -> diaries.run("x\" ; DROP", () -> {}));
                assertThrows(IllegalStateException.class, () -> diaries.run("aaaaaaaaaaaaaaaa", () -> {}));
                // Seçim başka iş parçacığına geçmez.
                diaries.run(ali, () -> {
                    try (var pool = Executors.newSingleThreadExecutor()) {
                        assertThrows(Exception.class, () -> pool.submit(() -> server.getBean(Diary.class).events()).get());
                    }
                });
                // Açık işlemin ortasında günlük değişmez.
                var transaction = server.getBean(TransactionTemplate.class);
                diaries.run(ali, () -> transaction.executeWithoutResult(status ->
                        assertThrows(IllegalStateException.class, () -> server.getBean(CurrentDiary.class).run(CurrentDiary.MAIN, () -> {}))));
            }
        }

        @Test
        void eachDiaryHasItsOwnKey() {
            try (var server = start()) {
                var diaries = server.getBean(Diaries.class);
                var seal = server.getBean(Seal.class);
                var ali = diaries.create();
                var ece = diaries.create();
                var sealed = diaries.in(ali, () -> seal.close("kayit", "gizli".getBytes()));
                assertEquals("gizli", new String(diaries.in(ali, () -> seal.open("kayit", sealed))));
                assertThrows(IllegalStateException.class, () -> diaries.run(ece, () -> seal.open("kayit", sealed)));
                assertThrows(IllegalStateException.class, () -> diaries.run(CurrentDiary.MAIN, () -> seal.open("kayit", sealed)));
                assertFalse(diaries.key(ali).equals(diaries.key(ece)) || diaries.key(ali).equals(KEY));
            }
        }

        @Test
        void deletedDiaryIsGone() {
            try (var server = start()) {
                var diaries = server.getBean(Diaries.class);
                var diary = server.getBean(Diary.class);
                var ali = diaries.create();
                var ece = diaries.create();
                diaries.run(ali, () -> diary.saveEntry(UUID.randomUUID(), meal("Ali mercimek"), Instant.now()));
                diaries.run(ece, () -> diary.saveEntry(UUID.randomUUID(), meal("Ece bulgur"), Instant.now()));
                diaries.delete(ali);
                assertEquals(List.of(ece), diaries.all());
                assertThrows(IllegalStateException.class, () -> diaries.run(ali, diary::events));
                assertThrows(IllegalStateException.class, () -> diaries.key(ali));
                assertFalse(exists(ali), "Tablolar da silinmeli");
                assertEquals(List.of("Ece bulgur"), names(diaries, ece, diary));
            }
        }

        @Test
        void parallelRequestsDoNotMix() throws Exception {
            try (var server = start(); var pool = Executors.newFixedThreadPool(8)) {
                var diaries = server.getBean(Diaries.class);
                var diary = server.getBean(Diary.class);
                var ids = List.of(diaries.create(), diaries.create(), diaries.create());
                var work = new ArrayList<Callable<Void>>();
                for (var i = 0; i < 60; i++) {
                    var id = ids.get(i % 3);
                    work.add(() -> {
                        diaries.run(id, () -> diary.saveEntry(UUID.randomUUID(), meal(id), Instant.now()));
                        assertTrue(names(diaries, id, diary).stream().allMatch(id::equals));
                        return null;
                    });
                }
                for (var result : pool.invokeAll(work)) result.get();
                for (var id : ids) assertEquals(20, names(diaries, id, diary).size());
            }
        }

        abstract boolean exists(String diary);

        private static EntryInput meal(String name) {
            return PersonalServer.JSON.readValue("{\"type\":\"meal\",\"effectiveAt\":\"" + OffsetDateTime.now().minusHours(1).withNano(0) + "\",\"mealName\":\"" + name + "\"}",
                    EntryInput.class);
        }

        private static List<String> names(Diaries diaries, String id, Diary diary) {
            return diaries.in(id, () -> diary.events().stream().map(Model.Event::name).toList());
        }
    }

    /** Bellekte değişen bir şey tutan bileşen ya günlüğe ayrılır ya da burada, günlüğe ait bir şey tutmadığı nedeniyle yazılır. */
    @Test
    void sharedComponentsKeepNoDiaryData() {
        var harmless = Map.ofEntries(
                Map.entry("ApplePush.token", "Apple anahtarı"), Map.entry("ApplePush.tokenMade", "Apple anahtarı"), Map.entry("CurrentDiary.chosen", "seçimin kendisi"),
                Map.entry("Diaries.prepared", "yalnız kimlikler"), Map.entry("Diaries.seal", "sunucunun anahtarı"), Map.entry("DiaryScope.diaries", "ayrılan nesneler"),
                Map.entry("DiaryScope.beans", "Spring"), Map.entry("News.slots", "haberler"), Map.entry("LivePushWorker.followers", "her günlüğe ayrı izleyici"),
                Map.entry("Creators.all", "uygulamayla gelen liste"), Map.entry("Foods.all", "uygulamayla gelen liste"),
                Map.entry("Recipes.all", "uygulamayla gelen liste"), Map.entry("Recipes.ingredients", "uygulamayla gelen liste"),
                Map.entry("Professionals.all", "uygulamayla gelen örnek liste"),
                Map.entry("Plans.photos", "ayar"), Map.entry("Plans.comments", "ayar"), Map.entry("Plans.documentMegabytes", "ayar"));
        var scanner = new ClassPathScanningCandidateComponentProvider(true);
        var found = new TreeSet<String>();
        for (var bean : scanner.findCandidateComponents("org.bakimgunlugu")) {
            var type = ClassUtils.resolveClassName(bean.getBeanClassName(), null);
            if (type.isAnnotationPresent(DiaryScoped.class)) continue;
            for (var field : type.getDeclaredFields()) {
                var holds = !Modifier.isFinal(field.getModifiers()) || Map.class.isAssignableFrom(field.getType()) || Collection.class.isAssignableFrom(field.getType())
                        || field.getType() == ThreadLocal.class || field.getType().getName().startsWith("java.util.concurrent.atomic");
                if (!Modifier.isStatic(field.getModifiers()) && !field.isSynthetic() && holds) found.add(type.getSimpleName() + "." + field.getName());
            }
        }
        found.removeAll(harmless.keySet());
        assertEquals(Set.of(), found, "@DiaryScoped gerekli (COK-GUNLUK.md)");
    }

    private static ConfigurableApplicationContext start(String... more) {
        var args = new ArrayList<>(List.of("--server.port=0", "--separate-doses.file=", "--diary.many=true", "--push.worker=false"));
        args.addAll(Arrays.asList(more));
        return new SpringApplicationBuilder(Application.class).run(args.toArray(String[]::new));
    }

    @Nested
    class AtHome extends Rules {
        @Override
        ConfigurableApplicationContext start() {
            return ManyDiariesTest.start("--spring.profiles.active=kisisel", "--diary.database=" + folder.resolve("kisisel.db"), "--diary.key-file=" + folder.resolve("gunluk.key"));
        }

        @Override
        boolean exists(String diary) {
            return Files.exists(folder.resolve("gunlukler").resolve(diary + ".db"));
        }
    }

    @Nested
    @Testcontainers(disabledWithoutDocker = true)
    class InCloud extends Rules {
        @Container
        private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

        @BeforeEach
        void emptyDatabase() {
            var schemas = database().sql("SELECT nspname FROM pg_namespace WHERE nspname LIKE 'public%'").query(String.class).list();
            for (var schema : schemas) database().sql("DROP SCHEMA \"" + schema + "\" CASCADE").update();
            database().sql("CREATE SCHEMA public").update();
        }

        @Override
        ConfigurableApplicationContext start() {
            return ManyDiariesTest.start("--spring.profiles.active=bulut", "--DATABASE_URL=" + DATABASE.getJdbcUrl(), "--DATABASE_USER=" + DATABASE.getUsername(),
                    "--DATABASE_PASSWORD=" + DATABASE.getPassword(), "--DIARY_KEY=" + KEY, "--DIARY_SETUP_CODE=KURULUM-KODU-2026", "--DIARY_CONSENT=false");
        }

        @Override
        boolean exists(String diary) {
            return database().sql("SELECT COUNT(*) FROM pg_namespace WHERE nspname = :name").param("name", "public_" + diary).query(Integer.class).single() > 0;
        }

        private static JdbcClient database() {
            return JdbcClient.create(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
        }
    }
}
