package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import java.util.zip.ZipInputStream;
import org.bakimgunlugu.PersonalServer.Phone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Birden çok günlüklü sunucuda hesap, davet ve günlükler arası erişim; istekler gerçek HTTP'dir, kişiler uydurma. */
class PeopleTest {
    private static final String PASSWORD = PersonalServer.PASSWORD;
    private static final String ENTRY = "entries/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b";
    private static final String MEMBER = "members/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6d";

    @TempDir
    Path folder;

    @ExtendWith(OutputCaptureExtension.class)
    abstract static class Rules {
        abstract PersonalServer start(String... more);

        @Test
        void familiesDoNotSeeEachOther(CapturedOutput output) {
            try (var server = start()) {
                var operator = signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var ece = family(server, operator, "ece.anne", "Ece'nin annesi", "Ece");
                var can = family(server, operator, "can.baba", "Can'ın babası", "Can");
                ece.ok("PUT", ENTRY, meal("Ece bulgur"));
                can.ok("PUT", ENTRY, meal("Can pilav"));
                assertEquals(List.of("Ece bulgur"), names(ece));
                assertEquals(List.of("Can pilav"), names(can));

                // Can'ın babası Ece'nin günlük kimliğini bilse de her adres kapalıdır.
                var own = can.diary;
                can.diary = ece.diary;
                for (var path : List.of("days/today", "reports/7", "members", "members/log", "care", "health", "tasks", "attention", "imports", "foods", "dose-settings", "now", "live-push",
                        "frequent-meals", "meals/7", "screens", "session")) {
                    assertEquals(403, can.status("GET", path), path);
                }
                for (var path : List.of(ENTRY, "glucose", "pump-events", "target", "dose-settings", "phone-alerts", "live-push", "attention", "consent", "members/owner", MEMBER, "foods/a")) {
                    assertEquals(403, can.status("PUT", path), path);
                    assertEquals(403, can.status("DELETE", path), path);
                }
                assertEquals(404, can.send("PUT", "account/diaries/" + ece.diary, "{\"name\":\"Başka\"}").status());
                can.diary = "aaaaaaaaaaaaaaaa";
                assertEquals(403, can.status("GET", "days/today"), "Olmayan günlük, başkasınınkiyle aynı yanıtı verir");
                can.diary = "x' OR '1'='1";
                assertEquals(403, can.status("GET", "days/today"));
                can.diary = own;
                assertEquals(List.of("Can pilav"), names(can));
                assertEquals(List.of("Ece bulgur"), names(ece));

                // Yöneten kişi de davet ettiği ailelerin günlüğünü açamaz.
                operator.diary = ece.diary;
                assertEquals(403, operator.status("GET", "days/today"));
                operator.diary = null;
                assertEquals(0, operator.get("account").get("diaries").size());
                assertEquals(401, server.phone().status("GET", "days/today"));
            }
            assertFalse(output.getAll().contains("Ece bulgur") || output.getAll().contains("ece.anne"), "Günlük satırlarında kişisel bilgi olmamalı");
        }

