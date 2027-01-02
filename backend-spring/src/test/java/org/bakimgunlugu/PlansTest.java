package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import org.bakimgunlugu.PersonalServer.Answer;
import org.bakimgunlugu.PersonalServer.Phone;
import org.bakimgunlugu.PeopleTest.Rules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;

/**
 * Paketler: güvenlikle ilgili olan hiçbir pakete bağlı değildir, biten paket hiçbir kaydı saklamaz. Kişiler ve kayıtlar uydurma.
 * PostgreSQL'de çalıştırmak için: mvn test -Dtest=PlansTest -Dtest.database=jdbc:postgresql://127.0.0.1:5432/postgres
 */
class PlansTest {
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0};
    private static final String PAST = "2020-01-01T00:00:00Z", FUTURE = "2099-01-01T00:00:00Z";

    @TempDir
    Path folder;

    private volatile boolean serviceDown;

    private PersonalServer start(String... more) {
        var all = new ArrayList<>(List.of("--diary.many=true", "--push.worker=false", "--plans.enabled=true", "--plans.monthly-photos=0,2,3", "--plans.monthly-comments=0,1,2"));
        var database = System.getProperty("test.database");
        if (database != null) {
            var name = "paket_" + UUID.randomUUID().toString().replace("-", "");
            JdbcClient.create(new DriverManagerDataSource(database, "postgres", "")).sql("CREATE DATABASE " + name).update();
            all.addAll(List.of("--spring.datasource.url=" + database.replaceFirst("/[^/]*$", "/" + name), "--spring.datasource.username=postgres", "--spring.datasource.password=",
                    "--spring.datasource.hikari.maximum-pool-size=4"));
        }
        // Aynı ayar iki kez verilirse Spring değerleri birleştirir.
        for (var setting : more) all.removeIf(old -> old.split("=")[0].equals(setting.split("=")[0]));
        all.addAll(List.of(more));
        return new PersonalServer(folder, app -> app.initializers(context -> {
            var beans = (GenericApplicationContext) context;
            beans.registerBean("fakePhoto", MealPhoto.class, FakePhoto::new, d -> d.setPrimary(true));
            beans.registerBean("fakeAssistant", Assistant.class, FakeAssistant::new, d -> d.setPrimary(true));
        }), all.toArray(String[]::new));
    }

    private class FakePhoto implements MealPhoto {
        @Override
        public Kind kind() {
            return Kind.claude;
        }

        @Override
        public List<Item> look(byte[] jpeg) throws Unavailable {
            if (serviceDown) throw new Unavailable("kapalı", null);
            return List.of();
        }
    }

    private class FakeAssistant implements Assistant {
        @Override
        public Kind kind() {
            return Kind.claude;
        }

        @Override
        public NowNote now(NowData data) throws Unavailable {
            if (serviceDown) throw new Unavailable("kapalı");
            return new NowNote("Şeker durağan.", List.of());
        }

        @Override
        public EstimateNote estimate(EstimateData data) throws Unavailable {
            throw new Unavailable("kapalı");
        }
    }

    private static Phone operator(PersonalServer server) {
        return Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
    }

    private static Phone ece(PersonalServer server, Phone operator) {
        return Rules.family(server, operator, "ece.anne", "Ece'nin annesi", "Ece");
    }

    private static void grant(Phone operator, String plan, String ends) {
        operator.ok("PUT", "account/plans", "{\"login\":\"ece.anne\",\"plan\":\"" + plan + "\"" + (ends == null ? "" : ",\"ends\":\"" + ends + "\"") + "}");
    }

    private static Answer addMember(Phone owner, String id, String name, int days) {
        return owner.send("PUT", "members/" + id, "{\"name\":\"" + name + "\",\"role\":\"parent\",\"permissions\":[\"glucose\",\"tasks\"],\"until\":\"" + CareRules.iso(Instant.now().plus(days, ChronoUnit.DAYS)) + "\"}");
    }

    private static Answer addTask(Phone owner) {
        return owner.send("PUT", "tasks/" + UUID.randomUUID(), "{\"kind\":\"other\",\"title\":\"Set değişimi\",\"audience\":[\"owner\"]}");
    }

    private static void needs(String plan, Answer answer) {
        assertEquals(402, answer.status(), answer.toString());
        assertEquals(plan, answer.json().path("plan").asString(null), answer.toString());
        assertFalse(answer.detail().isBlank());
    }

    private static List<String> texts(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asString).toList();
    }

    private static void glucose(Phone phone) {
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        phone.ok("PUT", "glucose", "{\"source\":\"Dexcom\",\"readings\":[" + String.join(",", IntStream.rangeClosed(0, 4).map(i -> 4 - i)
                .mapToObj(i -> "{\"at\":\"" + CareRules.iso(now.minusSeconds(60 + i * 300L)) + "\",\"mgDl\":150}").toList()) + "]}");
    }

    /** Ayar kapalıyken bugünkü uygulama değişmez; bir aile paketi olmadan da her şeyi kullanır. */
    @Test
    void offByDefault() {
        try (var server = start("--plans.enabled=false", "--plans.document-mb=0,0,0")) {
            var operator = operator(server);
            var ece = ece(server, operator);
            assertEquals("{\"enabled\":false}", ece.ok("GET", "plan", null).text());
            assertEquals("{\"enabled\":false}", ece.ok("GET", "account/plan", null).text());
            for (var path : List.of("reports/90", "visit-summary/30", "dose-estimate", "insulin-sensitivity")) assertEquals(200, ece.status("GET", path), path);
            assertEquals(200, ece.jpeg("POST", "meal-photo", JPEG).status());
            assertEquals(204, addTask(ece).status());
            for (var i = 0; i < 4; i++) assertEquals(204, addMember(ece, UUID.randomUUID().toString(), "Kişi " + i, 30).status());
            ece.ok("POST", "account/diaries", "{\"name\":\"Can\"}");
            assertEquals(404, ece.status("POST", "account/plan/trial"));
        }
    }

    /** Uygulamanın kuralı: güvenlikle ilgili hiçbir şey ve kişinin kendi verisi paralı değildir. */
    @Test
    void safetyAndOwnDataAreFree() {
        try (var server = start()) {
            var ece = ece(server, operator(server));
            assertEquals("free", ece.get("plan").get("plan").asString());
            glucose(ece);
            var settings = "{\"periods\":[{\"from\":\"00:00\",\"gramsPerUnit\":12,\"mgDlPerUnit\":50}],\"targetMgDl\":100,\"actionHours\":6,\"stepUnits\":0.5,\"maxUnits\":10,\"automatic\":false}";
            ece.ok("PUT", "dose-settings", settings);
            assertEquals(150, ece.ok("POST", "now", "{\"carbsG\":24}").json().get("glucose").get("mgDl").asInt());
            ece.ok("PUT", "entries/" + UUID.randomUUID(), Rules.meal("Bulgur"));
            ece.ok("PUT", "target", "{\"lowMgDl\":70,\"highMgDl\":180,\"goalPercent\":70}");
            for (var path : List.of("days/today", "reports/7", "reports/14", "meals/14", "sleep-report/7", "attention", "live-push", "care", "health", "tasks", "members", "members/log",
                    "foods", "frequent-meals", "imports", "screens", "dose-settings", "ai", "session")) {
                assertEquals(200, ece.status("GET", path), path);
            }
            assertTrue(ece.bytes("export").length > 0);
        }
    }

    @Test
    void paidFeaturesNameTheirPlan() {
        try (var server = start()) {
            var operator = operator(server);
            var ece = ece(server, operator);
            for (var path : List.of("reports/30", "reports/90", "meals/30", "sleep-report/90", "visit-summary/7", "dose-estimate", "insulin-sensitivity")) needs("individual", ece.send("GET", path, null));
            needs("individual", ece.jpeg("POST", "meal-photo", JPEG));
            needs("family", addTask(ece));
            needs("family", ece.send("POST", "account/diaries", "{\"name\":\"Can\"}"));
            ece.language = "en";
            assertTrue(ece.send("GET", "reports/30", null).detail().contains("30 and 90 day reports"));

            grant(operator, "individual", FUTURE);
            for (var path : List.of("reports/90", "sleep-report/90", "visit-summary/7", "dose-estimate", "insulin-sensitivity")) assertEquals(200, ece.status("GET", path), path);
            needs("family", addTask(ece));
            grant(operator, "family", null);
            assertEquals(204, addTask(ece).status());
            ece.ok("POST", "account/diaries", "{\"name\":\"Can\"}");
            assertEquals("family", ece.get("account/plan").get("plan").asString());
            assertFalse(ece.get("account/plan").has("ends"));
        }
    }

    /** Paket bitince eklenmiş kişi, günlük, görev ve belge durur; yalnız yenisi eklenemez. */
    @Test
    void expiryHidesNothing() {
        try (var server = start("--plans.document-mb=0,1,1")) {
            var operator = operator(server);
            var ece = ece(server, operator);
            var first = ece.diary;
            grant(operator, "family", null);
            var ids = List.of(UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString());
            for (var id : ids) assertEquals(204, addMember(ece, id, "Kişi " + id.substring(0, 8), 30).status());
            var code = ece.ok("POST", "members/" + ids.get(2) + "/invite", null).json().get("code").asString();
            var carer = Rules.join(server, code, "bakici");
            assertEquals(204, addTask(ece).status());
            var document = "health/documents/" + UUID.randomUUID();
            ece.ok("PUT", document, "{\"type\":\"labResult\",\"title\":\"Tahlil\",\"date\":\"2026-01-05\"}");
            var file = document + "/files/" + UUID.randomUUID();
            assertEquals(204, ece.jpeg("PUT", file, JPEG).status());
            var second = ece.ok("POST", "account/diaries", "{\"name\":\"Can\"}").json().get("id").asString();

            grant(operator, "family", PAST);
            assertEquals("free", ece.get("plan").get("plan").asString());
            for (var diary : List.of(first, second)) {
                ece.diary = diary;
                assertEquals(200, ece.status("GET", "days/today"));
                ece.ok("PUT", "entries/" + UUID.randomUUID(), Rules.meal("Bulgur"));
            }
            ece.diary = first;
            assertEquals(200, carer.status("GET", "days/today"));
            var tasks = ece.get("tasks").get("tasks");
            assertEquals(1, tasks.size());
            ece.ok("PUT", "tasks/" + tasks.get(0).get("id").asString() + "/actions/" + UUID.randomUUID(), "{\"action\":\"take\",\"version\":" + tasks.get(0).get("version").asInt() + "}");
            assertEquals(4, ece.bytes(file).length);
            needs("individual", ece.jpeg("PUT", document + "/files/" + UUID.randomUUID(), JPEG));

            // Var olan üçüncü kişinin süresi uzatılır ve şifresi yenilenir; dördüncüsü eklenemez.
            assertEquals(204, addMember(ece, ids.get(2), "Kişi " + ids.get(2).substring(0, 8), 60).status());
            ece.ok("POST", "members/" + ids.get(2) + "/invite", null);
            needs("family", addMember(ece, UUID.randomUUID().toString(), "Dördüncü", 30));
            // Çıkarılan kişi, yer yoksa yeniden davetle de dönemez; yer açılınca döner.
            ece.ok("DELETE", "members/" + ids.get(2), null);
            needs("family", ece.send("POST", "members/" + ids.get(2) + "/invite", null));
            ece.ok("DELETE", "members/" + ids.get(1), null);
            ece.ok("POST", "members/" + ids.get(2) + "/invite", null);
        }
    }

    /** Katılan kişinin değil günlük sahibinin paketi geçer; katılan kişi ödeme bilgisini görmez. */
    @Test
    void caregiversUseTheOwnersPlan() {
        try (var server = start()) {
            var operator = operator(server);
            var ece = ece(server, operator);
            var can = Rules.family(server, operator, "can.baba", "Can'ın babası", "Can");
            grant(operator, "family", null);
            can.ok("POST", "account/join", "{\"code\":\"" + Rules.invite(ece, "Can'ın babası", "\"glucose\",\"insulin\",\"meals\",\"history\"") + "\"}");
            assertEquals(402, can.status("GET", "reports/30"));
            can.diary = ece.diary;
            assertEquals(200, can.status("GET", "reports/30"));
            assertEquals("family", can.get("plan").get("plan").asString());
            assertFalse(can.get("plan").has("ends"));
            assertEquals("free", can.get("account/plan").get("plan").asString());
            assertEquals(403, can.send("PUT", "account/plans", "{\"login\":\"can.baba\",\"plan\":\"family\"}").status());
            assertEquals(404, operator.send("PUT", "account/plans", "{\"login\":\"kimse\",\"plan\":\"family\"}").status());
            assertEquals("family", operator.get("account/plan").get("plan").asString(), "Sunucuyu yöneten kişiye sınır yoktur");
        }
    }

    @Test
    void trialOnceAndItNeverReplacesAPaidPlan() {
        try (var server = start()) {
            var operator = operator(server);
            var ece = ece(server, operator);
            grant(operator, "individual", FUTURE);
            assertFalse(ece.get("account/plan").get("trialAvailable").asBoolean());
            assertEquals(409, ece.status("POST", "account/plan/trial"));
            grant(operator, "individual", PAST);
            assertTrue(ece.get("account/plan").get("trialAvailable").asBoolean());
            var trial = ece.ok("POST", "account/plan/trial", null).json();
            assertEquals("family", trial.get("plan").asString());
            assertTrue(trial.get("trial").asBoolean());
            assertEquals(14, ChronoUnit.HOURS.between(Instant.now(), CareRules.instant(trial.get("ends").asString())) / 24.0, 0.1);
            assertEquals(2, ece.get("plan").get("photos").get("limit").asInt(), "Denemede servis hakkı bireysel paketinki kadardır");
            assertEquals(409, ece.status("POST", "account/plan/trial"));
            grant(operator, "family", FUTURE);
            assertFalse(ece.get("account/plan").get("trial").asBoolean());
            grant(operator, "free", null);
            assertEquals(409, ece.status("POST", "account/plan/trial"), "Ücretli dönem denemeyi yenilemez");
        }
    }

    /** Hak yalnız alınan sonuç için düşer ve aynı anda gelen isteklerle aşılamaz. */
    @Test
    void monthlyQuota() throws Exception {
        try (var server = start()) {
            var operator = operator(server);
            var ece = ece(server, operator);
            grant(operator, "individual", null);
            serviceDown = true;
            assertEquals(503, ece.jpeg("POST", "meal-photo", JPEG).status());
            assertEquals(400, ece.jpeg("POST", "meal-photo", new byte[] {1, 2, 3}).status());
            assertEquals(2, ece.get("plan").get("photos").get("left").asInt());
            serviceDown = false;
            try (var threads = Executors.newFixedThreadPool(6)) {
                var answers = threads.invokeAll(IntStream.range(0, 6).mapToObj(i -> (java.util.concurrent.Callable<Integer>) () -> ece.jpeg("POST", "meal-photo", JPEG).status()).toList());
                var statuses = new ArrayList<Integer>();
                for (var a : answers) statuses.add(a.get());
                assertEquals(List.of(200, 200, 402, 402, 402, 402), statuses.stream().sorted().toList());
            }
            assertEquals(0, ece.get("plan").get("photos").get("left").asInt());
            needs("family", ece.jpeg("POST", "meal-photo", JPEG));
            grant(operator, "family", null);
            assertEquals(200, ece.jpeg("POST", "meal-photo", JPEG).status());
            needs(null, ece.jpeg("POST", "meal-photo", JPEG));
        }
    }

    /** Hak bitince yorum yerine neden yazar; uygulamanın kendi önerisi değişmez. */
    @Test
    void commentsNeverBreakTheScreen() {
        try (var server = start()) {
            var operator = operator(server);
            var ece = ece(server, operator);
            glucose(ece);
            ece.ok("PUT", "ai", "{\"on\":true}");
            assertTrue(ece.ok("POST", "now/ai", null).json().get("note").asString().contains("Bireysel"));
            grant(operator, "individual", null);
            serviceDown = true;
            assertTrue(ece.ok("POST", "now/ai", null).json().get("retry").asBoolean());
            serviceDown = false;
            assertEquals("ai", ece.ok("POST", "now/ai", null).json().get("by").asString());
            assertEquals("ai", ece.ok("POST", "now/ai", null).json().get("by").asString(), "Saklanan yorum haktan düşmez");
            assertTrue(ece.ok("POST", "now/ai?again=true", null).json().get("note").asString().contains("Bu ayki"));
            assertEquals(150, ece.ok("POST", "now", "{}").json().get("glucose").get("mgDl").asInt());
        }
    }

    @Test
    void accountAndCatalogue() {
        try (var server = start()) {
            var ece = ece(server, operator(server));
            var view = ece.get("account/plan");
            assertEquals(List.of("free", "individual", "family"), StreamSupport.stream(view.get("offers").spliterator(), false).map(o -> o.get("plan").asString()).toList());
            assertFalse(view.toString().contains("price"));
            assertEquals(List.of(), texts(ece.get("plan").get("features")));
            ece.ok("POST", "account/plan/trial", null);
            ece.ok("POST", "account/deletion", "{\"password\":\"" + PersonalServer.PASSWORD + "\"}");
            assertEquals(0, JdbcClient.create(server.context.getBean(javax.sql.DataSource.class)).sql("SELECT COUNT(*) FROM server_plan").query(Integer.class).single());
        }
    }

    @Test
    void wrongSettingsStopTheServer() {
        assertThrows(Exception.class, () -> start("--diary.many=false"));
        assertThrows(Exception.class, () -> start("--plans.monthly-photos=0,30"));
        assertThrows(Exception.class, () -> start("--plans.monthly-comments=0,-1,5"));
    }
}
