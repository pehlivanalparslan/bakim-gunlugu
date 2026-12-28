package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.bakimgunlugu.PersonalServer.Phone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Kişi başına hesap: davet, izin ayrımı, süre, iptal ve erişim geçmişi. */
class MembersTest {
    @TempDir
    Path folder;

    static String member(String name, String role, Duration length, String... permissions) {
        return "{\"name\":\"%s\",\"role\":\"%s\",\"until\":\"%s\",\"permissions\":[%s]}".formatted(name, role, CareRules.iso(Instant.now().plus(length)),
                String.join(",", Stream.of(permissions).map(p -> "\"" + p + "\"").toList()));
    }

    static String invite(Phone owner, UUID id) {
        return owner.ok("POST", "members/" + id + "/invite", null).json().get("code").asString();
    }

    static Phone join(PersonalServer server, String code) {
        var phone = server.phone();
        phone.ok("POST", "join", "{\"code\":\"" + code + "\",\"password\":\"" + PersonalServer.PASSWORD + "\"}");
        return phone;
    }

    static Phone add(PersonalServer server, Phone owner, UUID id, String body) {
        owner.ok("PUT", "members/" + id, body);
        return join(server, invite(owner, id));
    }

    private static String login(String name) {
        return "{\"name\":\"" + name + "\",\"password\":\"" + PersonalServer.PASSWORD + "\"}";
    }

    @Test
    void eachPersonSeesOnlyWhatIsShared() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            // Gece yarısından hemen sonra bir dakika öncesi dün olurdu; kayıt bugünde kalmalı.
            var zone = ZoneId.of("Europe/Istanbul");
            var midnight = LocalDate.now(zone).atStartOfDay(zone).toInstant();
            var minuteAgo = Instant.now().minusSeconds(60);
            var now = CareRules.iso(minuteAgo.isBefore(midnight) ? midnight : minuteAgo);
            var insulin = UUID.randomUUID();
            owner.ok("PUT", "entries/" + insulin, "{\"type\":\"insulin\",\"effectiveAt\":\"" + now + "\",\"units\":4}");
            owner.ok("PUT", "entries/" + UUID.randomUUID(), "{\"type\":\"fingerstick\",\"effectiveAt\":\"" + now + "\",\"glucoseMgDl\":111}");
            owner.ok("PUT", "care/card", "{\"name\":\"Deneme Çocuk\",\"contacts\":[]}");
            owner.ok("PUT", "care/records/" + UUID.randomUUID(), "{\"kind\":\"ketone\",\"at\":\"" + now + "\",\"ketoneMmolL\":0.2}");

            var school = add(server, owner, UUID.randomUUID(), member("Öğretmen", "school", Duration.ofDays(30), "card", "tasks"));
            var carer = add(server, owner, UUID.randomUUID(), member("Teyze", "carer", Duration.ofDays(2), "glucose", "write"));
            var parent = add(server, owner, UUID.randomUUID(), member("Baba", "parent", Duration.ofDays(300),
                    "glucose", "insulin", "meals", "history", "card", "care", "health", "tasks", "write", "dose", "settings"));

            // Okul: yalnız kart ve görevler.
            for (var path : List.of("GET days/today", "GET days/2026-01-01", "GET reports/7", "GET dose-settings", "GET dose-estimate", "PUT dose-estimate/applied", "DELETE dose-estimate/applied", "POST now", "GET health", "GET members", "GET members/log",
                    "POST members/preview", "PUT target", "PUT dose-settings", "PUT care/card", "PUT glucose", "DELETE glucose?source=x", "PUT pump-events", "PUT entries/" + insulin,
                    "DELETE entries/" + insulin, "PUT care/records/" + insulin, "DELETE care/records/" + insulin, "PUT insulin/a/separate-from/b", "GET live-push", "PUT live-push",
                    "DELETE live-push", "GET ai", "PUT ai", "POST now/ai", "POST dose-estimate/ai", "PUT members/owner", "PUT members/" + insulin, "DELETE members/" + insulin, "POST members/" + insulin + "/invite", "GET yeni-adres")) {
                var parts = path.split(" ");
                assertEquals(403, school.status(parts[0], parts[1]), path);
            }
            var care = school.get("care");
            assertEquals("Deneme Çocuk", care.at("/card/card/name").asString());
            assertEquals(0, care.get("records").size());
            assertFalse(care.has("ketone"));
            assertEquals("care", care.get("hidden").get(0).asString());