        @Test
        void oneCaregiverTwoDiaries() {
            try (var server = start()) {
                var operator = signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var ece = family(server, operator, "ece.anne", "Ece'nin annesi", "Ece");
                var can = family(server, operator, "can.baba", "Can'ın babası", "Can");
                ece.ok("PUT", ENTRY, meal("Ece bulgur"));
                can.ok("PUT", ENTRY, meal("Can pilav"));

                // Hesabı olmayan kişi önce neye davet edildiğini görür, sonra hesap açar.
                var code = invite(ece, "Hemşire", "\"glucose\",\"meals\",\"write\"");
                var nurse = server.phone();
                var seen = nurse.ok("POST", "people/invite", "{\"code\":\"" + code.toLowerCase() + "\"}").json();
                assertEquals("Ece", seen.get("person").asString());
                assertEquals("Hemşire", seen.get("name").asString());
                assertFalse(seen.get("newFamily").asBoolean());
                signUp(nurse, code, "hemsire", "Hemşire");
                nurse.ok("POST", "account/join", "{\"code\":\"" + code + "\"}");
                assertEquals(List.of("Ece bulgur"), names(nurse), "Tek günlükte seçim gerekmez");
                assertEquals(403, nurse.send("POST", "account/diaries", "{\"name\":\"Kendisi\"}").status(), "Davet yalnız katılmak içindi");
                // Kod bir kez kullanılır.
                assertEquals(403, can.send("POST", "account/join", "{\"code\":\"" + code + "\"}").status());

                nurse.ok("POST", "account/join", "{\"code\":\"" + invite(can, "Hemşire", "\"meals\"") + "\"}");
                var diaries = nurse.get("account").get("diaries");
                assertEquals(List.of("Ece", "Can"), StreamSupport.stream(diaries.spliterator(), false).map(d -> d.get("person").asString()).toList());
                // Artık hangi çocuk olduğu söylenmeden ne okunur ne yazılır.
                assertEquals(409, nurse.status("GET", "days/today"));
                assertEquals(409, nurse.send("PUT", ENTRY, meal("Kimin?")).status());
                nurse.diary = can.diary;
                assertEquals(List.of("Can pilav"), names(nurse));
                assertEquals(403, nurse.send("PUT", ENTRY, meal("Yazılamaz")).status(), "Yazma izni öteki günlüktedir");
                assertEquals("Hemşire", nurse.get("session").get("me").get("name").asString());
                nurse.diary = ece.diary;
                nurse.ok("PUT", ENTRY, meal("Hemşire çorba"));
                assertEquals(List.of("Hemşire çorba"), names(ece));
                assertEquals(List.of("Can pilav"), names(can));

                // Bir günlükten çıkarılan kişi ötekine girmeyi sürdürür.
                ece.ok("DELETE", MEMBER, null);
                assertEquals(403, nurse.status("GET", "days/today"));
                nurse.diary = can.diary;
                assertEquals(List.of("Can pilav"), names(nurse));
                assertEquals(1, nurse.get("account").get("diaries").size());
                // Aynı kişi yeniden davet edilince yine katılabilir.
                nurse.ok("POST", "account/join", "{\"code\":\"" + ece.ok("POST", MEMBER + "/invite", null).json().get("code").asString() + "\"}");
                assertEquals(2, nurse.get("account").get("diaries").size());
            }
        }

