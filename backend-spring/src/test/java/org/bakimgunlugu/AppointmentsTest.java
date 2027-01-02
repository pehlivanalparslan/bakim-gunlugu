package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import org.bakimgunlugu.PeopleTest.Rules;
import org.bakimgunlugu.PersonalServer.Answer;
import org.bakimgunlugu.PersonalServer.Phone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;

/**
 * Uzman randevuları. Uzmanlar, kişiler ve kayıtlar uydurma.
 * PostgreSQL'de çalıştırmak için: mvn test -Dtest=AppointmentsTest -Dtest.database=jdbc:postgresql://127.0.0.1:5432/postgres
 */
class AppointmentsTest {
    /** Pazartesi 08:00. */
    private static final Instant MONDAY = CareRules.instant("2026-12-28T08:00:00+03:00");
    /** Örnek Doktor A, çarşamba 14:00. */
    private static final String SLOT = "2026-12-30T14:00:00+03:00";
    private static final String VIDEO_SECRET = "yalniz-test-icin-uydurma-anahtar-0123456789";

    @TempDir
    Path folder;

    private final Ticking clock = new Ticking();

    /** Testin ilerlettiği saat. */
    private static class Ticking extends Clock {
        private volatile Instant now = MONDAY;

        void at(String time) {
            now = CareRules.instant(time);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private PersonalServer single(String... more) {
        var all = new ArrayList<>(List.of("--push.worker=false", "--appointments.mode=sample"));
        for (var setting : more) all.removeIf(old -> old.split("=")[0].equals(setting.split("=")[0]));
        all.addAll(List.of(more));
        return new PersonalServer(folder, app -> app.initializers(context -> ((GenericApplicationContext) context).registerBean("testClock", Clock.class, () -> clock, d -> d.setPrimary(true))),
                all.toArray(String[]::new));
    }

    private PersonalServer many(String... more) {
        var all = new ArrayList<>(List.of("--diary.many=true"));
        var database = System.getProperty("test.database");
        if (database != null) {
            var name = "randevu_" + UUID.randomUUID().toString().replace("-", "");
            JdbcClient.create(new DriverManagerDataSource(database, "postgres", "")).sql("CREATE DATABASE " + name).update();
            all.addAll(List.of("--spring.datasource.url=" + database.replaceFirst("/[^/]*$", "/" + name), "--spring.datasource.username=postgres", "--spring.datasource.password=",
                    "--spring.datasource.hikari.maximum-pool-size=4"));
        }
        all.addAll(List.of(more));
        return single(all.toArray(String[]::new));
    }

    private static String booking(String professional, String visit, String at, String sharing) {
        return "{\"professional\":\"" + professional + "\",\"visit\":\"" + visit + "\",\"startsAt\":\"" + at + "\",\"reason\":\"Gece düşükleri\",\"informed\":true,\"notEmergency\":true,\"version\":\"" + Appointments.TEXTS
                + "\"" + (sharing == null ? "" : ",\"sharing\":" + sharing) + "}";
    }

    private static String sharing(String keep, String... parts) {
        return "{\"parts\":[" + String.join(",", List.of(parts).stream().map(p -> "\"" + p + "\"").toList()) + "],\"days\":7,\"keep\":\"" + keep + "\",\"consent\":true}";
    }

    private static Answer book(Phone phone, UUID id, String at, String sharing) {
        return phone.send("PUT", "appointments/" + id, booking("ornek-doktor-a", "online", at, sharing));
    }

    private static UUID booked(Phone phone, String sharing) {
        var id = UUID.randomUUID();
        var answer = book(phone, id, SLOT, sharing);
        assertEquals(204, answer.status(), answer.toString());
        return id;
    }

    private static List<String> slots(Phone phone, String professional) {
        return StreamSupport.stream(phone.get("appointments/professionals?type=online").spliterator(), false).filter(p -> p.get("id").asString().equals(professional))
                .flatMap(p -> StreamSupport.stream(p.get("slots").spliterator(), false)).map(JsonNode::asString).toList();
    }

    private static JsonNode first(Phone phone) {
        return phone.get("appointments").get("appointments").get(0);
    }

    private static String state(Phone phone) {
        return first(phone).get("state").asString();
    }

    private static Phone member(PersonalServer server, Phone owner, String permissions) {
        return member(server, owner, permissions, "teyze");
    }

    @Test
    void offUnlessChosenAndNeverWithRealPeople() {
        try (var server = single("--appointments.mode=off")) {
            var owner = server.owner();
            assertEquals("{\"enabled\":false}", owner.ok("GET", "appointments", null).text());
            assertEquals(404, owner.status("GET", "appointments/professionals?type=online"));
            assertEquals(404, book(owner, UUID.randomUUID(), SLOT, null).status());
        }
        var error = assertThrows(RuntimeException.class, () -> single("--appointments.mode=real"));
        var reasons = new StringBuilder();
        for (Throwable cause = error; cause != null; cause = cause.getCause()) reasons.append(cause.getMessage());
        assertTrue(reasons.toString().contains("Sağlık Bakanlığından"), reasons.toString());
    }

    /** Uydurma bir ad gerçek bir hekiminkiyle aynı olabilir; bu yüzden örneklerin kişi adı yoktur. */
    @Test
    void professionalsAreClearlySamples() {
        try (var server = single()) {
            var owner = server.owner();
            for (var language : List.of("tr", "en")) {
                owner.language = language;
                assertTrue(owner.get("appointments").get("sample").asBoolean());
                var kinds = new ArrayList<String>();
                for (var type : List.of("online", "inPerson")) {
                    for (var p : owner.get("appointments/professionals?type=" + type)) {
                        assertTrue(p.get("name").asString().matches(language.equals("tr") ? "Örnek (Doktor|Hemşire|Diyetisyen) [ABC]" : "Sample (Doctor|Nurse|Dietitian) [ABC]"), p.toString());
                        assertTrue(p.get("about").asString().startsWith(language.equals("tr") ? "Uydurma profil." : "Invented profile."));
                        assertEquals(type.equals("inPerson"), p.has("institution") && type.equals("inPerson"));
                        assertTrue(p.get("slots").size() > 0);
                        kinds.add(p.get("kind").asString());
                    }
                }
                assertTrue(kinds.containsAll(List.of("doctor", "nurse", "dietitian")));
            }
        }
    }

    @Test
    void bookingNeedsEveryConfirmation() {
        try (var server = single()) {
            var owner = server.owner();
            var good = booking("ornek-doktor-a", "online", SLOT, null);
            for (var bad : List.of(good.replace("\"informed\":true", "\"informed\":false"), good.replace("\"notEmergency\":true", "\"notEmergency\":false"),
                    good.replace("\"online\"", "\"inPerson\""), good.replace("ornek-doktor-a", "baska"), booking("ornek-doktor-a", "online", SLOT, sharing("day", "summary").replace("\"consent\":true", "\"consent\":false")),
                    booking("ornek-doktor-a", "online", SLOT, sharing("forever", "summary")), booking("ornek-doktor-a", "online", SLOT, sharing("day", "documents")))) {
                assertEquals(400, owner.send("PUT", "appointments/" + UUID.randomUUID(), bad).status(), bad);
            }
            assertEquals(409, owner.send("PUT", "appointments/" + UUID.randomUUID(), good.replace(Appointments.TEXTS, "eski")).status());
            // Çalışma saati dışı, geçmiş ve bir saatten yakın.
            for (var at : List.of("2026-12-30T13:00:00+03:00", "2026-12-23T14:00:00+03:00", "2026-12-30T14:10:00+03:00")) assertEquals(409, book(owner, UUID.randomUUID(), at, null).status(), at);
            clock.at("2026-12-30T13:30:00+03:00");
            assertEquals(409, book(owner, UUID.randomUUID(), SLOT, null).status());
            clock.at("2026-12-28T08:00:00+03:00");
            assertEquals(0, owner.get("appointments").get("appointments").size());

            // Hiçbir kaydı paylaşmadan da randevu alınır.
            var id = booked(owner, null);
            assertEquals(204, book(owner, id, SLOT, null).status(), "Yinelenen istek");
            assertEquals(409, book(owner, id, "2026-12-30T14:30:00+03:00", null).status());
            assertEquals(1, owner.get("appointments").get("appointments").size());
            assertFalse(first(owner).has("sharing"));
            assertFalse(slots(owner, "ornek-doktor-a").contains(SLOT));
            assertEquals(409, book(owner, UUID.randomUUID(), SLOT, null).status());
            // Aynı saatte iki uzman olmaz.
            assertEquals(409, owner.send("PUT", "appointments/" + UUID.randomUUID(), booking("ornek-diyetisyen-a", "online", SLOT, null)).status());
            for (var at : List.of("2026-12-30T15:00:00+03:00", "2026-12-30T16:00:00+03:00")) assertEquals(204, book(owner, UUID.randomUUID(), at, null).status());
            assertEquals(409, book(owner, UUID.randomUUID(), "2026-12-30T16:30:00+03:00", null).status(), "En çok üç yaklaşan randevu");
        }
    }

    @Test
    void oneSlotGoesToOneFamily() throws Exception {
        try (var server = many(); var pool = Executors.newFixedThreadPool(8)) {
            var operator = Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
            var ece = Rules.family(server, operator, "ece.anne", "Ece'nin annesi", "Ece");
            var can = Rules.family(server, operator, "can.baba", "Can'ın babası", "Can");
            var tries = IntStream.range(0, 8).mapToObj(i -> pool.submit(() -> book(i % 2 == 0 ? ece : can, UUID.randomUUID(), SLOT, null).status())).toList();
            var statuses = new ArrayList<Integer>();
            for (var t : tries) statuses.add(t.get());
            assertEquals(1, statuses.stream().filter(s -> s == 204).count(), statuses.toString());
            assertTrue(statuses.stream().allMatch(s -> s == 204 || s == 409), statuses.toString());

            var winner = ece.get("appointments").get("appointments").size() == 1 ? ece : can;
            var other = winner == ece ? can : ece;
            assertEquals(0, other.get("appointments").get("appointments").size(), "Kimin aldığı görünmez");
            assertFalse(slots(other, "ornek-doktor-a").contains(SLOT));
            var id = first(winner).get("id").asString();
            assertEquals(404, other.status("DELETE", "appointments/" + id));
            assertEquals(404, other.status("POST", "appointments/" + id + "/join"));

            // İptal saati geri verir; iptal yinelenebilir.
            winner.ok("DELETE", "appointments/" + id, null);
            winner.ok("DELETE", "appointments/" + id, null);
            assertEquals("cancelled", state(winner));
            assertTrue(slots(other, "ornek-doktor-a").contains(SLOT));
            assertEquals(204, book(other, UUID.randomUUID(), SLOT, null).status());
            winner.ok("DELETE", "appointments/" + id, null);
            assertFalse(slots(winner, "ornek-doktor-a").contains(SLOT), "Eski iptal başkasının saatini açmaz");

            // Silinen günlüğün saati de geri verilir.
            server.context.getBean(Diaries.class).delete(other.diary);
            assertTrue(slots(winner, "ornek-doktor-a").contains(SLOT));
        }
    }

    @Test
    void recordsAreVisibleOnlyInTheChosenTime() {
        try (var server = single()) {
            var owner = server.owner();
            owner.ok("PUT", "entries/" + UUID.randomUUID(), "{\"type\":\"meal\",\"effectiveAt\":\"2026-12-28T07:30:00+03:00\",\"mealName\":\"Bulgur\",\"carbsG\":45}");
            owner.ok("PUT", "care/card", "{\"name\":\"Ece\",\"weightKg\":30,\"contacts\":[{\"name\":\"Anne\",\"phone\":\"0555 111 22 33\"}]}");

            var preview = owner.ok("POST", "appointments/preview", sharing("day", "daily", "card")).text();
            assertTrue(preview.contains("Bulgur") && preview.contains("30 kg") && !preview.contains("0555"), preview);
            assertFalse(owner.ok("POST", "appointments/preview", sharing("day", "card")).text().contains("Bulgur"));

            var id = booked(owner, sharing("day", "daily"));
            var shared = "appointments/" + id + "/shared";
            assertEquals("{\"open\":false,\"sections\":[]}", owner.ok("GET", shared, null).text(), "Bir günden önce kapalı");
            clock.at("2026-12-29T14:00:00+03:00");
            assertTrue(owner.ok("GET", shared, null).text().contains("Bulgur"));
            assertTrue(first(owner).get("sharing").get("open").asBoolean());
            clock.at("2026-12-31T14:29:59+03:00");
            assertTrue(owner.get(shared).get("open").asBoolean());
            clock.at("2026-12-31T14:30:00+03:00");
            assertEquals(0, owner.get(shared).get("sections").size(), "Görüşmeden bir gün sonra kapanır");
            assertTrue(first(owner).get("sharing").get("ended").asBoolean());
            assertEquals(409, owner.send("PUT", "appointments/" + id + "/sharing", sharing("month", "daily")).status(), "Geçmiş randevuda uzatılamaz");
        }
    }

    @Test
    void sharingStopsAtOnce() {
        try (var server = single()) {
            var owner = server.owner();
            var id = booked(owner, sharing("month", "summary", "health"));
            clock.at("2026-12-30T10:00:00+03:00");
            var shared = "appointments/" + id + "/shared";
            assertTrue(owner.get(shared).get("sections").size() > 1);
            owner.ok("DELETE", "appointments/" + id + "/sharing", null);
            assertFalse(owner.get(shared).get("open").asBoolean());
            owner.ok("PUT", "appointments/" + id + "/sharing", sharing("visit", "health"));
            assertEquals(1, owner.get(shared).get("sections").size());
            owner.ok("DELETE", "appointments/" + id, null);
            assertFalse(owner.get(shared).get("open").asBoolean(), "İptal paylaşımı bitirir");
        }
    }

    @Test
    void onlyThoseWhoManageSharingDecide() {
        try (var server = single()) {
            var owner = server.owner();
            var id = booked(owner, sharing("day", "daily"));
            clock.at("2026-12-30T13:55:00+03:00");
            var aunt = member(server, owner, "\"health\"");
            assertFalse(aunt.get("appointments").get("mayBook").asBoolean());
            assertEquals(200, aunt.status("POST", "appointments/" + id + "/join"));
            assertEquals(403, aunt.status("DELETE", "appointments/" + id));
            assertEquals(403, aunt.status("PUT", "appointments/" + id + "/sharing"));
            assertEquals(403, aunt.status("GET", "appointments/" + id + "/shared"));
        }
    }

    /** Kişi kendisinin göremediği insülin kaydını uzman üzerinden de göremez. */
    @Test
    void cannotShareWhatOneCannotSee() {
        try (var server = single()) {
            var owner = server.owner();
            var id = booked(owner, sharing("day", "daily"));
            var aunt = member(server, owner, "\"sharing\",\"health\"");
            clock.at("2026-12-30T10:00:00+03:00");
            assertEquals(403, aunt.status("GET", "appointments/" + id + "/shared"));
            assertEquals(403, aunt.send("POST", "appointments/preview", sharing("day", "daily")).status());
            assertEquals(200, aunt.send("POST", "appointments/preview", sharing("day", "health")).status());
            var none = member(server, owner, "\"glucose\"", "hala");
            assertEquals(403, none.status("GET", "appointments"));
        }
    }

    private static Phone member(PersonalServer server, Phone owner, String permissions, String login) {
        var id = UUID.randomUUID();
        owner.ok("PUT", "members/" + id, "{\"name\":\"" + login + "\",\"role\":\"parent\",\"permissions\":[" + permissions + "],\"until\":\"2027-06-01T00:00:00+03:00\"}");
        var code = owner.ok("POST", "members/" + id + "/invite", "{}").json().get("code").asString();
        var phone = server.phone();
        phone.ok("POST", "join", "{\"code\":\"" + code + "\",\"login\":\"" + login + "\",\"password\":\"" + PersonalServer.PASSWORD + "\"}");
        return phone;
    }

    /** Yüz yüze randevunun kurumu saklanır; saati görüntülü görüşmeyle ortaktır ve uygulamadan katılınmaz. */
    @Test
    void inPersonVisitKeepsTheInstitution() {
        try (var server = single()) {
            var owner = server.owner();
            assertFalse(owner.get("appointments").get("notice").get("inPerson").toString().contains("Kamera"));
            var at = "2026-12-29T10:00:00+03:00";
            var id = UUID.randomUUID();
            owner.ok("PUT", "appointments/" + id, booking("ornek-doktor-b", "inPerson", at, null));
            var kept = owner.get("appointments").get("appointments").get(0);
            assertEquals("inPerson", kept.get("visit").asString());
            assertEquals("Örnek Özel Hastane", kept.get("professional").get("institution").get("name").asString());
            assertFalse(kept.has("joinFrom"));
            assertFalse(slots(owner, "ornek-doktor-b").contains(at), "Aynı saat görüntülü görüşmeye de kapanır");
            clock.at("2026-12-29T09:55:00+03:00");
            assertEquals("upcoming", state(owner));
            assertEquals(409, owner.status("POST", "appointments/" + id + "/join"));
        }
    }

    /** Paket yalnız yeni görüntülü randevuyu durdurur; alınmış olan görünür, açılır ve iptal edilir. */
    @Test
    void planLimitsOnlyNewOnlineVisits() {
        try (var server = many("--plans.enabled=true")) {
            var operator = Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
            var ece = Rules.family(server, operator, "ece.anne", "Ece'nin annesi", "Ece");
            assertTrue(ece.get("appointments").get("needsPlan").asBoolean());
            var refused = book(ece, UUID.randomUUID(), SLOT, null);
            assertEquals(402, refused.status());
            assertEquals("individual", refused.json().get("plan").asString());
            assertTrue(slots(ece, "ornek-doktor-a").contains(SLOT), "Reddedilen istek saati tutmaz");
            assertEquals(204, ece.send("PUT", "appointments/" + UUID.randomUUID(), booking("ornek-doktor-b", "inPerson", "2026-12-29T10:00:00+03:00", null)).status());

            operator.ok("PUT", "account/plans", "{\"login\":\"ece.anne\",\"plan\":\"individual\",\"ends\":\"2026-12-29T00:00:00+03:00\"}");
            var id = booked(ece, sharing("day", "summary"));
            clock.at("2026-12-30T13:55:00+03:00");
            assertTrue(ece.get("appointments").get("needsPlan").asBoolean(), "Paket bitti");
            assertTrue(ece.get("appointments/" + id + "/shared").get("open").asBoolean());
            ece.ok("POST", "appointments/" + id + "/join", "{}");
            ece.ok("DELETE", "appointments/" + id, null);
        }
    }

    @Test
    void joiningOpensJustBeforeAndTheTicketIsNarrow() {
        try (var server = single("--appointments.video-url=wss://gorusme.example", "--appointments.video-key=deneme", "--appointments.video-secret=" + VIDEO_SECRET)) {
            var owner = server.owner();
            var id = booked(owner, null);
            var join = "appointments/" + id + "/join";
            clock.at("2026-12-30T13:49:59+03:00");
            assertEquals("upcoming", state(owner));
            assertEquals(409, owner.status("POST", join));
            clock.at("2026-12-30T13:50:00+03:00");
            assertEquals("joinable", state(owner));
            var call = owner.ok("POST", join, "{}").json();
            assertFalse(call.get("sample").asBoolean());
            assertEquals("wss://gorusme.example", call.get("url").asString());
            var claims = PersonalServer.JSON.readTree(Base64.getUrlDecoder().decode(call.get("ticket").asString().split("\\.")[1]));
            assertTrue(claims.get("video").get("roomJoin").asBoolean());
            assertFalse(claims.get("video").has("roomAdmin") || claims.get("video").has("roomRecord"));
            assertTrue(claims.get("exp").asLong() <= Instant.now().plus(Duration.ofMinutes(3)).getEpochSecond());
            assertFalse(claims.get("video").get("room").asString().contains(id.toString()), "Oda adı kimlikten çıkarılamaz");
            clock.at("2026-12-30T14:10:00+03:00");
            assertEquals(409, owner.status("DELETE", "appointments/" + id), "Başlamış görüşme iptal edilmez");
            clock.at("2026-12-30T14:30:00+03:00");
            assertEquals("past", state(owner));
            assertEquals(409, owner.status("POST", join));
        }
        assertThrows(RuntimeException.class, () -> single("--appointments.video-url=ws://gorusme.example", "--appointments.video-key=a", "--appointments.video-secret=b"), "Şifresiz bağlantı");
        assertThrows(RuntimeException.class, () -> single("--appointments.video-url=wss://gorusme.example"));
    }

    @Test
    void phonesGetReminders() {
        try (var server = single()) {
            var owner = server.owner();
            var id = booked(owner, null);
            var reminders = StreamSupport.stream(owner.get("care").get("reminders").spliterator(), false).filter(r -> r.get("id").asString().endsWith(id.toString())).toList();
            assertEquals(List.of("2026-12-29T14:00:00+03:00", "2026-12-30T13:45:00+03:00"), reminders.stream().map(r -> r.get("at").asString()).toList());
            assertNotEquals(reminders.get(0).get("title"), reminders.get(1).get("title"));
            owner.ok("DELETE", "appointments/" + id, null);
            assertFalse(owner.ok("GET", "care", null).text().contains(id.toString()));
        }
    }
}