            // Refakatçi: bugünün şekeri; insülin ne listede ne toplamda, geçmiş kapalı.
            var day = carer.get("days/today");
            assertTrue(day.get("events").valueStream().allMatch(e -> e.get("type").asString().equals("fingerstick")));
            assertFalse(day.get("summary").has("total"));
            assertEquals(2, day.get("hidden").size());
            assertTrue(day.at("/overview").has("readings"));
            assertFalse(day.at("/overview").has("meals"), "Paylaşılmayan öğünler sıfır görünmez");
            assertEquals(403, carer.status("GET", "frequent-meals"));
            assertEquals(403, carer.status("GET", "imports"));
            assertEquals(403, carer.status("DELETE", "imports?source=CareLink"));
            assertEquals(403, carer.status("GET", "days/2026-01-01"));
            assertEquals(403, carer.send("DELETE", "entries/" + insulin, null).status(), "Göremediği dozu silemez");
            assertEquals(403, carer.send("PUT", "entries/" + UUID.randomUUID(), "{\"type\":\"insulin\",\"effectiveAt\":\"" + now + "\",\"units\":1}").status());
            assertEquals(403, carer.send("PUT", "entries/" + insulin, "{\"type\":\"fingerstick\",\"effectiveAt\":\"" + now + "\",\"glucoseMgDl\":99}").status());
            assertEquals(204, carer.send("PUT", "entries/" + UUID.randomUUID(), "{\"type\":\"fingerstick\",\"effectiveAt\":\"" + now + "\",\"glucoseMgDl\":120}").status());
            assertEquals(403, carer.status("GET", "care"));

            assertEquals(4.0, parent.get("days/today").at("/summary/total").asDouble());
            assertFalse(parent.get("days/today").has("hidden"));
            assertEquals(200, parent.status("GET", "reports/7"));
            assertEquals(200, parent.status("GET", "frequent-meals"));
            assertEquals(200, parent.status("GET", "dose-estimate"));
            assertEquals(403, parent.status("GET", "members"));
            assertEquals(403, parent.status("GET", "live-push"));

            // Kendi besinleri de ne yendiğini gösterir.
            var food = "foods/" + UUID.randomUUID();
            var body = "{\"name\":\"Bisküvi\",\"carbsPer100g\":62.5,\"measure\":\"g\"}";
            assertEquals(403, carer.send("PUT", food, body).status());
            assertEquals(204, parent.send("PUT", food, body).status());
            assertEquals(403, carer.send("DELETE", food, null).status());
            assertTrue(owner.get("foods").toString().contains("Bisküvi"));
            assertFalse(carer.get("foods").toString().contains("\"own\""));

            var me = carer.get("session").get("me");
            assertEquals("Teyze", me.get("name").asString());
            assertFalse(me.get("owner").asBoolean());
            assertTrue(owner.get("session").get("me").get("owner").asBoolean());