        /** Silinen günlük kimseye açılmaz; öteki ailelerinki ve üyenin hesabı durur. */
        @Test
        void ownDataCanBeTakenAndDeleted() throws Exception {
            try (var server = start()) {
                var operator = signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var ece = family(server, operator, "ece.anne", "Ece'nin annesi", "Ece");
                var can = family(server, operator, "can.baba", "Can'ın babası", "Can");
                ece.ok("PUT", ENTRY, meal("Ece bulgur"));
                can.ok("PUT", ENTRY, meal("Can pilav"));
                var nurse = join(server, invite(ece, "Hemşire", "\"meals\""), "hemsire");
                nurse.ok("POST", "account/join", "{\"code\":\"" + invite(can, "Hemşire", "\"meals\"") + "\"}");
                nurse.diary = ece.diary;
                assertEquals(403, nurse.status("GET", "export"), "Yalnız günlük sahibi indirir");
                var files = unzip(ece.bytes("export"));
                // Tarayıcının bağlantıyla açtığı indirme başlık gönderemez; günlük adreste yazar ve üyelik yine denetlenir.
                var browser = nurse.diary;
                nurse.diary = null;
                assertEquals(200, nurse.status("GET", "days/today?diary=" + can.diary));
                assertEquals(403, nurse.status("GET", "export?diary=" + can.diary));
                assertEquals(409, nurse.send("PUT", ENTRY + "?diary=" + can.diary, meal("Yazılamaz")).status(), "Yazma, günlüğü yalnız başlıkla söyler");
                assertEquals(401, server.phone().status("GET", "export?diary=" + can.diary));
                nurse.diary = browser;
                assertTrue(files.get("kayitlar.json").contains("Ece bulgur"));
                assertFalse(files.toString().contains("Can pilav"));
                files.forEach((name, text) -> {
                    if (name.endsWith(".json")) assertTrue(PersonalServer.JSON.readTree(text).get("records").isArray(), name);
                });

                var password = "{\"password\":\"" + PASSWORD + "\"}";
                assertEquals(404, nurse.send("POST", "account/diaries/" + ece.diary + "/deletion", password).status());
                assertEquals(404, can.send("POST", "account/diaries/" + ece.diary + "/deletion", password).status());
                assertEquals(403, ece.send("POST", "account/diaries/" + ece.diary + "/deletion", "{\"password\":\"yanlis sifre 123\"}").status());
                assertEquals(409, ece.send("POST", "account/diaries/" + ece.diary + "/leave", null).status());
                assertEquals(List.of("Ece bulgur"), names(ece));
                ece.ok("POST", "account/diaries/" + ece.diary + "/deletion", password);
                assertEquals(403, ece.status("GET", "days/today"));
                assertEquals(403, nurse.status("GET", "days/today"));
                assertEquals(0, ece.get("account").get("diaries").size());
                assertEquals(List.of("Can pilav"), names(can));

                // Kendi isteğiyle ayrılan üye, sahibin listesinde "ayrıldı" diye kalır.
                nurse.diary = can.diary;
                assertEquals(200, nurse.status("GET", "days/today"));
                nurse.ok("POST", "account/diaries/" + can.diary + "/leave", null);
                assertEquals(403, nurse.status("GET", "days/today"));
                assertTrue(can.get("members/log").toString().contains("Günlükten ayrıldı"));

                can.ok("POST", "account/deletion", password);
                assertEquals(401, can.status("GET", "account"));
                assertEquals(403, can.send("POST", "session", "{\"name\":\"can.baba\",\"password\":\"" + PASSWORD + "\"}").status());
                assertEquals(409, operator.send("POST", "account/deletion", password).status());
                var diaries = server.context.getBean(Diaries.class);
                assertEquals(List.of(), diaries.all());
                // Ad yeniden kullanılabilir.
                family(server, operator, "can.baba", "Can'ın babası", "Can");
            }
        }

        private static Map<String, String> unzip(byte[] bytes) throws Exception {
            var files = new HashMap<String, String>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) files.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
            return files;
        }

        /** Televizyonun oturumu yoktur; günlüğü çerezi söyler ve yalnız kendi günlüğünde geçer. */
        @Test
        void screensBelongToOneDiary() {
            try (var server = start()) {
                var operator = signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var ece = family(server, operator, "ece.anne", "Ece'nin annesi", "Ece");
                var can = family(server, operator, "can.baba", "Can'ın babası", "Can");
                var glucose = "{\"source\":\"Dexcom\",\"readings\":[{\"at\":\"" + CareRules.iso(Instant.now().minusSeconds(60)) + "\",\"mgDl\":%d}]}";
                ece.ok("PUT", "glucose", glucose.formatted(117));
                can.ok("PUT", "glucose", glucose.formatted(208));
                var tv = server.phone();
                assertEquals(401, tv.status("GET", "screen"));
                assertEquals(403, tv.send("POST", "screen", "{\"code\":\"AAAA-AAAA-AAAA\"}").status());
                var code = ece.ok("POST", "screens", "{\"name\":\"Salon\"}").json().get("code").asString();
                tv.ok("POST", "screen", "{\"code\":\"" + code.toLowerCase() + "\"}");
                assertEquals(403, server.phone().send("POST", "screen", "{\"code\":\"" + code + "\"}").status(), "Kod bir kez kullanılır");
                assertEquals(117, tv.get("screen").at("/readings/0/mgDl").asInt());
                assertTrue(tv.get("session").get("screen").asBoolean());
                assertEquals(401, tv.status("GET", "days/today"));
                // Çerezdeki veya başlıktaki günlük değiştirilince Can'ın şekeri görünmez.
                tv.diary = can.diary;
                assertEquals(117, tv.get("screen").at("/readings/0/mgDl").asInt());
                var key = tv.cookie(ScreenController.COOKIE);
                assertEquals(ece.diary, key.split("\\.")[0]);
                for (var forged : List.of(can.diary + "." + key.split("\\.")[1], key.split("\\.")[1], "x' OR '1'='1." + key.split("\\.")[1], ".", "")) {
                    tv.cookie(ScreenController.COOKIE, forged);
                    assertEquals(forged, tv.cookie(ScreenController.COOKIE));
                    assertEquals(401, tv.status("GET", "screen"), forged);
                }
                tv.cookie(ScreenController.COOKIE, key);
                assertEquals(0, can.get("screens").size());
                // Aynı tarayıcıda iki günlüğü olan kişi girişliyse de ekran çalışır.
                can.ok("POST", "account/diaries", "{\"name\":\"İkinci\"}");
                can.cookie(ScreenController.COOKIE, key);
                can.diary = null;
                assertEquals(117, can.get("screen").at("/readings/0/mgDl").asInt());
                ece.ok("DELETE", "screens/" + ece.get("screens").get(0).get("id").asString(), null);
                assertEquals(401, tv.status("GET", "screen"));
            }
        }

        /** Kişinin yerine başkası davet edilince eski hesap günlüğe giremez. */
        @Test
        void replacedMemberLosesAccess() {
            try (var server = start()) {
                var operator = signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var ece = family(server, operator, "ece.anne", "Ece'nin annesi", "Ece");
                var first = join(server, invite(ece, "Bakıcı", "\"meals\""), "bakici.bir");
                assertEquals(200, first.status("GET", "days/today"));
                var code = ece.ok("POST", MEMBER + "/invite", null).json().get("code").asString();
                assertEquals(403, first.status("GET", "days/today"), "Yeni davet eski erişimi kapatır");
                var second = join(server, code, "bakici.iki");
                assertEquals(200, second.status("GET", "days/today"));
                assertEquals(403, first.status("GET", "days/today"));
                assertEquals(0, first.get("account").get("diaries").size());
            }
        }

        @Test
        void accountsOpenOnlyByInvitation() {
            try (var server = start()) {
                var stranger = server.phone();
                assertEquals(403, stranger.send("POST", "people", person("YANLIS-KOD", "yabanci", "Yabancı")).status());
                assertFalse(stranger.get("session").get("accountExists").asBoolean(), "İlk hesap kurulum koduyla açılacak");
                var operator = signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                assertTrue(stranger.get("session").get("accountExists").asBoolean());
                assertEquals(403, stranger.send("POST", "people", person(PersonalServer.CODE, "yabanci", "Yabancı")).status(), "Kurulum kodu bir kez geçer");
                var code = operator.ok("POST", "account/family-invites", "{\"note\":\"Komşu\"}").json().get("code").asString();
                assertEquals("Komşu", operator.get("account/family-invites").get(0).get("note").asString());
                assertFalse(operator.get("account/family-invites").toString().contains(code.replace("-", "")), "Kod yalnız bir kez gösterilir");
                assertEquals(409, stranger.send("POST", "people", person(code, "YÖNETİCİ".replace("Ö", "O"), "Aynı ad")).status());
                assertEquals(400, stranger.send("POST", "people", person(code, "a b", "Boşluklu")).status());
                assertTrue(stranger.ok("POST", "people/invite", "{\"code\":\"" + code + "\"}").json().get("newFamily").asBoolean());
                signUp(stranger, code, "komsu", "Komşu");
                assertEquals(403, server.phone().send("POST", "people", person(code, "ikinci", "İkinci")).status());
                // Davet edilen aile başkasını sunucuya davet edemez.
                assertEquals(403, stranger.send("POST", "account/family-invites", "{}").status());
                assertEquals(403, stranger.status("GET", "account/family-invites"));
                // İptal edilen davet geçmez.
                var cancelled = operator.ok("POST", "account/family-invites", "{}").json().get("code").asString();
                operator.ok("DELETE", "account/family-invites/" + operator.get("account/family-invites").get(0).get("id").asString(), null);
                assertEquals(403, server.phone().send("POST", "people", person(cancelled, "ucuncu", "Üçüncü")).status());
                // Eski uygulamanın tek günlüklü yolları kapalıdır.
                assertNotEquals(204, server.phone().send("POST", "account", "{\"setupCode\":\"" + PersonalServer.CODE + "\",\"password\":\"" + PASSWORD + "\"}").status());
                assertEquals(409, server.phone().send("POST", "join", "{\"code\":\"" + code + "\",\"password\":\"" + PASSWORD + "\"}").status());
            }
        }