            var log = owner.get("members/log").toString();
            assertTrue(log.contains("Teyze") && log.contains("Günlük: görüntüledi") && log.contains("Öğretmen") && log.contains("Daveti kabul"), log);
            assertFalse(log.contains("111") || log.contains("Deneme Çocuk"), "Geçmişte değer olmamalı");
        }
    }

    /** Not, soru, uyku ve seyahat kişiseldir: bakım izni olan kişi göremez, üstüne yazamaz, silemez. */
    @Test
    void privateNotesStayWithTheOwner() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var start = Instant.now().minus(Duration.ofHours(9));
            var at = CareRules.iso(start);
            var today = CareRules.day(CareRules.iso(Instant.now()));
            var note = UUID.randomUUID();
            var box = UUID.randomUUID();
            owner.ok("PUT", "care/records/" + note, "{\"kind\":\"note\",\"at\":\"" + at + "\",\"text\":\"gizli yük\",\"share\":true}");
            owner.ok("PUT", "care/records/" + UUID.randomUUID(), "{\"kind\":\"question\",\"at\":\"" + at + "\",\"text\":\"gizli soru\"}");
            owner.ok("PUT", "care/records/" + UUID.randomUUID(), "{\"kind\":\"sleep\",\"at\":\"" + at + "\",\"minutes\":400}");
            owner.ok("PUT", "care/records/" + UUID.randomUUID(), "{\"kind\":\"trip\",\"at\":\"" + at + "\",\"name\":\"gizli gezi\",\"startsOn\":\"" + today + "\",\"endsOn\":\"" + today + "\"}");
            owner.ok("PUT", "care/records/" + UUID.randomUUID(), "{\"kind\":\"exercise\",\"at\":\"" + at + "\",\"name\":\"Yüzme\",\"minutes\":30}");
            owner.ok("PUT", "care/records/" + box, "{\"kind\":\"supply\",\"at\":\"" + at + "\",\"name\":\"Set\",\"item\":\"set\",\"count\":5,\"place\":\"home\"}");
            owner.ok("PUT", "care/card", "{\"contacts\":[],\"validUntil\":\"" + today.plusDays(5) + "\"}");

            var parent = add(server, owner, UUID.randomUUID(), member("Baba", "parent", Duration.ofDays(300), "glucose", "insulin", "meals", "history", "care", "write"));
            var care = parent.get("care");
            assertFalse(care.toString().contains("gizli"), care.toString());
            assertTrue(care.get("records").valueStream().noneMatch(r -> r.get("kind").asString().equals("sleep")));
            assertEquals(0, care.get("trips").size());
            assertFalse(care.get("todos").toString().contains("kart") || care.get("reminders").toString().contains("kart"), "Kart paylaşılmadı");
            assertEquals(3, owner.get("care").get("trips").size() + owner.get("care").get("stocks").size() + parent.get("care").get("stocks").size());

            assertEquals(403, parent.send("PUT", "care/records/" + note, "{\"kind\":\"exercise\",\"at\":\"" + at + "\",\"name\":\"x\",\"minutes\":5}").status());
            assertEquals(403, parent.send("PUT", "care/records/" + UUID.randomUUID(), "{\"kind\":\"note\",\"at\":\"" + at + "\",\"text\":\"x\"}").status());
            assertEquals(403, parent.status("DELETE", "care/records/" + note));
            for (var path : List.of("GET sleep-report/7", "GET visit-summary/14", "PUT sleep-hours")) {
                var parts = path.split(" ");
                assertEquals(403, parent.status(parts[0], parts[1]), path);
            }
            assertEquals(204, parent.send("POST", "care/supplies/" + box + "/move", "{\"newId\":\"" + UUID.randomUUID() + "\",\"to\":\"school\",\"count\":2}").status());
            assertTrue(owner.get("visit-summary/14").toString().contains("gizli yük"));
        }
    }

    @Test
    void documentsNeedTheirOwnPermission() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var now = Instant.now();
            var today = CareRules.day(CareRules.iso(now));
            var path = "health/documents/" + UUID.randomUUID();
            var document = "{\"type\":\"cozger\",\"validUntil\":\"" + today.plusDays(5) + "\"}";
            owner.ok("PUT", path, document);
            owner.ok("PUT", "care/records/" + UUID.randomUUID(),
                    "{\"kind\":\"checkup\",\"at\":\"" + CareRules.iso(now.minusSeconds(60)) + "\",\"test\":\"hba1c\",\"everyMonths\":3,\"valuePercent\":7.1}");
            var care = add(server, owner, UUID.randomUUID(), member("Teyze", "parent", Duration.ofDays(2), "care"));
            var health = add(server, owner, UUID.randomUUID(), member("Amca", "parent", Duration.ofDays(2), "health"));

            assertTrue(owner.get("care").get("todos").toString().contains("ÇÖZGER"));
            assertTrue(owner.get("care").get("reminders").toString().contains("ÇÖZGER"));
            assertTrue(owner.get("health").get("series").toString().contains("hba1c"));
            assertEquals(403, care.status("GET", "health"));
            assertFalse(care.get("care").get("todos").toString().contains("ÇÖZGER"), "Belgenin süresi bakım kayıtlarıyla birlikte açılmaz");
            assertFalse(care.get("care").get("reminders").toString().contains("ÇÖZGER"), "Bildirimi de gitmez");
            var both = add(server, owner, UUID.randomUUID(), member("Dede", "parent", Duration.ofDays(2), "care", "health"));
            assertTrue(both.get("care").get("reminders").toString().contains("ÇÖZGER"));

            assertEquals(1, health.get("health").get("documents").size());
            assertEquals(0, health.get("health").get("series").size(), "HbA1c bakım kayıtlarındandır");
            assertEquals("[\"care\",\"card\"]", health.get("care").get("hidden").toString());
            assertEquals(0, health.get("care").get("todos").size());
            assertEquals(403, health.send("PUT", path, document).status());
            assertEquals(403, health.send("DELETE", path, null).status());
        }
    }

    @Test
    void accessEndsAtTheFirstRequest() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var id = UUID.randomUUID();
            var body = member("Teyze", "carer", Duration.ofDays(2), "glucose");
            var phone = add(server, owner, id, body);
            assertEquals(200, phone.status("GET", "days/today"));
            // Daraltma açık oturumda hemen geçerli olur.
            owner.ok("PUT", "members/" + id, body.replace("glucose", "card"));
            assertEquals(403, phone.status("GET", "days/today"));
            owner.ok("PUT", "members/" + id, body);

            owner.ok("DELETE", "members/" + id, null);
            assertEquals(401, phone.status("GET", "days/today"));
            assertFalse(phone.get("session").get("signedIn").asBoolean());
            assertEquals(403, phone.send("POST", "session", login("Teyze")).status());
            assertEquals("withdrawn", owner.get("members").at("/members/0/status").asString());

            // Yeni davet eski şifreyi geri getirmez; kod bir kez kullanılır.
            var code = invite(owner, id);
            assertEquals(403, phone.send("POST", "session", login("Teyze")).status());
            var again = join(server, code);
            assertEquals(200, again.status("GET", "days/today"));
            assertEquals(403, server.phone().send("POST", "join", "{\"code\":\"" + code + "\",\"password\":\"" + PersonalServer.PASSWORD + "\"}").status());
            assertEquals(204, server.phone().send("POST", "session", login("TEYZE")).status());

            // Yeniden davet, açık oturumu da kapatır.
            invite(owner, id);
            assertEquals(401, again.status("GET", "days/today"));
        }
    }

    @Test
    void accessEndsWhenTheTimeIsUp() throws Exception {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var id = UUID.randomUUID();
            // Saklanan zaman saniyeye yuvarlanır.
            var phone = add(server, owner, id, member("Teyze", "carer", Duration.ofSeconds(4), "glucose"));
            assertEquals(200, phone.status("GET", "days/today"));
            Thread.sleep(4500);
            assertEquals(401, phone.status("GET", "days/today"));
            assertEquals(403, phone.send("POST", "session", login("Teyze")).status());
            assertEquals("ended", owner.get("members").at("/members/0/status").asString());
            assertEquals(409, owner.send("POST", "members/" + id + "/invite", null).status());
            owner.ok("PUT", "members/" + id, member("Teyze", "carer", Duration.ofDays(1), "glucose"));
            assertEquals(204, phone.send("POST", "session", login("Teyze")).status());
        }
    }

    @Test
    void sharingManagerCannotGiveMoreThanTheirOwn() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            var teenId = UUID.randomUUID();
            var parentId = UUID.randomUUID();
            var teen = add(server, owner, teenId, member("Genç", "self", Duration.ofDays(100), "glucose", "card", "sharing"));
            add(server, owner, parentId, member("Baba", "parent", Duration.ofDays(90), "glucose", "insulin"));
            assertEquals(403, teen.send("PUT", "members/" + UUID.randomUUID(), member("Arkadaş", "carer", Duration.ofDays(2), "insulin")).status());
            assertEquals(403, teen.send("PUT", "members/" + UUID.randomUUID(), member("Arkadaş", "carer", Duration.ofDays(2), "glucose", "sharing")).status());
            assertEquals(403, teen.send("PUT", "members/" + UUID.randomUUID(), member("Okul", "school", Duration.ofDays(200), "card")).status(), "Kendi süresinden uzun");
            assertEquals(403, teen.send("PUT", "members/" + teenId, member("Genç", "self", Duration.ofDays(90), "glucose", "card")).status(), "Kendi izni");
            assertEquals(403, teen.send("POST", "members/" + parentId + "/invite", null).status(), "Daha yetkili kişinin yerine girememeli");
            assertEquals(403, teen.status("PUT", "members/owner"));
            // Ebeveynin gördüğünü daraltabilir.
            teen.ok("PUT", "members/" + parentId, member("Baba", "parent", Duration.ofDays(30), "glucose"));
            assertTrue(teen.get("members/log").toString().contains("Baba için paylaşım değişti"));
            assertFalse(teen.get("members").get("permissions").toString().contains("insulin\""));
            // Önizleme hiçbir şey kaydetmez.
            var preview = teen.ok("POST", "members/preview", member("Arkadaş", "carer", Duration.ofDays(2), "glucose")).json();
            assertTrue(preview.get("lines").get(0).get("shared").asBoolean());
            assertFalse(preview.get("lines").get(1).get("shared").asBoolean());
            assertEquals("görmez", preview.get("lines").get(1).get("answer").asString());
            assertEquals(2, teen.get("members").get("members").size());
        }
    }

    @Test
    void rejectsBadMembers() {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            owner.ok("PUT", "members/owner", "{\"name\":\"Anne\"}");
            for (var bad : List.of(member("", "school", Duration.ofDays(1), "card"), member("A", "school", Duration.ofDays(1)), member("A", "school", Duration.ofDays(-1), "card"),
                    member("A", "carer", Duration.ofDays(40), "card"), member("A", "parent", Duration.ofDays(1), "dose"), member("A", "patron", Duration.ofDays(1), "card"),
                    member("A", "school", Duration.ofDays(1), "hersey"), "{}")) {
                assertEquals(400, owner.send("PUT", "members/" + UUID.randomUUID(), bad).status(), bad);
            }
            owner.ok("PUT", "members/" + UUID.randomUUID(), member("Işıl", "parent", Duration.ofDays(1), "card"));
            assertEquals(409, owner.send("PUT", "members/" + UUID.randomUUID(), member("ışıl", "parent", Duration.ofDays(1), "card")).status());
            assertEquals(409, owner.send("PUT", "members/" + UUID.randomUUID(), member("ANNE", "parent", Duration.ofDays(1), "card")).status());
            // Sahip adıyla da, adsız da girebilir.
            assertEquals(204, server.phone().send("POST", "session", login("anne")).status());
            assertEquals(204, server.phone().send("POST", "session", "{\"password\":\"" + PersonalServer.PASSWORD + "\"}").status());
        }
    }

    @Test
    void wrongGuessesOfOthersDoNotLockTheOwner() throws Exception {
        try (var server = new PersonalServer(folder)) {
            var owner = server.owner();
            add(server, owner, UUID.randomUUID(), member("Gizli kişi", "school", Duration.ofDays(1), "card"));
            var phone = server.phone();
            var known = phone.send("POST", "session", login("Gizli kişi").replace("uzun", "yanlis"));
            assertEquals(phone.send("POST", "session", login("Olmayan")).detail(), known.detail(), "Yanıt adın kayıtlı olduğunu söylememeli");
            for (var i = 0; i < 3; i++) assertEquals(403, phone.send("POST", "join", "{\"code\":\"X\",\"password\":\"" + PersonalServer.PASSWORD + "\"}").status());
            assertEquals(429, phone.send("POST", "session", login("Gizli kişi")).status());
            assertEquals(204, phone.send("POST", "session", "{\"password\":\"" + PersonalServer.PASSWORD + "\"}").status());
        }
        var text = new String(Files.readAllBytes(folder.resolve("kisisel.db")), StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("Gizli") || text.contains("school") || text.contains("uye:"));
    }
}