        @Test
        void passwordAndRecovery() {
            try (var server = start()) {
                var phone = server.phone();
                var recovery = phone.ok("POST", "people", person(PersonalServer.CODE, "yonetici", "Yönetici")).json().get("recoveryCode").asString();
                var other = server.phone();
                other.ok("POST", "session", "{\"name\":\"Yonetici\",\"password\":\"" + PASSWORD + "\"}");
                assertEquals(200, other.status("GET", "account"));
                assertEquals(403, other.send("PUT", "account/password", "{\"oldPassword\":\"yanlis sifre 123\",\"password\":\"yepyeni uzun sifre\"}").status());

                var lost = server.phone();
                assertEquals(403, lost.send("POST", "people/recovery", "{\"login\":\"yonetici\",\"recoveryCode\":\"AAAA\",\"password\":\"yepyeni uzun sifre\"}").status());
                var next = lost.ok("POST", "people/recovery", "{\"login\":\"yonetici\",\"recoveryCode\":\"" + recovery + "\",\"password\":\"yepyeni uzun sifre\"}").json().get("recoveryCode").asString();
                assertNotEquals(recovery, next);
                assertEquals(401, other.status("GET", "account"), "Eski oturumlar kapanmalı");
                assertEquals(401, phone.status("GET", "account"));
                assertEquals(403, other.send("POST", "people/recovery", "{\"login\":\"yonetici\",\"recoveryCode\":\"" + recovery + "\",\"password\":\"yepyeni uzun sifre\"}").status());
                assertEquals(403, other.send("POST", "session", "{\"name\":\"yonetici\",\"password\":\"" + PASSWORD + "\"}").status());
                lost.ok("PUT", "account/password", "{\"oldPassword\":\"yepyeni uzun sifre\",\"password\":\"" + PASSWORD + "\"}");
                assertEquals(200, lost.status("GET", "account"), "Şifreyi değiştiren kişi içeride kalır");

                assertEquals(403, other.send("POST", "session", "{\"name\":\"kimse\",\"password\":\"" + PASSWORD + "\"}").status());
                for (var i = 0; i < 5; i++) assertEquals(403, other.send("POST", "session", "{\"name\":\"yonetici\",\"password\":\"yanlis sifre 123\"}").status());
                assertEquals(429, other.send("POST", "session", "{\"name\":\"yonetici\",\"password\":\"" + PASSWORD + "\"}").status());
                lost.ok("DELETE", "session", null);
                assertEquals(401, lost.status("GET", "account"));
            }
        }

        @Test
        void eachDiaryNeedsItsOwnConsent() {
            try (var server = start("--diary.consent=true", "--diary.controller=Deneme Kişi, deneme@example.org", "--diary.place=Deneme")) {
                var operator = server.phone();
                assertEquals(409, operator.send("POST", "people", person(PersonalServer.CODE, "yonetici", "Yönetici")).status(), "Aydınlatma metni okunmadan hesap açılmaz");
                var noticed = "{\"code\":\"%s\",\"login\":\"%s\",\"name\":\"Kişi\",\"password\":\"" + PASSWORD + "\",\"notice\":\"" + Consent.TEXTS + "\"}";
                operator.ok("POST", "people", noticed.formatted(PersonalServer.CODE, "yonetici"));
                var one = operator.ok("POST", "account/diaries", "{\"name\":\"Ece\"}").json().get("id").asString();
                var two = operator.ok("POST", "account/diaries", "{\"name\":\"Can\"}").json().get("id").asString();
                operator.diary = one;
                assertEquals(403, operator.send("PUT", ENTRY, meal("Ece bulgur")).status());
                operator.ok("PUT", "consent", "{\"version\":\"" + Consent.TEXTS + "\",\"health\":true,\"abroad\":true,\"entitled\":true}");
                operator.ok("PUT", ENTRY, meal("Ece bulgur"));
                assertTrue(operator.get("session").get("consent").has("givenAt"));
                operator.diary = two;
                assertEquals(403, operator.send("PUT", ENTRY, meal("Can pilav")).status(), "Onay öteki günlük içindi");
                assertFalse(operator.get("session").get("consent").has("givenAt"));
            }
        }

        static Phone family(PersonalServer server, Phone operator, String login, String name, String child) {
            var phone = signUp(server, operator.ok("POST", "account/family-invites", "{}").json().get("code").asString(), login, name);
            phone.diary = phone.ok("POST", "account/diaries", "{\"name\":\"" + child + "\"}").json().get("id").asString();
            return phone;
        }

        static Phone join(PersonalServer server, String code, String login) {
            var phone = signUp(server, code, login, "Bakıcı");
            phone.ok("POST", "account/join", "{\"code\":\"" + code + "\"}");
            return phone;
        }

        static Phone signUp(PersonalServer server, String code, String login, String name) {
            return signUp(server.phone(), code, login, name);
        }

        private static Phone signUp(Phone phone, String code, String login, String name) {
            phone.ok("POST", "people", person(code, login, name));
            return phone;
        }

        private static String person(String code, String login, String name) {
            return "{\"code\":\"" + code + "\",\"login\":\"" + login + "\",\"name\":\"" + name + "\",\"password\":\"" + PASSWORD + "\"}";
        }

        static String invite(Phone owner, String name, String permissions) {
            owner.ok("PUT", MEMBER, "{\"name\":\"" + name + "\",\"role\":\"carer\",\"permissions\":[" + permissions + "],\"until\":\"" + CareRules.iso(Instant.now().plusSeconds(86400)) + "\"}");
            return owner.ok("POST", MEMBER + "/invite", null).json().get("code").asString();
        }

        static String meal(String name) {
            return "{\"type\":\"meal\",\"effectiveAt\":\"" + CareRules.iso(Instant.now().minusSeconds(60)) + "\",\"mealName\":\"" + name + "\"}";
        }

        static List<String> names(Phone phone) {
            return StreamSupport.stream(phone.get("days/" + CareRules.day(CareRules.iso(Instant.now().minusSeconds(60)))).get("events").spliterator(), false).map(e -> e.get("name").asString()).toList();
        }
    }

    @Nested
    class AtHome extends Rules {
        @Override
        PersonalServer start(String... more) {
            return PeopleTest.start(folder, more);
        }
    }

    @Nested
    @Testcontainers(disabledWithoutDocker = true)
    class OnPostgres extends Rules {
        @Container
        private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");
        private String database;

        @BeforeEach
        void emptyDatabase() {
            database = "deneme_" + UUID.randomUUID().toString().replace("-", "");
            JdbcClient.create(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())).sql("CREATE DATABASE " + database).update();
        }

        @Override
        PersonalServer start(String... more) {
            var all = new ArrayList<>(List.of("--spring.datasource.url=" + DATABASE.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1"),
                    "--spring.datasource.username=" + DATABASE.getUsername(), "--spring.datasource.password=" + DATABASE.getPassword(), "--spring.datasource.hikari.maximum-pool-size=4"));
            all.addAll(List.of(more));
            return PeopleTest.start(folder, all.toArray(String[]::new));
        }
    }

    private static PersonalServer start(Path folder, String... more) {
        var all = new ArrayList<>(List.of("--diary.many=true", "--push.worker=false"));
        all.addAll(List.of(more));
        return new PersonalServer(folder, all.toArray(String[]::new));
    }
}
